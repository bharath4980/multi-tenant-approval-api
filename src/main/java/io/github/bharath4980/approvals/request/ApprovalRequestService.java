package io.github.bharath4980.approvals.request;

import io.github.bharath4980.approvals.audit.AuditAction;
import io.github.bharath4980.approvals.audit.AuditEvent;
import io.github.bharath4980.approvals.audit.AuditService;
import io.github.bharath4980.approvals.auth.CurrentUser;
import io.github.bharath4980.approvals.common.ApiException;
import io.github.bharath4980.approvals.common.PageResponse;
import io.github.bharath4980.approvals.idempotency.IdempotencyStore;
import io.github.bharath4980.approvals.idempotency.RequestFingerprint;
import io.github.bharath4980.approvals.metrics.ApprovalMetrics;
import io.github.bharath4980.approvals.workflow.StepDefinition;
import io.github.bharath4980.approvals.workflow.Workflow;
import io.github.bharath4980.approvals.workflow.WorkflowRepository;
import io.github.bharath4980.approvals.workflow.WorkflowStep;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

@Service
public class ApprovalRequestService {

    private static final Pattern IDEMPOTENCY_KEY = Pattern.compile("^[A-Za-z0-9_\\-:.]{8,100}$");
    static final int MAX_PAGE_SIZE = 100;

    private final ApprovalRequestRepository requests;
    private final WorkflowRepository workflows;
    private final AuditService audit;
    private final IdempotencyStore idempotency;
    private final ApprovalMetrics metrics;
    private final Clock clock;

    public ApprovalRequestService(ApprovalRequestRepository requests, WorkflowRepository workflows, AuditService audit,
                                  IdempotencyStore idempotency, ApprovalMetrics metrics, Clock clock) {
        this.requests = requests;
        this.workflows = workflows;
        this.audit = audit;
        this.idempotency = idempotency;
        this.metrics = metrics;
        this.clock = clock;
    }

    /**
     * Creates a request exactly once per Idempotency-Key.
     *
     * <ol>
     *   <li>Claim the key (INSERT ... ON CONFLICT DO NOTHING).</li>
     *   <li>If the key already existed: same body → return the original request (replay);
     *       different body → 422.</li>
     *   <li>Otherwise route the request by amount, save it, link it to the key, write the audit row.</li>
     * </ol>
     * Everything is one transaction: if creation fails, the key claim rolls back too and the
     * client can retry with the same key.
     */
    @Transactional
    public CreateResult create(CurrentUser actor, String idempotencyKey, NewRequest input) {
        if (idempotencyKey == null || !IDEMPOTENCY_KEY.matcher(idempotencyKey).matches()) {
            throw ApiException.badRequest("INVALID_IDEMPOTENCY_KEY",
                    "Idempotency-Key header must be 8-100 characters: letters, digits, - _ : .");
        }
        String currency = input.currency().toUpperCase(Locale.ROOT);
        String hash = RequestFingerprint.of(input.workflowId(), input.title(), input.description(), input.amount(), currency);

        if (!idempotency.tryClaim(actor.tenantId(), actor.userId(), idempotencyKey, hash)) {
            IdempotencyStore.StoredKey stored = idempotency.find(actor.tenantId(), actor.userId(), idempotencyKey)
                    .orElseThrow(() -> new IllegalStateException("Idempotency key vanished after conflict"));
            if (!stored.requestHash().equals(hash)) {
                throw ApiException.unprocessable("IDEMPOTENCY_KEY_REUSED",
                        "This Idempotency-Key was already used with a different request body");
            }
            metrics.idempotentReplay();
            ApprovalRequest original = requests.findById(stored.requestId())
                    .orElseThrow(() -> ApiException.notFound("Approval request"));
            return new CreateResult(RequestResponse.from(original), true);
        }

        Workflow workflow = workflows.findWithStepsById(input.workflowId())
                .orElseThrow(() -> ApiException.notFound("Workflow"));
        if (!workflow.isActive()) {
            throw ApiException.unprocessable("WORKFLOW_INACTIVE", "This workflow no longer accepts requests");
        }
        List<StepDefinition> route = RoutePlanner.plan(
                workflow.getSteps().stream().map(WorkflowStep::toDefinition).toList(), input.amount());

        Instant now = clock.instant();
        ApprovalRequest request = ApprovalRequest.submit(actor.tenantId(), workflow.getId(), workflow.getRequestType(),
                actor.userId(), input.title().trim(), input.description(), input.amount(), currency, route, now);
        request = requests.saveAndFlush(request);
        idempotency.attachRequest(actor.tenantId(), actor.userId(), idempotencyKey, request.getId());

        boolean autoApproved = route.isEmpty();
        audit.record(request, actor.userId(), autoApproved ? AuditAction.AUTO_APPROVED : AuditAction.SUBMITTED,
                null, request.getStatus(), request.getCurrentStepOrder(), null, now);
        metrics.requestCreated(request.getRequestType(), autoApproved);
        return new CreateResult(RequestResponse.from(request), false);
    }

    @Transactional(readOnly = true)
    public RequestResponse get(CurrentUser actor, UUID id) {
        return RequestResponse.from(loadVisible(actor, id));
    }

    @Transactional
    public RequestResponse approve(CurrentUser actor, UUID id, long expectedVersion, String comment) {
        ApprovalRequest request = loadForUpdate(actor, id, expectedVersion);
        Instant now = clock.instant();
        ApprovalRequest.Transition t = request.approve(actor.userId(), actor.role(), comment, now);
        return finish(request, actor, AuditAction.STEP_APPROVED, t, comment, now,
                t.to() == RequestStatus.APPROVED ? "approved" : "step_approved");
    }

    @Transactional
    public RequestResponse reject(CurrentUser actor, UUID id, long expectedVersion, String comment) {
        if (comment == null || comment.isBlank()) {
            throw ApiException.badRequest("COMMENT_REQUIRED", "A comment is required when rejecting");
        }
        ApprovalRequest request = loadForUpdate(actor, id, expectedVersion);
        Instant now = clock.instant();
        ApprovalRequest.Transition t = request.reject(actor.userId(), actor.role(), comment, now);
        return finish(request, actor, AuditAction.REJECTED, t, comment, now, "rejected");
    }

    @Transactional
    public RequestResponse cancel(CurrentUser actor, UUID id, long expectedVersion, String comment) {
        ApprovalRequest request = loadForUpdate(actor, id, expectedVersion);
        Instant now = clock.instant();
        ApprovalRequest.Transition t = request.cancel(actor.userId(), now);
        return finish(request, actor, AuditAction.CANCELLED, t, comment, now, "cancelled");
    }

    /** Maps to DTOs inside the transaction, so the lazily loaded steps are still reachable. */
    @Transactional(readOnly = true)
    public PageResponse<RequestResponse> list(CurrentUser actor, String view, int page, int size) {
        return PageResponse.of(findPage(actor, view, page, size), RequestResponse::from);
    }

    private Page<ApprovalRequest> findPage(CurrentUser actor, String view, int page, int size) {
        if (page < 0 || size < 1 || size > MAX_PAGE_SIZE) {
            throw ApiException.badRequest("INVALID_PAGE", "page must be >= 0 and size between 1 and " + MAX_PAGE_SIZE);
        }
        PageRequest pageable = PageRequest.of(page, size);
        return switch (view) {
            case "mine" -> requests.findByRequesterIdOrderByCreatedAtDesc(actor.userId(), pageable);
            case "pending" -> requests.findPendingForApprover(actor.role(), actor.userId(), pageable);
            case "all" -> {
                if (!actor.isAdmin()) {
                    throw ApiException.forbidden("ADMIN_ONLY", "Only admins can list all requests");
                }
                yield requests.findAllByOrderByCreatedAtDesc(pageable);
            }
            default -> throw ApiException.badRequest("INVALID_VIEW", "view must be one of: mine, pending, all");
        };
    }

    @Transactional(readOnly = true)
    public List<AuditEvent> history(CurrentUser actor, UUID id) {
        loadVisible(actor, id);
        return audit.history(id);
    }

    private ApprovalRequest loadVisible(CurrentUser actor, UUID id) {
        // findById only ever sees the caller's tenant (RLS); another tenant's id is simply "not found".
        ApprovalRequest request = requests.findById(id).orElseThrow(() -> ApiException.notFound("Approval request"));
        if (!request.isVisibleTo(actor.userId(), actor.role())) {
            // 404 rather than 403, so users cannot probe which request ids exist.
            throw ApiException.notFound("Approval request");
        }
        return request;
    }

    /**
     * The client sends the version it last saw. If the request changed since then we refuse
     * (409 STALE_VERSION) instead of applying a decision made on out-of-date information.
     * Two decisions racing on the same version are caught by @Version at flush time.
     */
    private ApprovalRequest loadForUpdate(CurrentUser actor, UUID id, long expectedVersion) {
        ApprovalRequest request = loadVisible(actor, id);
        if (!Objects.equals(request.getVersion(), expectedVersion)) {
            throw ApiException.conflict("STALE_VERSION",
                    "Request has changed (current version " + request.getVersion() + "). Reload and try again.");
        }
        return request;
    }

    private RequestResponse finish(ApprovalRequest request, CurrentUser actor, AuditAction action,
                                   ApprovalRequest.Transition t, String comment, Instant now, String decisionTag) {
        ApprovalRequest saved = requests.saveAndFlush(request); // flush now so a version conflict surfaces here
        audit.record(saved, actor.userId(), action, t.from(), t.to(), t.stepOrder(), comment, now);
        metrics.decision(decisionTag);
        return RequestResponse.from(saved);
    }

    public record NewRequest(UUID workflowId, String title, String description, BigDecimal amount, String currency) {
    }

    public record CreateResult(RequestResponse request, boolean replayed) {
    }
}
