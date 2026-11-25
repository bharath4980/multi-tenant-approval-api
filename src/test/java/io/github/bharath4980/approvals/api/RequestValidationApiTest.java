package io.github.bharath4980.approvals.api;

import io.github.bharath4980.approvals.support.ApiClient;
import io.github.bharath4980.approvals.support.ApiClient.Response;
import io.github.bharath4980.approvals.support.ApiClient.Scenario;
import io.github.bharath4980.approvals.support.IntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.Map;
import java.util.UUID;

import static io.github.bharath4980.approvals.support.ApiClient.requestBody;
import static org.assertj.core.api.Assertions.assertThat;

class RequestValidationApiTest extends IntegrationTest {

    private Scenario s;

    @BeforeEach
    void setUp() {
        s = api.expenseScenario();
    }

    @ParameterizedTest(name = "{0}={1} is rejected")
    @CsvSource({
            "amount,   0",
            "amount,   -5",
            "amount,   10.123",
            "amount,   1234567890123",
            "currency, US",
            "currency, US1",
            "title,    ''"
    })
    void invalidFieldIsRejected(String field, String value) {
        Map<String, Object> body = requestBody(s.workflowId(), "10");
        body.put(field, value);

        Response response = api.submit(s.employee().token(), ApiClient.newKey(), body);

        assertThat(response.status()).isEqualTo(400);
        assertThat(response.body().get("errors").has(field)).as(response.raw()).isTrue();
    }

    @Test
    void titleLongerThan200IsRejected() {
        Map<String, Object> body = requestBody(s.workflowId(), "10");
        body.put("title", "x".repeat(201));

        assertThat(api.submit(s.employee().token(), ApiClient.newKey(), body).status()).isEqualTo(400);
    }

    @Test
    void missingWorkflowIdIsRejected() {
        Map<String, Object> body = requestBody(s.workflowId(), "10");
        body.remove("workflowId");

        Response response = api.submit(s.employee().token(), ApiClient.newKey(), body);

        assertThat(response.body().get("errors").has("workflowId")).isTrue();
    }

    @Test
    void unknownWorkflowIsNotFound() {
        Response response = api.submit(s.employee().token(), UUID.randomUUID(), "10");

        assertThat(response.status()).isEqualTo(404);
        assertThat(response.code()).isEqualTo("NOT_FOUND");
    }

    @Test
    void currencyIsNormalisedToUppercase() {
        Map<String, Object> body = requestBody(s.workflowId(), "10");
        body.put("currency", "eur");

        Response response = api.submit(s.employee().token(), ApiClient.newKey(), body);

        assertThat(response.status()).isEqualTo(201);
        assertThat(response.body().get("currency").asText()).isEqualTo("EUR");
    }

    @Test
    void nonUuidPathIsBadRequest() {
        Response response = api.get("/api/requests/not-a-uuid", s.employee().token());

        assertThat(response.status()).isEqualTo(400);
    }

    @Test
    void unknownRequestIdIsNotFound() {
        Response response = api.get("/api/requests/" + UUID.randomUUID(), s.employee().token());

        assertThat(response.status()).isEqualTo(404);
    }

    @Test
    void decidingUnknownRequestIsNotFound() {
        Response response = api.decide("approve", s.manager().token(), UUID.randomUUID().toString(), 0, null);

        assertThat(response.status()).isEqualTo(404);
    }
}
