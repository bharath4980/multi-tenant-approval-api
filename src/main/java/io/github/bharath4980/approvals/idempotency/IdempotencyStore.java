package io.github.bharath4980.approvals.idempotency;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;
import java.util.UUID;

/**
 * Stores Idempotency-Key values per (tenant, user). Uses plain SQL because the core
 * of the design is one PostgreSQL statement: {@code INSERT ... ON CONFLICT DO NOTHING}.
 *
 * <p>If two identical requests arrive at the same moment, both try to insert the same
 * primary key. PostgreSQL makes the second insert wait until the first transaction
 * commits, then reports "0 rows inserted"; the second caller then reads the committed
 * row and returns the request the first caller created. No duplicates, no app-level locks.
 */
@Component
public class IdempotencyStore {

    private final JdbcTemplate jdbc;

    public IdempotencyStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** @return true if this call claimed the key, false if it already existed. */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean tryClaim(UUID tenantId, UUID userId, String key, String requestHash) {
        int inserted = jdbc.update("""
                insert into idempotency_keys (tenant_id, user_id, idem_key, request_hash)
                values (?, ?, ?, ?)
                on conflict do nothing
                """, tenantId, userId, key, requestHash);
        return inserted == 1;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void attachRequest(UUID tenantId, UUID userId, String key, UUID requestId) {
        jdbc.update("update idempotency_keys set request_id = ? where tenant_id = ? and user_id = ? and idem_key = ?",
                requestId, tenantId, userId, key);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<StoredKey> find(UUID tenantId, UUID userId, String key) {
        return jdbc.query("""
                        select request_hash, request_id from idempotency_keys
                        where tenant_id = ? and user_id = ? and idem_key = ?
                        """,
                (rs, i) -> new StoredKey(rs.getString("request_hash"), rs.getObject("request_id", UUID.class)),
                tenantId, userId, key).stream().findFirst();
    }

    public record StoredKey(String requestHash, UUID requestId) {
    }
}
