package io.github.bharath4980.approvals.audit;

import io.github.bharath4980.approvals.request.ApprovalRequest;
import io.github.bharath4980.approvals.request.RequestStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Service
public class AuditService {

    private final AuditEventRepository events;

    public AuditService(AuditEventRepository events) {
        this.events = events;
    }

    /**
     * Must run inside the caller's transaction (MANDATORY), so the audit row commits or
     * rolls back together with the state change it describes.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void record(ApprovalRequest request, UUID actorId, AuditAction action, RequestStatus from,
                       RequestStatus to, Integer stepOrder, String comment, Instant now) {
        events.save(new AuditEvent(request.getTenantId(), request.getId(), actorId, action, from, to,
                stepOrder, comment, now));
    }

    @Transactional(readOnly = true)
    public List<AuditEvent> history(UUID requestId) {
        return events.findByRequestIdOrderByIdAsc(requestId);
    }
}
