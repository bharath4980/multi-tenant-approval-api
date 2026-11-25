package io.github.bharath4980.approvals.request;

import io.github.bharath4980.approvals.user.Role;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

/** One step of a request's route, snapshotted from the workflow when the request was created. */
@Entity
@Table(name = "request_steps")
public class RequestStep {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;
    private UUID tenantId;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "request_id")
    private ApprovalRequest request;

    private int stepOrder;
    private String name;
    @Enumerated(EnumType.STRING)
    private Role approverRole;
    @Enumerated(EnumType.STRING)
    private StepStatus status;
    private UUID decidedBy;
    private Instant decidedAt;
    private String comment;

    protected RequestStep() {
    }

    RequestStep(ApprovalRequest request, int stepOrder, String name, Role approverRole) {
        this.request = request;
        this.tenantId = request.getTenantId();
        this.stepOrder = stepOrder;
        this.name = name;
        this.approverRole = approverRole;
        this.status = StepStatus.PENDING;
    }

    void decide(StepStatus decision, UUID actorId, String decisionComment, Instant now) {
        this.status = decision;
        this.decidedBy = actorId;
        this.decidedAt = now;
        this.comment = decisionComment;
    }

    void skip() {
        this.status = StepStatus.SKIPPED;
    }

    public UUID getId() {
        return id;
    }

    public int getStepOrder() {
        return stepOrder;
    }

    public String getName() {
        return name;
    }

    public Role getApproverRole() {
        return approverRole;
    }

    public StepStatus getStatus() {
        return status;
    }

    public UUID getDecidedBy() {
        return decidedBy;
    }

    public Instant getDecidedAt() {
        return decidedAt;
    }

    public String getComment() {
        return comment;
    }
}
