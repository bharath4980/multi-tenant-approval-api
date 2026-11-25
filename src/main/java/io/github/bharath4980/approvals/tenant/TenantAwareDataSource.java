package io.github.bharath4980.approvals.tenant;

import org.springframework.jdbc.datasource.DelegatingDataSource;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.UUID;

/**
 * Wraps the connection pool. Every time a connection is borrowed it runs
 * {@code set_config('app.tenant_id', <tenant>, false)}, which is what the
 * PostgreSQL row-level security policies read.
 *
 * <p>The value is overwritten on <em>every</em> borrow, including with an empty
 * string when no tenant is bound, so a connection returned to the pool by one
 * tenant can never leak that tenant into the next borrower. An empty value makes
 * the policies match nothing (fail closed).
 */
public class TenantAwareDataSource extends DelegatingDataSource {

    static final String SET_TENANT_SQL = "select set_config('app.tenant_id', ?, false)";

    public TenantAwareDataSource(DataSource target) {
        super(target);
    }

    @Override
    public Connection getConnection() throws SQLException {
        return applyTenant(super.getConnection());
    }

    @Override
    public Connection getConnection(String username, String password) throws SQLException {
        return applyTenant(super.getConnection(username, password));
    }

    private Connection applyTenant(Connection connection) throws SQLException {
        String tenant = TenantContext.current().map(UUID::toString).orElse("");
        try (PreparedStatement statement = connection.prepareStatement(SET_TENANT_SQL)) {
            statement.setString(1, tenant);
            statement.execute();
            return connection;
        } catch (SQLException e) {
            connection.close();
            throw e;
        }
    }
}
