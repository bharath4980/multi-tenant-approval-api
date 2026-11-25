package io.github.bharath4980.approvals.db;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.bharath4980.approvals.support.ApiClient.Scenario;
import io.github.bharath4980.approvals.support.ApiClient.TenantFixture;
import io.github.bharath4980.approvals.support.IntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Proves isolation at the database layer with plain SQL, independent of any Java code:
 * even a query with no WHERE clause only returns the current tenant's rows.
 */
class RowLevelSecurityTest extends IntegrationTest {

    private Scenario a;
    private TenantFixture b;
    private JsonNode requestOfA;

    @BeforeEach
    void setUp() {
        a = api.expenseScenario();
        b = api.newTenant();
        requestOfA = api.submitOk(a.employee().token(), a.workflowId(), "1500");
    }

    @Test
    void appRoleIsNeitherSuperuserNorAllowedToBypassRls() throws SQLException {
        try (Connection c = appConnection();
             ResultSet rs = c.createStatement().executeQuery(
                     "select rolsuper, rolbypassrls from pg_roles where rolname = current_user")) {
            rs.next();
            assertThat(rs.getBoolean("rolsuper")).isFalse();
            assertThat(rs.getBoolean("rolbypassrls")).isFalse();
        }
    }

    @Test
    void withoutTenantSettingNoRowsAreVisible() throws SQLException {
        try (Connection c = appConnection()) {
            assertThat(count(c, "users")).isZero();
            assertThat(count(c, "approval_requests")).isZero();
            assertThat(count(c, "audit_events")).isZero();
        }
    }

    @Test
    void emptyTenantSettingFailsClosedInsteadOfErroring() throws SQLException {
        try (Connection c = appConnection()) {
            setTenant(c, "");
            assertThat(count(c, "users")).isZero();
        }
    }

    @Test
    void unfilteredSelectOnlyReturnsCurrentTenantRows() throws SQLException {
        try (Connection c = appConnection()) {
            setTenant(c, a.tenant().id().toString());
            assertThat(tenantIds(c, "users")).containsOnly(a.tenant().id()).hasSize(5);
            assertThat(tenantIds(c, "approval_requests")).containsOnly(a.tenant().id());

            setTenant(c, b.id().toString());
            assertThat(tenantIds(c, "users")).containsOnly(b.id()).hasSize(1);
            assertThat(count(c, "approval_requests")).isZero();
        }
    }

    @Test
    void lookingUpAnotherTenantsRowByIdFindsNothing() throws SQLException {
        try (Connection c = appConnection()) {
            setTenant(c, b.id().toString());
            try (PreparedStatement ps = c.prepareStatement("select count(*) from approval_requests where id = ?")) {
                ps.setObject(1, UUID.fromString(requestOfA.get("id").asText()));
                ResultSet rs = ps.executeQuery();
                rs.next();
                assertThat(rs.getInt(1)).isZero();
            }
        }
    }

    @Test
    void cannotInsertRowForAnotherTenant() throws SQLException {
        try (Connection c = appConnection()) {
            setTenant(c, b.id().toString());
            try (PreparedStatement ps = c.prepareStatement(
                    "insert into workflows (id, tenant_id, name, request_type) values (?, ?, 'x', 'EXPENSE')")) {
                ps.setObject(1, UUID.randomUUID());
                ps.setObject(2, a.tenant().id());
                assertThatThrownBy(ps::executeUpdate)
                        .isInstanceOf(SQLException.class)
                        .hasMessageContaining("row-level security");
            }
        }
    }

    @Test
    void cannotMoveOwnRowIntoAnotherTenant() throws SQLException {
        try (Connection c = appConnection()) {
            setTenant(c, b.id().toString());
            try (PreparedStatement ps = c.prepareStatement("update users set tenant_id = ? where id = ?")) {
                ps.setObject(1, a.tenant().id());
                ps.setObject(2, b.admin().id());
                assertThatThrownBy(ps::executeUpdate)
                        .isInstanceOf(SQLException.class)
                        .hasMessageContaining("row-level security");
            }
        }
    }

    @Test
    void updatesCannotReachAnotherTenantsRows() throws SQLException {
        try (Connection c = appConnection()) {
            setTenant(c, b.id().toString());
            int updated = c.createStatement().executeUpdate("update approval_requests set title = 'hacked'");
            assertThat(updated).isZero();
        }
    }

    @Test
    void appRoleCannotUpdateOrDeleteAuditHistory() throws SQLException {
        try (Connection c = appConnection()) {
            setTenant(c, a.tenant().id().toString());
            assertThat(count(c, "audit_events")).isPositive();
            assertThatThrownBy(() -> c.createStatement().executeUpdate("update audit_events set comment = 'edited'"))
                    .isInstanceOf(SQLException.class).hasMessageContaining("permission denied");
            assertThatThrownBy(() -> c.createStatement().executeUpdate("delete from audit_events"))
                    .isInstanceOf(SQLException.class).hasMessageContaining("permission denied");
        }
    }

    @Test
    void evenTheOwnerCannotRewriteAuditHistory() throws SQLException {
        try (Connection c = ownerConnection()) {
            assertThatThrownBy(() -> c.createStatement().executeUpdate("update audit_events set comment = 'edited'"))
                    .isInstanceOf(SQLException.class).hasMessageContaining("append-only");
            assertThatThrownBy(() -> c.createStatement().executeUpdate("delete from audit_events"))
                    .isInstanceOf(SQLException.class).hasMessageContaining("append-only");
        }
    }

    @Test
    void compositeForeignKeyBlocksChildRowPointingAtAnotherTenantsParent() throws SQLException {
        // Owner connection bypasses RLS, so only the (tenant_id, request_id) foreign key can stop this.
        try (Connection c = ownerConnection();
             PreparedStatement ps = c.prepareStatement("""
                     insert into request_steps (id, tenant_id, request_id, step_order, name, approver_role, status)
                     values (?, ?, ?, 99, 'sneaky', 'MANAGER', 'PENDING')""")) {
            ps.setObject(1, UUID.randomUUID());
            ps.setObject(2, b.id());
            ps.setObject(3, UUID.fromString(requestOfA.get("id").asText()));
            assertThatThrownBy(ps::executeUpdate)
                    .isInstanceOf(SQLException.class).hasMessageContaining("fk_request_steps_request");
        }
    }

    private static void setTenant(Connection c, String tenantId) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("select set_config('app.tenant_id', ?, false)")) {
            ps.setString(1, tenantId);
            ps.execute();
        }
    }

    private static int count(Connection c, String table) throws SQLException {
        try (ResultSet rs = c.createStatement().executeQuery("select count(*) from " + table)) {
            rs.next();
            return rs.getInt(1);
        }
    }

    private static List<UUID> tenantIds(Connection c, String table) throws SQLException {
        List<UUID> ids = new ArrayList<>();
        try (ResultSet rs = c.createStatement().executeQuery("select tenant_id from " + table)) {
            while (rs.next()) {
                ids.add(rs.getObject(1, UUID.class));
            }
        }
        return ids;
    }
}
