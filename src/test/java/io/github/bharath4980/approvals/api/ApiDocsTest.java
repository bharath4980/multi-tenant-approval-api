package io.github.bharath4980.approvals.api;

import io.github.bharath4980.approvals.support.ApiClient.Response;
import io.github.bharath4980.approvals.support.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

import static org.assertj.core.api.Assertions.assertThat;

class ApiDocsTest extends IntegrationTest {

    @Test
    void rootLeadsToSwaggerUi() {
        // The test client follows the 302 from "/" to /swagger-ui.html and on to the UI page.
        ResponseEntity<String> response = rest.getForEntity("/", String.class);

        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(response.getBody()).contains("Swagger UI");
    }

    @Test
    void openApiDocumentIsPublicAndDescribesBearerAuth() {
        Response docs = api.get("/v3/api-docs", null);

        assertThat(docs.status()).isEqualTo(200);
        assertThat(docs.body().at("/info/title").asText()).isEqualTo("Multi-Tenant Approval Workflow API");
        assertThat(docs.body().at("/components/securitySchemes/bearerAuth/scheme").asText()).isEqualTo("bearer");
        assertThat(docs.body().get("paths").has("/api/requests/{id}/approve")).isTrue();
        assertThat(docs.body().get("paths").has("/")).isFalse();
    }

    @Test
    void swaggerUiPageIsPublic() {
        ResponseEntity<String> page = rest.getForEntity("/swagger-ui/index.html", String.class);

        assertThat(page.getStatusCode().value()).isEqualTo(200);
        assertThat(page.getBody()).contains("Swagger UI");
    }
}
