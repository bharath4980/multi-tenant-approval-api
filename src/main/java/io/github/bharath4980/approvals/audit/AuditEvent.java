package io.github.bharath4980.approvals.audit;

import io.github.bharath4980.approvals.request.RequestStatus;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.Immutable;

import java.time.Instant;
import java.util.UUID;

/**
 * Immutable record of one action. {@code @Immutable} stops Hibernate from ever issuing
 * an UPDATE; the database also rejects UPDATE/DELETE (no grant + trigger).
 */
@Entity
@Immutable
@Table(name = "audit_events")
public class AuditEvent {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private UUID tenantId;
    private UUID requestId;
    private UUID actorId;
    @Enumerated(EnumType.STRING)
    private AuditAction action;
    @Enumerated(EnumType.STRING)
    private RequestStatus fromStatus;
    @Enumerated(EnumType.STRING)
    private RequestStatus toStatus;
    private Integer stepOrder;
    private String comment;
    private Instant createdAt;

    protected AuditEvent() {
    }

    public AuditEvent(UUID tenantId, UUID requestId, UUID actorId, AuditAction action, RequestStatus fromStatus,
                      RequestStatus toStatus, Integer stepOrder, String comment, Instant createdAt) {
        this.tenantId = tenantId;
        this.requestId = requestId;
        this.actorId = actorId;
        this.action = action;
        this.fromStatus = fromStatus;
        this.toStatus = toStatus;
        this.stepOrder = stepOrder;
        this.comment = comment;
        this.createdAt = createdAt;
    }

    public Long getId() {
        return id;
    }

    public UUID getRequestId() {
        return requestId;
    }

    public UUID getActorId() {
        return actorId;
    }

    public AuditAction getAction() {
        return action;
    }

    public RequestStatus getFromStatus() {
        return fromStatus;
    }

    public RequestStatus getToStatus() {
        return toStatus;
    }

    public Integer getStepOrder() {
        return stepOrder;
    }

    public String getComment() {
        return comment;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
