package io.github.bharath4980.approvals.request;

import io.github.bharath4980.approvals.common.ApiException;
import io.github.bharath4980.approvals.user.Role;
import io.github.bharath4980.approvals.workflow.StepDefinition;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * An approval request and its state machine.
 *
 * <pre>
 *   PENDING --approve (last step)--> APPROVED
 *   PENDING --approve (more steps)-> PENDING (next step)
 *   PENDING --reject--------------> REJECTED
 *   PENDING --cancel (requester)--> CANCELLED
 * </pre>
 *
 * APPROVED, REJECTED and CANCELLED are final.
 */
@Entity
@Table(name = "approval_requests")
public class ApprovalRequest {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;
    private UUID tenantId;
    private UUID workflowId;
    private String requestType;
    private UUID requesterId;
    private String title;
    @Column(columnDefinition = "text")
    private String description;
    private BigDecimal amount;
    private String currency;
    @Enumerated(EnumType.STRING)
    private RequestStatus status;
    private Integer currentStepOrder;

    /**
     * Optimistic lock. Hibernate adds {@code WHERE version = ?} to every UPDATE and bumps it;
     * if another transaction updated the row first, zero rows match and the update fails
     * with an optimistic-locking exception (returned to the client as 409).
     */
    @Version
    private Long version;

    private Instant createdAt;
    private Instant updatedAt;

    @OneToMany(mappedBy = "request", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("stepOrder ASC")
    private List<RequestStep> steps = new ArrayList<>();

    protected ApprovalRequest() {
    }

    public static ApprovalRequest submit(UUID tenantId, UUID workflowId, String requestType, UUID requesterId,
                                         String title, String description, BigDecimal amount, String currency,
                                         List<StepDefinition> route, Instant now) {
        ApprovalRequest request = new ApprovalRequest();
        request.tenantId = tenantId;
        request.workflowId = workflowId;
        request.requestType = requestType;
        request.requesterId = requesterId;
        request.title = title;
        request.description = description;
        request.amount = amount;
        request.currency = currency;
        request.createdAt = now;
        request.updatedAt = now;
        for (StepDefinition step : route) {
            request.steps.add(new RequestStep(request, step.stepOrder(), step.name(), step.approverRole()));
        }
        if (route.isEmpty()) {
            request.status = RequestStatus.APPROVED;
            request.currentStepOrder = null;
        } else {
            request.status = RequestStatus.PENDING;
            request.currentStepOrder = route.getFirst().stepOrder();
        }
        return request;
    }

    public Transition approve(UUID actorId, Role actorRole, String comment, Instant now) {
        RequestStep step = requireActionableStep(actorId, actorRole);
        RequestStatus from = status;
        step.decide(StepStatus.APPROVED, actorId, comment, now);
        Optional<RequestStep> next = steps.stream()
                .filter(s -> s.getStepOrder() > step.getStepOrder() && s.getStatus() == StepStatus.PENDING)
                .findFirst();
        if (next.isPresent()) {
            currentStepOrder = next.get().getStepOrder();
        } else {
            status = RequestStatus.APPROVED;
            currentStepOrder = null;
        }
        updatedAt = now;
        return new Transition(from, status, step.getStepOrder());
    }

    public Transition reject(UUID actorId, Role actorRole, String comment, Instant now) {
        RequestStep step = requireActionableStep(actorId, actorRole);
        RequestStatus from = status;
        step.decide(StepStatus.REJECTED, actorId, comment, now);
        skipRemainingPendingSteps();
        status = RequestStatus.REJECTED;
        currentStepOrder = null;
        updatedAt = now;
        return new Transition(from, status, step.getStepOrder());
    }

    public Transition cancel(UUID actorId, Instant now) {
        if (!requesterId.equals(actorId)) {
            throw ApiException.forbidden("NOT_REQUESTER", "Only the requester can cancel a request");
        }
        requirePending();
        RequestStatus from = status;
        Integer stepOrder = currentStepOrder;
        skipRemainingPendingSteps();
        status = RequestStatus.CANCELLED;
        currentStepOrder = null;
        updatedAt = now;
        return new Transition(from, status, stepOrder);
    }

    public Optional<RequestStep> currentStep() {
        if (currentStepOrder == null) {
            return Optional.empty();
        }
        return steps.stream().filter(s -> s.getStepOrder() == currentStepOrder).findFirst();
    }

    /** Requester, admins and anyone whose role is on the route may see the request. */
    public boolean isVisibleTo(UUID userId, Role role) {
        return requesterId.equals(userId)
                || role == Role.ADMIN
                || steps.stream().anyMatch(s -> s.getApproverRole() == role);
    }

    private RequestStep requireActionableStep(UUID actorId, Role actorRole) {
        requirePending();
        if (requesterId.equals(actorId)) {
            throw ApiException.forbidden("SELF_APPROVAL_NOT_ALLOWED", "You cannot approve or reject your own request");
        }
        RequestStep step = currentStep()
                .orElseThrow(() -> new IllegalStateException("Pending request " + id + " has no current step"));
        if (step.getApproverRole() != actorRole) {
            throw ApiException.forbidden("NOT_CURRENT_APPROVER",
                    "The current step must be decided by role " + step.getApproverRole());
        }
        return step;
    }

    private void requirePending() {
        if (status != RequestStatus.PENDING) {
            throw ApiException.conflict("REQUEST_NOT_PENDING", "Request is already " + status);
        }
    }

    private void skipRemainingPendingSteps() {
        steps.stream().filter(s -> s.getStatus() == StepStatus.PENDING).forEach(RequestStep::skip);
    }

    public UUID getId() {
        return id;
    }

    public UUID getTenantId() {
        return tenantId;
    }

    public UUID getWorkflowId() {
        return workflowId;
    }

    public String getRequestType() {
        return requestType;
    }

    public UUID getRequesterId() {
        return requesterId;
    }

    public String getTitle() {
        return title;
    }

    public String getDescription() {
        return description;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public String getCurrency() {
        return currency;
    }

    public RequestStatus getStatus() {
        return status;
    }

    public Integer getCurrentStepOrder() {
        return currentStepOrder;
    }

    public Long getVersion() {
        return version;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public List<RequestStep> getSteps() {
        return Collections.unmodifiableList(steps);
    }

    /** What a state change did, used for the audit record. */
    public record Transition(RequestStatus from, RequestStatus to, Integer stepOrder) {
    }
}
