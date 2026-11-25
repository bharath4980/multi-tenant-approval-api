package io.github.bharath4980.approvals.audit;

import org.springframework.data.repository.Repository;

import java.util.List;
import java.util.UUID;

/** Deliberately not a CrudRepository: only insert and read are exposed. */
public interface AuditEventRepository extends Repository<AuditEvent, Long> {

    AuditEvent save(AuditEvent event);

    List<AuditEvent> findByRequestIdOrderByIdAsc(UUID requestId);
}
