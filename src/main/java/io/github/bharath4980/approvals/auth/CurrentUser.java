package io.github.bharath4980.approvals.auth;

import io.github.bharath4980.approvals.user.Role;
import org.springframework.security.oauth2.jwt.Jwt;

import java.util.UUID;

/** The caller, as described by their (already verified) JWT. */
public record CurrentUser(UUID userId, UUID tenantId, Role role, String email) {

    public static final String TENANT_CLAIM = "tid";
    public static final String ROLE_CLAIM = "role";
    public static final String EMAIL_CLAIM = "email";

    public static CurrentUser from(Jwt jwt) {
        return new CurrentUser(
                UUID.fromString(jwt.getSubject()),
                UUID.fromString(jwt.getClaimAsString(TENANT_CLAIM)),
                Role.valueOf(jwt.getClaimAsString(ROLE_CLAIM)),
                jwt.getClaimAsString(EMAIL_CLAIM));
    }

    public boolean isAdmin() {
        return role == Role.ADMIN;
    }
}
