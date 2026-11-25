package io.github.bharath4980.approvals.user;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Note there is no tenant filter in any of these queries: PostgreSQL row-level
 * security already limits every query to the current tenant's rows.
 */
public interface UserRepository extends JpaRepository<AppUser, UUID> {

    Optional<AppUser> findByEmail(String email);

    boolean existsByEmail(String email);

    List<AppUser> findAllByOrderByCreatedAtAsc();
}
