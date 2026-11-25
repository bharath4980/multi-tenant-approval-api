package io.github.bharath4980.approvals.api;

import io.github.bharath4980.approvals.auth.CurrentUser;
import io.github.bharath4980.approvals.support.ApiClient;
import io.github.bharath4980.approvals.support.ApiClient.Response;
import io.github.bharath4980.approvals.support.ApiClient.TenantFixture;
import io.github.bharath4980.approvals.support.IntegrationTest;
import io.github.bharath4980.approvals.user.Role;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class TenantAndAuthApiTest extends IntegrationTest {

    @Autowired
    private JwtEncoder jwtEncoder;

    private static String slug() {
        return "co-" + UUID.randomUUID().toString().substring(0, 10);
    }

    @Test
    void registeringTenantCreatesTenantAndAdmin() {
        String slug = slug();

        Response response = api.registerTenant(slug, "boss@" + slug + ".test");

        assertThat(response.status()).isEqualTo(201);
        assertThat(response.body().get("slug").asText()).isEqualTo(slug);
        assertThat(response.body().get("tenantId").asText()).isNotBlank();
        assertThat(response.body().get("adminUserId").asText()).isNotBlank();
    }

    @Test
    void duplicateSlugIsRejectedCaseInsensitively() {
        String slug = slug();
        api.registerTenant(slug, "a@x.test");

        Response duplicate = api.registerTenant(slug.toUpperCase(), "b@x.test");

        assertThat(duplicate.status()).isEqualTo(409);
        assertThat(duplicate.code()).isEqualTo("TENANT_SLUG_TAKEN");
    }

    @Test
    void invalidRegistrationReturnsFieldErrors() {
        Response response = api.post("/api/tenants", null, Map.of(
                "name", "Acme", "slug", "a b", "adminEmail", "not-an-email", "adminName", "A", "adminPassword", "short"));

        assertThat(response.status()).isEqualTo(400);
        assertThat(response.code()).isEqualTo("VALIDATION_FAILED");
        assertThat(response.body().get("errors").fieldNames()).toIterable()
                .contains("slug", "adminEmail", "adminPassword");
    }

    @Test
    void loginReturnsBearerToken() {
        TenantFixture tenant = api.newTenant();

        Response login = api.login(tenant.slug(), tenant.admin().email(), ApiClient.PASSWORD);

        assertThat(login.status()).isEqualTo(200);
        assertThat(login.body().get("tokenType").asText()).isEqualTo("Bearer");
        assertThat(login.body().get("expiresIn").asLong()).isEqualTo(3600);
        assertThat(login.body().get("accessToken").asText()).contains(".");
    }

    @Test
    void loginEmailIsCaseInsensitive() {
        TenantFixture tenant = api.newTenant();

        Response login = api.login(tenant.slug(), tenant.admin().email().toUpperCase(), ApiClient.PASSWORD);

        assertThat(login.status()).isEqualTo(200);
    }

    @Test
    void wrongPasswordUnknownUserAndUnknownTenantAllGiveSame401() {
        TenantFixture tenant = api.newTenant();

        Response wrongPassword = api.login(tenant.slug(), tenant.admin().email(), "wrong-password");
        Response unknownUser = api.login(tenant.slug(), "nobody@x.test", ApiClient.PASSWORD);
        Response unknownTenant = api.login("no-such-tenant-" + UUID.randomUUID(), tenant.admin().email(), ApiClient.PASSWORD);

        for (Response r : new Response[]{wrongPassword, unknownUser, unknownTenant}) {
            assertThat(r.status()).isEqualTo(401);
            assertThat(r.code()).isEqualTo("INVALID_CREDENTIALS");
            assertThat(r.body().get("detail").asText()).isEqualTo("Invalid tenant, email or password");
        }
    }

    @Test
    void sameEmailInTwoTenantsLogsIntoTheNamedTenantOnly() {
        TenantFixture first = api.newTenant();
        TenantFixture second = api.newTenant();
        String shared = "shared-" + UUID.randomUUID() + "@x.test";
        api.createUser(first.admin().token(), shared, Role.EMPLOYEE);
        api.createUser(second.admin().token(), shared, Role.MANAGER);

        Response meFirst = api.get("/api/me", api.token(first.slug(), shared));
        Response meSecond = api.get("/api/me", api.token(second.slug(), shared));

        assertThat(meFirst.body().get("tenantId").asText()).isEqualTo(first.id().toString());
        assertThat(meFirst.body().get("role").asText()).isEqualTo("EMPLOYEE");
        assertThat(meSecond.body().get("tenantId").asText()).isEqualTo(second.id().toString());
        assertThat(meSecond.body().get("role").asText()).isEqualTo("MANAGER");
    }

    @Test
    void userCannotLogInThroughAnotherTenantsSlug() {
        TenantFixture first = api.newTenant();
        TenantFixture second = api.newTenant();

        Response login = api.login(second.slug(), first.admin().email(), ApiClient.PASSWORD);

        assertThat(login.status()).isEqualTo(401);
    }

    @Test
    void meReturnsCurrentUser() {
        TenantFixture tenant = api.newTenant();

        Response me = api.get("/api/me", tenant.admin().token());

        assertThat(me.status()).isEqualTo(200);
        assertThat(me.body().get("email").asText()).isEqualTo(tenant.admin().email());
        assertThat(me.body().get("role").asText()).isEqualTo("ADMIN");
        assertThat(me.body().has("passwordHash")).isFalse();
    }

    @Test
    void protectedEndpointsNeedAToken() {
        assertThat(api.get("/api/me", null).status()).isEqualTo(401);
        assertThat(api.get("/api/requests", null).status()).isEqualTo(401);
        assertThat(api.get("/api/workflows", null).status()).isEqualTo(401);
    }

    @Test
    void tamperedTokenIsRejected() {
        TenantFixture tenant = api.newTenant();
        String token = tenant.admin().token();
        String tampered = token.substring(0, token.length() - 4) + (token.endsWith("AAAA") ? "BBBB" : "AAAA");

        assertThat(api.get("/api/me", tampered).status()).isEqualTo(401);
    }

    @Test
    void expiredTokenIsRejected() {
        TenantFixture tenant = api.newTenant();
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer("approval-api")
                .subject(tenant.admin().id().toString())
                .issuedAt(Instant.now().minusSeconds(7200))
                .expiresAt(Instant.now().minusSeconds(3600))
                .claim(CurrentUser.TENANT_CLAIM, tenant.id().toString())
                .claim(CurrentUser.ROLE_CLAIM, "ADMIN")
                .build();
        String expired = jwtEncoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims))
                .getTokenValue();

        assertThat(api.get("/api/me", expired).status()).isEqualTo(401);
    }

    @Test
    void malformedJsonGives400Problem() {
        Response response = api.post("/api/auth/login", null, "{not json");

        assertThat(response.status()).isEqualTo(400);
        assertThat(response.code()).isEqualTo("BAD_REQUEST");
    }

    @Test
    void unknownRouteGives404ProblemForAuthenticatedUser() {
        TenantFixture tenant = api.newTenant();

        Response response = api.get("/api/does-not-exist", tenant.admin().token());

        assertThat(response.status()).isEqualTo(404);
        assertThat(response.code()).isEqualTo("NOT_FOUND");
    }

    @Test
    void wrongHttpMethodGives405() {
        TenantFixture tenant = api.newTenant();

        Response response = api.call(org.springframework.http.HttpMethod.DELETE, "/api/workflows", tenant.admin().token(),
                null, Map.of());

        assertThat(response.status()).isEqualTo(405);
        assertThat(response.code()).isEqualTo("METHOD_NOT_ALLOWED");
    }
}
