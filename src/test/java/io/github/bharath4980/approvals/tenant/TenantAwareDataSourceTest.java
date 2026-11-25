package io.github.bharath4980.approvals.tenant;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TenantAwareDataSourceTest {

    private final DataSource pool = mock(DataSource.class);
    private final Connection connection = mock(Connection.class);
    private final PreparedStatement statement = mock(PreparedStatement.class);
    private final TenantAwareDataSource dataSource = new TenantAwareDataSource(pool);

    @BeforeEach
    void setUp() throws SQLException {
        when(pool.getConnection()).thenReturn(connection);
        when(pool.getConnection(anyString(), anyString())).thenReturn(connection);
        when(connection.prepareStatement(TenantAwareDataSource.SET_TENANT_SQL)).thenReturn(statement);
    }

    @AfterEach
    void clear() {
        TenantContext.clear();
    }

    @Test
    void setsBoundTenantOnBorrowedConnection() throws SQLException {
        UUID tenant = UUID.randomUUID();
        TenantContext.bind(tenant);

        Connection borrowed = dataSource.getConnection();

        assertThat(borrowed).isSameAs(connection);
        verify(statement).setString(1, tenant.toString());
        verify(statement).execute();
    }

    @Test
    void setsEmptyTenantWhenNoneBoundSoPreviousValueIsNeverReused() throws SQLException {
        dataSource.getConnection();

        verify(statement).setString(1, "");
        verify(statement).execute();
    }

    @Test
    void appliesTenantForExplicitCredentialsToo() throws SQLException {
        UUID tenant = UUID.randomUUID();
        TenantContext.bind(tenant);

        dataSource.getConnection("u", "p");

        verify(statement).setString(1, tenant.toString());
    }

    @Test
    void closesConnectionAndRethrowsIfTenantCannotBeSet() throws SQLException {
        when(statement.execute()).thenThrow(new SQLException("db down"));

        assertThatThrownBy(dataSource::getConnection).isInstanceOf(SQLException.class).hasMessage("db down");
        verify(connection).close();
    }
}
