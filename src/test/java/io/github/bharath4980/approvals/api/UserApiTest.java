package io.github.bharath4980.approvals.api;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.bharath4980.approvals.support.ApiClient;
import io.github.bharath4980.approvals.support.ApiClient.Response;
import io.github.bharath4980.approvals.support.ApiClient.TenantFixture;
import io.github.bharath4980.approvals.support.ApiClient.UserFixture;
import io.github.bharath4980.approvals.support.IntegrationTest;
import io.github.bharath4980.approvals.user.Role;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.UUID;
import java.util.stream.StreamSupport;

import static org.assertj.core.api.Assertions.assertThat;

class UserApiTest extends IntegrationTest {

    @Test
    void adminCreatesUserWhoCanThenLogIn() {
        TenantFixture tenant = api.newTenant();
        String email = "new-" + UUID.randomUUID() + "@x.test";

        Response created = api.createUser(tenant.admin().token(), email, Role.FINANCE);

        assertThat(created.status()).isEqualTo(201);
        assertThat(created.body().get("role").asText()).isEqualTo("FINANCE");
        assertThat(created.body().get("tenantId").asText()).isEqualTo(tenant.id().toString());
        assertThat(api.login(tenant.slug(), email, ApiClient.PASSWORD).status()).isEqualTo(200);
    }

    @Test
    void emailIsStoredLowercase() {
        TenantFixture tenant = api.newTenant();

        Response created = api.createUser(tenant.admin().token(), "Mixed.Case@X.Test", Role.EMPLOYEE);

        assertThat(created.body().get("email").asText()).isEqualTo("mixed.case@x.test");
    }

    @Test
    void nonAdminCannotCreateOrListUsers() {
        TenantFixture tenant = api.newTenant();
        UserFixture manager = api.newUser(tenant, Role.MANAGER);

        Response create = api.createUser(manager.token(), "x-" + UUID.randomUUID() + "@x.test", Role.ADMIN);
        Response list = api.get("/api/users", manager.token());

        assertThat(create.status()).isEqualTo(403);
        assertThat(create.code()).isEqualTo("FORBIDDEN");
        assertThat(list.status()).isEqualTo(403);
    }

    @Test
    void duplicateEmailInSameTenantIsRejected() {
        TenantFixture tenant = api.newTenant();
        String email = "dup-" + UUID.randomUUID() + "@x.test";
        api.createUser(tenant.admin().token(), email, Role.EMPLOYEE);

        Response duplicate = api.createUser(tenant.admin().token(), email.toUpperCase(), Role.MANAGER);

        assertThat(duplicate.status()).isEqualTo(409);
        assertThat(duplicate.code()).isEqualTo("EMAIL_TAKEN");
    }

    @Test
    void listShowsOnlyOwnTenantsUsers() {
        TenantFixture first = api.newTenant();
        TenantFixture second = api.newTenant();
        api.newUser(first, Role.EMPLOYEE);
        api.newUser(second, Role.EMPLOYEE);

        Response list = api.get("/api/users", first.admin().token());

        assertThat(list.status()).isEqualTo(200);
        assertThat(StreamSupport.stream(list.body().spliterator(), false).map(u -> u.get("tenantId").asText()))
                .hasSize(2)
                .containsOnly(first.id().toString());
    }

    @Test
    void unknownRoleIsRejected() {
        TenantFixture tenant = api.newTenant();

        Response response = api.post("/api/users", tenant.admin().token(), Map.of(
                "email", "r@x.test", "displayName", "R", "password", ApiClient.PASSWORD, "role", "OVERLORD"));

        assertThat(response.status()).isEqualTo(400);
    }

    @Test
    void missingFieldsAreReported() {
        TenantFixture tenant = api.newTenant();

        Response response = api.post("/api/users", tenant.admin().token(), Map.of("email", "r@x.test"));

        assertThat(response.status()).isEqualTo(400);
        JsonNode errors = response.body().get("errors");
        assertThat(errors.has("displayName")).isTrue();
        assertThat(errors.has("password")).isTrue();
        assertThat(errors.has("role")).isTrue();
    }
}
