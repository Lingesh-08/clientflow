package com.clientflow.tenancy;

import jakarta.persistence.EntityManagerFactory;
import org.hibernate.context.spi.CurrentTenantIdentifierResolver;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.hibernate.autoconfigure.HibernatePropertiesCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;
import java.util.UUID;

@Configuration
class TenancyConfig {

    private static final UUID NO_TENANT = new UUID(0, 0);

    /** Layer 2: Hibernate adds tenant_id to queries on @TenantId entities. */
    @Bean
    HibernatePropertiesCustomizer tenantResolver() {
        var resolver = new CurrentTenantIdentifierResolver<Object>() {
            @Override
            public Object resolveCurrentTenantIdentifier() {
                var s = TenantContext.current();
                return s == null ? NO_TENANT : s.tenantId();
            }

            @Override
            public boolean validateExistingCurrentSessions() {
                return true;
            }
        };
        return properties -> properties.put("hibernate.tenant_identifier_resolver", resolver);
    }

    /** Layer 3: Postgres RLS gets the same scope. */
    @Bean
    TenantTransactionManager transactionManager(EntityManagerFactory emf, DataSource dataSource) {
        return new TenantTransactionManager(emf, dataSource);
    }

    /** Supabase's "postgres" user skips RLS, so using it by mistake must stop the app. */
    @Bean
    ApplicationRunner refuseUnsafeDatabaseUser(JdbcTemplate jdbc) {
        return args -> {
            Boolean unsafe = jdbc.queryForObject("""
                    SELECT r.rolsuper OR r.rolbypassrls OR EXISTS (
                        SELECT 1 FROM pg_tables t
                        WHERE t.schemaname = 'clientflow' AND t.tableowner = current_user)
                    FROM pg_roles r WHERE r.rolname = current_user""", Boolean.class);
            if (!Boolean.FALSE.equals(unsafe)) {
                throw new IllegalStateException("The app's database user can bypass RLS. Use clientflow_app.");
            }
        };
    }
}
