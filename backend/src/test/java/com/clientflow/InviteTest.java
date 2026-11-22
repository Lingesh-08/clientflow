package com.clientflow;

import com.clientflow.client.Client;
import com.clientflow.client.ClientRepository;
import com.clientflow.tenancy.TenantContext;
import com.clientflow.tenancy.TenantContext.Scope;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.*;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.URI;
import java.net.http.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.*;

/** Phase 2: invite links. */
class InviteTest extends ApiTestBase {

    int accept(String token) throws Exception {
        return call("POST", "/api/auth/invite/accept", Map.of("token", token, "password", PASSWORD), null).status();
    }

    @Test
    void previewThenAcceptCreatesTheAccount() throws Exception {
        String token = invite(a.cookie(), "new@example.com", "MANAGER", null);
        var preview = call("POST", "/api/auth/invite/preview", Map.of("token", token), null);
        assertThat(preview.body().get("workspace").asString()).isEqualTo(a.slug());
        assertThat(accept(token)).isEqualTo(201);
        assertThat(login(a.slug(), "new@example.com").status()).isEqualTo(204);
    }

    @Test
    void linkWorksOnlyOnceEvenUnderARace() throws Exception {
        String token = invite(a.cookie(), "race@example.com", "MANAGER", null);
        try (var pool = Executors.newFixedThreadPool(10)) {
            var jobs = new ArrayList<Callable<Integer>>();
            for (int i = 0; i < 10; i++) jobs.add(() -> accept(token));
            var codes = new ArrayList<Integer>();
            for (var f : pool.invokeAll(jobs)) codes.add(f.get());
            assertThat(codes).containsOnly(201, 410);
            assertThat(Collections.frequency(codes, 201)).isEqualTo(1);
        }
    }

    @Test
    void expiredLinkFails() throws Exception {
        String token = invite(a.cookie(), "late@example.com", "MANAGER", null);
        new JdbcTemplate(PG.getPostgresDatabase()).update(
                "UPDATE clientflow.invites SET expires_at = now() - interval '1 second' WHERE tenant_id = ? AND email = 'late@example.com'",
                a.tenant());
        assertThat(accept(token)).isEqualTo(410);
    }

    @Test
    void revokedLinkFailsAndAnyAdminOfTheAgencyCanRevoke() throws Exception {
        var created = call("POST", "/api/invites", Map.of("name", "X", "email", "x@example.com", "role", "MANAGER"), a.cookie());
        String second = join(a.cookie(), a.slug(), "admin2@example.com", "ADMIN", null);
        assertThat(call("DELETE", "/api/invites/" + id(created), null, b.cookie()).status()).isEqualTo(404);
        assertThat(call("DELETE", "/api/invites/" + id(created), null, second).status()).isEqualTo(204);
        assertThat(accept(created.body().get("token").asString())).isEqualTo(410);
    }

    @Test
    void invitingAgainReplacesTheOldLink() throws Exception {
        String old = invite(a.cookie(), "again@example.com", "MANAGER", null);
        String fresh = invite(a.cookie(), "again@example.com", "MANAGER", null);
        assertThat(accept(old)).isEqualTo(410);
        assertThat(accept(fresh)).isEqualTo(201);
    }

    @Test
    void linksOfADeactivatedAdminStopWorking() throws Exception {
        String second = join(a.cookie(), a.slug(), "admin2@example.com", "ADMIN", null);
        UUID secondId = id(call("GET", "/api/auth/me", null, second));
        String token = invite(second, "late@example.com", "ADMIN", null);
        assertThat(call("POST", "/api/users/" + secondId + "/deactivate", null, a.cookie()).status()).isEqualTo(204);
        assertThat(accept(token)).isEqualTo(410);
    }

    @Test
    void junkTokenFailsAndExistingUsersCannotBeInvited() throws Exception {
        assertThat(accept("not-a-token")).isEqualTo(410);
        assertThat(call("POST", "/api/invites", Map.of("name", "X", "email", "manager@example.com", "role", "ADMIN"),
                a.cookie()).status()).isEqualTo(409);
    }

    @Test
    void onlyAdminsInviteAndOnlySeeTheirAgency() throws Exception {
        invite(b.cookie(), "secret@example.com", "MANAGER", null);
        assertThat(call("GET", "/api/invites", null, a.cookie()).body().size()).isZero();
        for (String cookie : List.of(a.managerCookie(), a.clientCookie())) {
            assertThat(call("POST", "/api/invites", Map.of("name", "X", "email", "x@example.com", "role", "ADMIN"), cookie).status())
                    .isEqualTo(403);
        }
    }

    @Test
    void tokenHashCannotBeReadByTheApp() {
        assertThatThrownBy(() -> as(admin(a), () -> jdbc.queryForList("SELECT token_hash FROM clientflow.invites")))
                .hasStackTraceContaining("permission denied");
    }

    @Test
    void adminsCanNoLongerCreateAccountsDirectly() {
        assertThatThrownBy(() -> as(admin(a), () -> jdbc.update("""
                INSERT INTO clientflow.users (id, tenant_id, email, password_hash, name, role)
                VALUES (?, ?, 'planted@example.com', 'x', 'Planted', 'ADMIN')""", UUID.randomUUID(), a.tenant())))
                .hasStackTraceContaining("row-level security");
    }
}
