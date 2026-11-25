package io.github.bharath4980.approvals.api;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.bharath4980.approvals.support.ApiClient.Response;
import io.github.bharath4980.approvals.support.ApiClient.Scenario;
import io.github.bharath4980.approvals.support.IntegrationTest;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ObservabilityApiTest extends IntegrationTest {

    private String scrape() {
        Response response = api.get("/actuator/prometheus", null);
        assertThat(response.status()).isEqualTo(200);
        return response.raw();
    }

    @Test
    void healthEndpointIsPublicAndUp() {
        Response health = api.get("/actuator/health", null);
        Response readiness = api.get("/actuator/health/readiness", null);

        assertThat(health.status()).isEqualTo(200);
        assertThat(health.body().get("status").asText()).isEqualTo("UP");
        assertThat(readiness.status()).isEqualTo(200);
    }

    @Test
    void httpLatencyHistogramIsExported() {
        api.get("/actuator/health", null);
        Scenario s = api.expenseScenario();
        api.submitOk(s.employee().token(), s.workflowId(), "10");

        String metrics = scrape();

        assertThat(metrics).contains("http_server_requests_seconds_bucket{");
        assertThat(metrics).contains("uri=\"/api/requests\"");
        assertThat(metrics).contains("application=\"approval-api\"");
    }

    @Test
    void businessCountersAreExported() {
        Scenario s = api.expenseScenario();
        JsonNode request = api.submitOk(s.employee().token(), s.workflowId(), "10");
        api.approve(s.manager().token(), request);

        String metrics = scrape();

        assertThat(metrics).contains("approvals_requests_submitted_total{");
        assertThat(metrics).contains("type=\"EXPENSE\"");
        assertThat(metrics).contains("approvals_decisions_total{");
        assertThat(metrics).contains("decision=\"approved\"");
    }

    @Test
    void errorsAreCountedByCode() {
        Scenario s = api.expenseScenario();
        JsonNode request = api.submitOk(s.employee().token(), s.workflowId(), "10");
        api.approve(s.finance().token(), request); // wrong role -> 403

        assertThat(scrape()).containsPattern("approvals_api_errors_total\\{.*code=\"NOT_CURRENT_APPROVER\".*status=\"403\"");
    }

    @Test
    void metricsDetailEndpointNeedsAuthentication() {
        assertThat(api.get("/actuator/metrics", null).status()).isEqualTo(401);
    }
}
