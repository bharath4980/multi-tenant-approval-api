package io.github.bharath4980.approvals.user;

import io.github.bharath4980.approvals.common.ApiException;
import io.github.bharath4980.approvals.tenant.TenantContext;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

@Service
public class UserService {

    private final UserRepository users;
    private final PasswordEncoder passwordEncoder;
    private final Clock clock;

    public UserService(UserRepository users, PasswordEncoder passwordEncoder, Clock clock) {
        this.users = users;
        this.passwordEncoder = passwordEncoder;
        this.clock = clock;
    }

    @Transactional
    public AppUser create(String email, String displayName, String rawPassword, Role role) {
        String normalizedEmail = normalizeEmail(email);
        if (users.existsByEmail(normalizedEmail)) {
            throw ApiException.conflict("EMAIL_TAKEN", "A user with this email already exists in this tenant");
        }
        AppUser user = new AppUser(TenantContext.require(), normalizedEmail, displayName.trim(),
                passwordEncoder.encode(rawPassword), role, clock.instant());
        return users.save(user);
    }

    @Transactional(readOnly = true)
    public List<AppUser> list() {
        return users.findAllByOrderByCreatedAtAsc();
    }

    @Transactional(readOnly = true)
    public AppUser get(UUID id) {
        return users.findById(id).orElseThrow(() -> ApiException.notFound("User"));
    }

    public static String normalizeEmail(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }
}
