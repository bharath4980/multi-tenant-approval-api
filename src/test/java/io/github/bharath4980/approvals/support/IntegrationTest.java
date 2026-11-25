package io.github.bharath4980.approvals.support;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;

/**
 * Base for tests that need the real application and a real PostgreSQL.
 *
 * <p>One container is started for the whole test run and shared by every test class
 * (they also share one Spring context). Each test creates its own tenant with a random
 * slug, so tests never see each other's data and no cleanup is needed.
 *
 * <p>Important: the app connects as {@value #APP_USER}, a non-superuser role, exactly as
 * in production. Connecting as the container's superuser would silently bypass RLS and
 * make the isolation tests meaningless.
 */
// Spring Boot turns metrics exporters off in tests by default; we test the Prometheus output, so turn them on.
@AutoConfigureObservability(tracing = false)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
public abstract class IntegrationTest {

    public static final String APP_USER = "approvals_app";
    public static final String APP_PASSWORD = "app_test";

    protected static final PostgreSQLContainer<?> POSTGRES =
            new PostgreSQLContainer<>("postgres:16-alpine").withInitScript("db/test-init.sql");

    static {
        POSTGRES.start();
    }

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", () -> APP_USER);
        registry.add("spring.datasource.password", () -> APP_PASSWORD);
        registry.add("spring.flyway.user", POSTGRES::getUsername);
        registry.add("spring.flyway.password", POSTGRES::getPassword);
        registry.add("spring.flyway.placeholders.app_role", () -> APP_USER);
        registry.add("app.security.bcrypt-strength", () -> "4"); // fast hashing in tests
    }

    @Autowired
    protected TestRestTemplate rest;

    @Autowired
    protected ObjectMapper objectMapper;

    protected ApiClient api;

    @BeforeEach
    void setUpApiClient() {
        api = new ApiClient(rest, objectMapper);
    }

    /** Raw JDBC connection as the application role (RLS applies). */
    protected static Connection appConnection() throws SQLException {
        return DriverManager.getConnection(POSTGRES.getJdbcUrl(), APP_USER, APP_PASSWORD);
    }

    /** Raw JDBC connection as the superuser / schema owner (RLS bypassed). */
    protected static Connection ownerConnection() throws SQLException {
        return DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
    }
}
