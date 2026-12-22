package com.nexus.product.datasource;

import com.nexus.product.context.TenantContext;
import org.springframework.jdbc.datasource.DelegatingDataSource;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;

/**
 * Define o Tenant na própria conexão que vai executar a consulta.
 *
 * O pool reaproveita conexões entre requisições, então o valor é regravado a cada
 * empréstimo. Sem Tenant no contexto ele fica vazio, e o RLS não devolve nenhuma linha.
 */
public class TenantAwareDataSource extends DelegatingDataSource {

    private static final String SET_TENANT = "SELECT set_config('app.current_tenant', ?, false)";

    public TenantAwareDataSource(DataSource target) {
        super(target);
    }

    @Override
    public Connection getConnection() throws SQLException {
        return bindTenant(super.getConnection());
    }

    @Override
    public Connection getConnection(String username, String password) throws SQLException {
        return bindTenant(super.getConnection(username, password));
    }

    private Connection bindTenant(Connection connection) throws SQLException {
        String tenantId = TenantContext.getTenantId();
        try (PreparedStatement statement = connection.prepareStatement(SET_TENANT)) {
            statement.setString(1, tenantId == null ? "" : tenantId);
            statement.execute();
            return connection;
        } catch (SQLException e) {
            connection.close();
            throw e;
        }
    }
}
