package io.github.bharath4980.approvals.tenant;

import io.github.bharath4980.approvals.common.ApiException;
import io.github.bharath4980.approvals.user.AppUser;
import io.github.bharath4980.approvals.user.Role;
import io.github.bharath4980.approvals.user.UserService;
import jakarta.persistence.EntityManager;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.util.Locale;
import java.util.UUID;

@Service
public class TenantService {

    private final TenantRepository tenants;
    private final UserService users;
    private final EntityManager entityManager;
    private final TransactionTemplate transactions;
    private final Clock clock;

    public TenantService(TenantRepository tenants, UserService users, EntityManager entityManager,
                         TransactionTemplate transactions, Clock clock) {
        this.tenants = tenants;
        this.users = users;
        this.entityManager = entityManager;
        this.transactions = transactions;
        this.clock = clock;
    }

    /**
     * Creates a tenant and its first ADMIN user in one transaction.
     *
     * <p>The tenant id is generated <em>before</em> the transaction starts and bound to
     * {@link TenantContext}, so the connection the transaction borrows already carries
     * that tenant and the RLS insert check on {@code users} passes.
     */
    public RegisteredTenant register(String name, String slug, String adminEmail, String adminName, String adminPassword) {
        String normalizedSlug = slug.toLowerCase(Locale.ROOT);
        if (tenants.existsBySlug(normalizedSlug)) {
            throw ApiException.conflict("TENANT_SLUG_TAKEN", "Tenant slug '" + normalizedSlug + "' is already taken");
        }
        UUID tenantId = UUID.randomUUID();
        return TenantContext.callAs(tenantId, () -> transactions.execute(status -> {
            Tenant tenant = new Tenant(tenantId, name, normalizedSlug, clock.instant());
            entityManager.persist(tenant);
            entityManager.flush();
            AppUser admin = users.create(adminEmail, adminName, adminPassword, Role.ADMIN);
            return new RegisteredTenant(tenant, admin);
        }));
    }

    public record RegisteredTenant(Tenant tenant, AppUser admin) {
    }
}
