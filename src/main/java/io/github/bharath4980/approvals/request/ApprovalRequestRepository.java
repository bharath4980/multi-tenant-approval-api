package io.github.bharath4980.approvals.request;

import io.github.bharath4980.approvals.user.Role;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.UUID;

/** Tenant filtering is done by PostgreSQL row-level security, not by these queries. */
public interface ApprovalRequestRepository extends JpaRepository<ApprovalRequest, UUID> {

    Page<ApprovalRequest> findByRequesterIdOrderByCreatedAtDesc(UUID requesterId, Pageable pageable);

    Page<ApprovalRequest> findAllByOrderByCreatedAtDesc(Pageable pageable);

    /** The approver's inbox: pending requests whose current step needs this role, excluding their own. */
    @Query(value = """
            select r from ApprovalRequest r join r.steps s
            where r.status = io.github.bharath4980.approvals.request.RequestStatus.PENDING
              and s.stepOrder = r.currentStepOrder
              and s.approverRole = :role
              and r.requesterId <> :userId
            order by r.createdAt asc
            """,
            countQuery = """
            select count(r) from ApprovalRequest r join r.steps s
            where r.status = io.github.bharath4980.approvals.request.RequestStatus.PENDING
              and s.stepOrder = r.currentStepOrder
              and s.approverRole = :role
              and r.requesterId <> :userId
            """)
    Page<ApprovalRequest> findPendingForApprover(@Param("role") Role role, @Param("userId") UUID userId, Pageable pageable);
}
