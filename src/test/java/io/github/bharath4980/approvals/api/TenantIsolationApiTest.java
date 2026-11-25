package io.github.bharath4980.approvals.api;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.bharath4980.approvals.support.ApiClient.Response;
import io.github.bharath4980.approvals.support.ApiClient.Scenario;
import io.github.bharath4980.approvals.support.IntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Tenant B has users with the very same roles as tenant A. Without isolation,
 * B's manager would be a valid approver for A's requests. These tests show B
 * cannot see or touch anything of A's through the API.
 */
class TenantIsolationApiTest extends IntegrationTest {

    private Scenario a;
    private Scenario b;
    private JsonNode requestOfA;

    @BeforeEach
    void setUp() {
        a = api.expenseScenario();
        b = api.expenseScenario();
        requestOfA = api.submitOk(a.employee().token(), a.workflowId(), "100");
    }

    private String path() {
        return "/api/requests/" + requestOfA.get("id").asText();
    }

    @Test
    void otherTenantsAdminCannotReadRequest() {
        Response response = api.get(path(), b.tenant().admin().token());

        assertThat(response.status()).isEqualTo(404);
    }

    @Test
    void otherTenantsManagerCannotApprove() {
        Response response = api.approve(b.manager().token(), requestOfA);

        assertThat(response.status()).isEqualTo(404);
        assertThat(api.get(path(), a.employee().token()).body().get("status").asText()).isEqualTo("PENDING");
    }

    @Test
    void otherTenantsUserCannotRejectOrCancel() {
        assertThat(api.decide("reject", b.manager().token(), requestOfA.get("id").asText(), 0, "x").status()).isEqualTo(404);
        assertThat(api.decide("cancel", b.employee().token(), requestOfA.get("id").asText(), 0, null).status()).isEqualTo(404);
    }

    @Test
    void otherTenantCannotReadAuditTrail() {
        assertThat(api.get(path() + "/audit", b.tenant().admin().token()).status()).isEqualTo(404);
    }

    @Test
    void otherTenantsListsDoNotIncludeRequest() {
        assertThat(api.get("/api/requests?view=pending", b.manager().token()).body().get("totalElements").asLong()).isZero();
        assertThat(api.get("/api/requests?view=all", b.tenant().admin().token()).body().get("totalElements").asLong()).isZero();
        assertThat(api.get("/api/requests?view=pending", a.manager().token()).body().get("totalElements").asLong()).isEqualTo(1);
    }

    @Test
    void cannotSubmitAgainstAnotherTenantsWorkflow() {
        Response response = api.submit(b.employee().token(), a.workflowId(), "100");

        assertThat(response.status()).isEqualTo(404);
    }
}
