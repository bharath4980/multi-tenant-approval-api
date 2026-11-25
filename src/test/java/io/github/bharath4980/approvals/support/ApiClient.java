package io.github.bharath4980.approvals.support;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.bharath4980.approvals.user.Role;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** Thin JSON-over-HTTP helper plus fixtures (tenant, users, workflow) for API tests. */
public class ApiClient {

    public static final String PASSWORD = "correct-horse-battery";

    private final TestRestTemplate rest;
    private final ObjectMapper mapper;

    public ApiClient(TestRestTemplate rest, ObjectMapper mapper) {
        this.rest = rest;
        this.mapper = mapper;
    }

    // ---------------------------------------------------------------- raw calls

    public Response call(HttpMethod method, String path, String token, Object body, Map<String, String> extraHeaders) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        if (token != null) {
            headers.setBearerAuth(token);
        }
        extraHeaders.forEach(headers::add);
        String payload;
        try {
            payload = body == null ? null : (body instanceof String s ? s : mapper.writeValueAsString(body));
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException(e);
        }
        ResponseEntity<String> response = rest.exchange(path, method, new HttpEntity<>(payload, headers), String.class);
        JsonNode json = null;
        if (response.getBody() != null && !response.getBody().isBlank()) {
            try {
                json = mapper.readTree(response.getBody());
            } catch (JsonProcessingException e) {
                json = mapper.getNodeFactory().textNode(response.getBody());
            }
        }
        return new Response(response.getStatusCode().value(), json, response.getHeaders(), response.getBody());
    }

    public Response get(String path, String token) {
        return call(HttpMethod.GET, path, token, null, Map.of());
    }

    public Response post(String path, String token, Object body) {
        return call(HttpMethod.POST, path, token, body, Map.of());
    }

    // ---------------------------------------------------------------- tenants & users

    public Response registerTenant(String slug, String adminEmail) {
        return post("/api/tenants", null, Map.of(
                "name", "Company " + slug,
                "slug", slug,
                "adminEmail", adminEmail,
                "adminName", "Admin " + slug,
                "adminPassword", PASSWORD));
    }

    public Response login(String tenantSlug, String email, String password) {
        return post("/api/auth/login", null, Map.of("tenant", tenantSlug, "email", email, "password", password));
    }

    public String token(String tenantSlug, String email) {
        Response login = login(tenantSlug, email, PASSWORD);
        assertThat(login.status()).as("login %s/%s: %s", tenantSlug, email, login.raw()).isEqualTo(200);
        return login.body().get("accessToken").asText();
    }

    public TenantFixture newTenant() {
        String slug = "t-" + UUID.randomUUID().toString().substring(0, 12);
        String adminEmail = "admin@" + slug + ".test";
        Response registered = registerTenant(slug, adminEmail);
        assertThat(registered.status()).as(registered.raw()).isEqualTo(201);
        UserFixture admin = new UserFixture(UUID.fromString(registered.body().get("adminUserId").asText()),
                adminEmail, Role.ADMIN, token(slug, adminEmail));
        return new TenantFixture(UUID.fromString(registered.body().get("tenantId").asText()), slug, admin);
    }

    public Response createUser(String adminToken, String email, Role role) {
        return post("/api/users", adminToken, Map.of(
                "email", email, "displayName", "User " + email, "password", PASSWORD, "role", role.name()));
    }

    public UserFixture newUser(TenantFixture tenant, Role role) {
        String email = role.name().toLowerCase() + "-" + UUID.randomUUID().toString().substring(0, 8) + "@" + tenant.slug() + ".test";
        Response created = createUser(tenant.admin().token(), email, role);
        assertThat(created.status()).as(created.raw()).isEqualTo(201);
        return new UserFixture(UUID.fromString(created.body().get("id").asText()), email, role, token(tenant.slug(), email));
    }

    // ---------------------------------------------------------------- workflows

    public static Map<String, Object> step(String name, Role role, String minAmount) {
        Map<String, Object> step = new LinkedHashMap<>();
        step.put("name", name);
        step.put("approverRole", role.name());
        step.put("minAmount", minAmount);
        return step;
    }

    public Response createWorkflow(String adminToken, String name, String requestType, List<Map<String, Object>> steps) {
        return post("/api/workflows", adminToken, Map.of("name", name, "requestType", requestType, "steps", steps));
    }

    /** MANAGER from 0, FINANCE from 1,000, DIRECTOR from 10,000. */
    public UUID expenseWorkflow(String adminToken) {
        Response created = createWorkflow(adminToken, "Expense " + UUID.randomUUID(), "EXPENSE", List.of(
                step("Manager review", Role.MANAGER, "0"),
                step("Finance review", Role.FINANCE, "1000"),
                step("Director sign-off", Role.DIRECTOR, "10000")));
        assertThat(created.status()).as(created.raw()).isEqualTo(201);
        return UUID.fromString(created.body().get("id").asText());
    }

    /** A tenant with one user per role and the standard expense workflow. */
    public Scenario expenseScenario() {
        TenantFixture tenant = newTenant();
        return new Scenario(tenant,
                newUser(tenant, Role.EMPLOYEE),
                newUser(tenant, Role.MANAGER),
                newUser(tenant, Role.FINANCE),
                newUser(tenant, Role.DIRECTOR),
                expenseWorkflow(tenant.admin().token()));
    }

    // ---------------------------------------------------------------- requests

    public static Map<String, Object> requestBody(UUID workflowId, String amount) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("workflowId", workflowId.toString());
        body.put("title", "Conference travel");
        body.put("description", "Flights and hotel");
        body.put("amount", amount);
        body.put("currency", "USD");
        return body;
    }

    public Response submit(String token, String idempotencyKey, Object body) {
        Map<String, String> headers = idempotencyKey == null ? Map.of() : Map.of("Idempotency-Key", idempotencyKey);
        return call(HttpMethod.POST, "/api/requests", token, body, headers);
    }

    public Response submit(String token, UUID workflowId, String amount) {
        return submit(token, newKey(), requestBody(workflowId, amount));
    }

    /** Submits and asserts 201; returns the created request JSON. */
    public JsonNode submitOk(String token, UUID workflowId, String amount) {
        Response response = submit(token, workflowId, amount);
        assertThat(response.status()).as(response.raw()).isEqualTo(201);
        return response.body();
    }

    public Response decide(String action, String token, String requestId, long version, String comment) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("version", version);
        if (comment != null) {
            body.put("comment", comment);
        }
        return post("/api/requests/" + requestId + "/" + action, token, body);
    }

    public Response approve(String token, JsonNode request) {
        return decide("approve", token, request.get("id").asText(), request.get("version").asLong(), "ok");
    }

    public static String newKey() {
        return "key-" + UUID.randomUUID();
    }

    // ---------------------------------------------------------------- types

    public record Response(int status, JsonNode body, HttpHeaders headers, String raw) {
        public String code() {
            return body == null ? null : body.path("code").asText(null);
        }
    }

    public record TenantFixture(UUID id, String slug, UserFixture admin) {
    }

    public record UserFixture(UUID id, String email, Role role, String token) {
    }

    public record Scenario(TenantFixture tenant, UserFixture employee, UserFixture manager, UserFixture finance,
                           UserFixture director, UUID workflowId) {
        public List<UserFixture> approvers() {
            return Arrays.asList(manager, finance, director);
        }
    }
}
