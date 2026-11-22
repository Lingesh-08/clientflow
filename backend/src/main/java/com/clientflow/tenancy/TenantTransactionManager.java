package com.clientflow.tenancy;

import jakarta.persistence.EntityManagerFactory;
import org.springframework.jdbc.datasource.DataSourceUtils;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.TransactionDefinition;

import javax.sql.DataSource;
import java.sql.SQLException;
import java.util.Objects;

/**
 * Tells Postgres who is asking, at the start of every transaction. set_config(..., true) lasts
 * for that transaction only, so a pooled connection carries nothing to the next request.
 */
public class TenantTransactionManager extends JpaTransactionManager {

    private static final String SET_SCOPE = """
            SELECT set_config('app.tenant_id', ?, true), set_config('app.user_id', ?, true),
                   set_config('app.role', ?, true), set_config('app.client_id', ?, true)""";

    public TenantTransactionManager(EntityManagerFactory emf, DataSource dataSource) {
        super(emf);
        setDataSource(dataSource);
    }

    @Override
    protected void doBegin(Object transaction, TransactionDefinition definition) {
        super.doBegin(transaction, definition);
        var s = TenantContext.current();
        var connection = DataSourceUtils.getConnection(Objects.requireNonNull(getDataSource()));
        try (var sql = connection.prepareStatement(SET_SCOPE)) {
            sql.setString(1, s == null ? "" : text(s.tenantId()));
            sql.setString(2, s == null ? "" : text(s.userId()));
            sql.setString(3, s == null ? "" : text(s.role()));
            sql.setString(4, s == null ? "" : text(s.clientId()));
            sql.execute();
        } catch (SQLException e) {
            doCleanupAfterCompletion(transaction);
            throw new CannotCreateTransactionException("Could not set the tenant scope", e);
        } finally {
            DataSourceUtils.releaseConnection(connection, getDataSource());
        }
    }

    private static String text(Object value) {
        return value == null ? "" : value.toString();
    }
}
