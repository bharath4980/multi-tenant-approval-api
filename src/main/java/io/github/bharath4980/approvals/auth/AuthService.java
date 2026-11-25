package io.github.bharath4980.approvals.auth;

import io.github.bharath4980.approvals.common.ApiException;
import io.github.bharath4980.approvals.tenant.Tenant;
import io.github.bharath4980.approvals.tenant.TenantContext;
import io.github.bharath4980.approvals.tenant.TenantRepository;
import io.github.bharath4980.approvals.user.AppUser;
import io.github.bharath4980.approvals.user.UserRepository;
import io.github.bharath4980.approvals.user.UserService;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Locale;
import java.util.Optional;

@Service
public class AuthService {

    /** Hash compared against when the tenant or user does not exist, so timing does not reveal which. */
    private final String dummyHash;

    private final TenantRepository tenants;
    private final UserRepository users;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final TransactionTemplate transactions;

    public AuthService(TenantRepository tenants, UserRepository users, PasswordEncoder passwordEncoder,
                       JwtService jwtService, TransactionTemplate transactions) {
        this.tenants = tenants;
        this.users = users;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
        this.transactions = transactions;
        this.dummyHash = passwordEncoder.encode("not-a-real-password");
    }

    /**
     * Tenant-scoped login: the same email can exist in two companies, so the caller names
     * the tenant. The user lookup runs with that tenant bound, so RLS only lets it see that
     * tenant's users. Every failure returns the same 401 message.
     */
    public JwtService.IssuedToken login(String tenantSlug, String email, String password) {
        Optional<Tenant> tenant = tenants.findBySlug(tenantSlug.trim().toLowerCase(Locale.ROOT));
        Optional<AppUser> user = tenant.flatMap(t -> TenantContext.callAs(t.getId(),
                () -> transactions.execute(status -> users.findByEmail(UserService.normalizeEmail(email)))));

        String hash = user.map(AppUser::getPasswordHash).orElse(dummyHash);
        boolean matches = passwordEncoder.matches(password, hash);
        if (user.isEmpty() || !matches) {
            throw ApiException.unauthorized("Invalid tenant, email or password");
        }
        return jwtService.issue(user.get());
    }
}
