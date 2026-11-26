package io.github.bharath4980.approvals.db;

import io.github.bharath4980.approvals.support.IntegrationTest;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A hosted database (e.g. Neon) starts with only the owner account. The beforeMigrate callback
 * must create the limited application role itself, and the policies must apply to that role.
 */
class AppRoleBootstrapTest extends IntegrationTest {

    @Test
    void migratingAnEmptyDatabaseCreatesALimitedAppRole() throws SQLException {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String database = "fresh_" + suffix;
        String role = "boot_app_" + suffix;
        String password = "Zm9v+YmFy/" + suffix + "=="; // base64-style, like Render's generated values
        try (Connection owner = ownerConnection()) {
            owner.createStatement().execute("CREATE DATABASE " + database);
        }
        String url = POSTGRES.getJdbcUrl().replace("/" + POSTGRES.getDatabaseName(), "/" + database);

        Flyway.configure()
                .dataSource(url, POSTGRES.getUsername(), POSTGRES.getPassword())
                .locations("classpath:db/migration", "classpath:db/callback")
                .placeholders(Map.of("app_role", role, "app_password", password))
                .load()
                .migrate();

        try (Connection app = DriverManager.getConnection(url, role, password);
             ResultSet rs = app.createStatement().executeQuery(
                     "select rolsuper, rolbypassrls, (select count(*) from users) as visible_users "
                             + "from pg_roles where rolname = current_user")) {
            rs.next();
            assertThat(rs.getBoolean("rolsuper")).isFalse();
            assertThat(rs.getBoolean("rolbypassrls")).isFalse();
            assertThat(rs.getInt("visible_users")).isZero();
        }
    }
}
