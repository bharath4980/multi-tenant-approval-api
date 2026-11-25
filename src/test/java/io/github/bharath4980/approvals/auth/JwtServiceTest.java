package io.github.bharath4980.approvals.auth;

import io.github.bharath4980.approvals.user.AppUser;
import io.github.bharath4980.approvals.user.Role;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.test.util.ReflectionTestUtils;

import javax.crypto.SecretKey;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Token issuing and verification, using the real beans from SecurityConfig but no Spring context. */
class JwtServiceTest {

    private static final String SECRET = "unit-test-secret-0123456789-abcdefghijkl";
    private final SecurityProperties properties = new SecurityProperties(SECRET, "approval-api", Duration.ofMinutes(30), 4);
    private final SecurityConfig config = new SecurityConfig();
    private final SecretKey key = config.jwtSigningKey(properties);
    private final JwtEncoder encoder = config.jwtEncoder(key);
    private final JwtDecoder decoder = config.jwtDecoder(key, properties);

    private final UUID tenantId = UUID.randomUUID();
    private final AppUser user = user(Role.FINANCE);

    private AppUser user(Role role) {
        AppUser u = new AppUser(tenantId, "fin@acme.test", "Fin", "hash", role, Instant.now());
        ReflectionTestUtils.setField(u, "id", UUID.randomUUID());
        return u;
    }

    @Test
    void issuedTokenCarriesUserTenantAndRole() {
        JwtService service = new JwtService(encoder, properties, Clock.systemUTC());

        Jwt jwt = decoder.decode(service.issue(user).value());
        CurrentUser current = CurrentUser.from(jwt);

        assertThat(current.userId()).isEqualTo(user.getId());
        assertThat(current.tenantId()).isEqualTo(tenantId);
        assertThat(current.role()).isEqualTo(Role.FINANCE);
        assertThat(current.email()).isEqualTo("fin@acme.test");
        assertThat(current.isAdmin()).isFalse();
    }

    @Test
    void expiryMatchesConfiguredTtl() {
        JwtService service = new JwtService(encoder, properties, Clock.systemUTC());

        JwtService.IssuedToken token = service.issue(user);
        Jwt jwt = decoder.decode(token.value());

        assertThat(token.expiresInSeconds()).isEqualTo(1800);
        assertThat(Duration.between(jwt.getIssuedAt(), jwt.getExpiresAt())).isEqualTo(Duration.ofMinutes(30));
        assertThat(jwt.getClaimAsString("iss")).isEqualTo("approval-api");
    }

    @Test
    void expiredTokenIsRejected() {
        Clock twoHoursAgo = Clock.fixed(Instant.now().minus(Duration.ofHours(2)), ZoneOffset.UTC);
        String token = new JwtService(encoder, properties, twoHoursAgo).issue(user).value();

        assertThatThrownBy(() -> decoder.decode(token)).isInstanceOf(JwtException.class).hasMessageContaining("expired");
    }

    @Test
    void tokenSignedWithAnotherKeyIsRejected() {
        SecurityProperties other = new SecurityProperties("another-secret-0123456789-abcdefghijklmn", "approval-api",
                Duration.ofMinutes(30), 4);
        JwtEncoder otherEncoder = config.jwtEncoder(config.jwtSigningKey(other));
        String forged = new JwtService(otherEncoder, other, Clock.systemUTC()).issue(user).value();

        assertThatThrownBy(() -> decoder.decode(forged)).isInstanceOf(JwtException.class);
    }

    @Test
    void wrongIssuerIsRejected() {
        String token = encode(claims().issuer("someone-else").build());

        assertThatThrownBy(() -> decoder.decode(token)).isInstanceOf(JwtException.class);
    }

    @Test
    void tokenWithoutTenantClaimIsRejected() {
        String token = encode(JwtClaimsSet.builder().issuer("approval-api").subject(UUID.randomUUID().toString())
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(60)).claim("role", "ADMIN").build());

        assertThatThrownBy(() -> decoder.decode(token)).isInstanceOf(JwtException.class);
    }

    @Test
    void tokenWithMalformedTenantClaimIsRejected() {
        String token = encode(claims().claim(CurrentUser.TENANT_CLAIM, "not-a-uuid").build());

        assertThatThrownBy(() -> decoder.decode(token)).isInstanceOf(JwtException.class);
    }

    @Test
    void tokenWithUnknownRoleIsRejected() {
        String token = encode(claims().claim(CurrentUser.ROLE_CLAIM, "SUPERUSER").build());

        assertThatThrownBy(() -> decoder.decode(token)).isInstanceOf(JwtException.class);
    }

    @Test
    void adminFlagFollowsRole() {
        JwtService service = new JwtService(encoder, properties, Clock.systemUTC());

        CurrentUser admin = CurrentUser.from(decoder.decode(service.issue(user(Role.ADMIN)).value()));

        assertThat(admin.isAdmin()).isTrue();
    }

    @Test
    void uuidAndRoleValidatorsHandleNullAndGarbage() {
        assertThat(SecurityConfig.isUuid(null)).isFalse();
        assertThat(SecurityConfig.isUuid("x")).isFalse();
        assertThat(SecurityConfig.isUuid(UUID.randomUUID().toString())).isTrue();
        assertThat(SecurityConfig.isRole(null)).isFalse();
        assertThat(SecurityConfig.isRole("manager")).isFalse();
        assertThat(SecurityConfig.isRole("MANAGER")).isTrue();
    }

    private JwtClaimsSet.Builder claims() {
        return JwtClaimsSet.builder().issuer("approval-api").subject(UUID.randomUUID().toString())
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(60))
                .claim(CurrentUser.TENANT_CLAIM, UUID.randomUUID().toString())
                .claim(CurrentUser.ROLE_CLAIM, "MANAGER");
    }

    private String encode(JwtClaimsSet claims) {
        return encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims)).getTokenValue();
    }
}
