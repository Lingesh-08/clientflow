package com.clientflow;

import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** A database that already has phase 1 data must upgrade without losing it. */
class MigrationUpgradeTest {

    @Test
    void phase1DataSurvivesTheUpgrade() throws Exception {
        try (var pg = EmbeddedPostgres.start()) {
            var config = Flyway.configure().dataSource(pg.getPostgresDatabase()).schemas("clientflow")
                    .defaultSchema("clientflow").placeholders(Map.of("appPassword", "upgradetest"));
            config.target("1").load().migrate();

            var db = new JdbcTemplate(pg.getPostgresDatabase());
            UUID tenant = UUID.randomUUID();
            db.update("INSERT INTO clientflow.tenants (id, slug, name, state_code) VALUES (?, 'old', 'Old', '33')", tenant);
            db.update("""
                    INSERT INTO clientflow.users (id, tenant_id, email, password_hash, name, role)
                    VALUES (?, ?, 'a@example.com', 'hash', 'A', 'ADMIN')""", UUID.randomUUID(), tenant);

            config.target("latest").load().migrate();

            assertThat(db.queryForObject("SELECT password_hash FROM clientflow.users", String.class)).isEqualTo("hash");
            assertThat(db.queryForObject("SELECT count(*) FROM clientflow.deliverables", Integer.class)).isZero();
        }
    }
}
