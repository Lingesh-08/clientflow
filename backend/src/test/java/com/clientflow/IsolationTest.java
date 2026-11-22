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

/** Real HTTP, real Postgres, and the same limited database user as production. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class IsolationTest {

    static final EmbeddedPostgres PG = startPostgres();
    static final String PASSWORD = UUID.randomUUID().toString();

    static EmbeddedPostgres startPostgres() {
        try {
            return EmbeddedPostgres.start();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @DynamicPropertySource
    static void config(DynamicPropertyRegistry p) {
        String secret = UUID.randomUUID().toString().replace("-", "");
        p.add("DB_URL", () -> "jdbc:postgresql://localhost:" + PG.getPort() + "/postgres");
        p.add("DB_OWNER_USER", () -> "postgres");
        p.add("DB_OWNER_PASSWORD", () -> "postgres");
        p.add("DB_APP_PASSWORD", () -> secret);
        p.add("JWT_SECRET", () -> secret + secret);
        p.add("COOKIE_SECURE", () -> "false");
        p.add("DB_POOL_SIZE", () -> "3"); // small pool, so connections are certainly reused
    }

    @LocalServerPort int port;
    @Autowired JdbcTemplate jdbc;
    @Autowired TransactionTemplate tx;
    @Autowired ClientRepository clients;

    final HttpClient http = HttpClient.newHttpClient();
    final ObjectMapper json = new ObjectMapper();

    record Res(int status, JsonNode body, String cookie, String setCookie) {}

    record Agency(String slug, String cookie, UUID tenant, UUID admin, UUID manager, String managerCookie,
                  UUID mine, UUID other, String clientCookie, UUID clientUser) {}

    Agency a, b;

    @BeforeEach
    void twoAgencies() throws Exception {
        a = agency();
        b = agency();
    }

    Res call(String method, String path, Object body, String cookie) throws Exception {
        return call(method, path, body, cookie, true);
    }

    Res call(String method, String path, Object body, String cookie, boolean csrfHeader) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .header("Content-Type", "application/json")
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
        if (cookie != null) request.header("Cookie", cookie);
        if (csrfHeader) request.header("X-ClientFlow", "1");
        var r = http.send(request.build(), HttpResponse.BodyHandlers.ofString());
        String set = r.headers().firstValue("set-cookie").orElse(null);
        return new Res(r.statusCode(), r.body().isBlank() ? null : json.readTree(r.body()),
                set == null ? null : set.split(";")[0], set);
    }

    Agency agency() throws Exception {
        String slug = "agency-" + UUID.randomUUID().toString().substring(0, 8);
        var reg = call("POST", "/api/auth/register", Map.of("agencyName", slug, "workspace", slug, "stateCode", "33",
                "name", "Admin", "email", "admin@example.com", "password", PASSWORD), null);
        assertThat(reg.status()).isEqualTo(201);
        String admin = reg.cookie();
        UUID adminId = id(call("GET", "/api/auth/me", null, admin));
        UUID tenant = jdbc.queryForObject("SELECT clientflow.tenant_id_for_slug(?)", UUID.class, slug);
        UUID manager = id(call("POST", "/api/users", Map.of("name", "Manager", "email", "manager@example.com",
                "password", PASSWORD, "role", "MANAGER"), admin));
        UUID mine = id(call("POST", "/api/clients", Map.of("name", "Mine", "stateCode", "33", "managerId", manager), admin));
        UUID other = id(call("POST", "/api/clients", Map.of("name", "Other", "stateCode", "29"), admin));
        UUID clientUser = id(call("POST", "/api/users", Map.of("name", "External", "email", "client@example.com",
                "password", PASSWORD, "role", "CLIENT", "clientId", mine), admin));
        return new Agency(slug, admin, tenant, adminId, manager, login(slug, "manager@example.com").cookie(),
                mine, other, login(slug, "client@example.com").cookie(), clientUser);
    }

    UUID id(Res r) {
        assertThat(r.status()).isBetween(200, 201);
        return UUID.fromString(r.body().get("id").asString());
    }

    Res login(String slug, String email) throws Exception {
        return call("POST", "/api/auth/login", Map.of("workspace", slug, "email", email, "password", PASSWORD), null);
    }

    List<String> clientIds(String cookie) throws Exception {
        var ids = new ArrayList<String>();
        for (JsonNode n : call("GET", "/api/clients", null, cookie).body()) ids.add(n.get("id").asString());
        return ids;
    }

    <T> T as(Scope scope, Supplier<T> work) {
        return TenantContext.callAs(scope, () -> tx.execute(status -> work.get()));
    }

    Scope admin(Agency x) {
        return new Scope(x.tenant(), x.admin(), "ADMIN", null);
    }

    // ---- level 1: agency vs agency

    @Test
    void agencyListsOnlyItsOwnClients() throws Exception {
        assertThat(clientIds(a.cookie())).containsExactlyInAnyOrder(a.mine().toString(), a.other().toString());
    }

    @Test
    void agencyCannotReadEditOrDeleteAnotherAgencysClient() throws Exception {
        String path = "/api/clients/" + b.mine();
        assertThat(call("GET", path, null, a.cookie()).status()).isEqualTo(404);
        assertThat(call("PUT", path, Map.of("name", "Hacked", "stateCode", "33"), a.cookie()).status()).isEqualTo(404);
        assertThat(call("DELETE", path, null, a.cookie()).status()).isEqualTo(404);
        assertThat(call("GET", path, null, b.cookie()).body().get("name").asString()).isEqualTo("Mine");
    }

    @Test
    void agencyCannotBorrowAnotherAgencysManagerOrClient() throws Exception {
        assertThat(call("POST", "/api/clients", Map.of("name", "X", "stateCode", "33", "managerId", b.manager()),
                a.cookie()).status()).isEqualTo(400);
        assertThat(call("POST", "/api/users", Map.of("name", "X", "email", "x@example.com", "password", PASSWORD,
                "role", "CLIENT", "clientId", b.mine()), a.cookie()).status()).isEqualTo(400);
    }

    @Test
    void agencyCannotDeactivateAnotherAgencysUser() throws Exception {
        assertThat(call("POST", "/api/users/" + b.manager() + "/deactivate", null, a.cookie()).status()).isEqualTo(404);
        assertThat(call("GET", "/api/auth/me", null, b.managerCookie()).status()).isEqualTo(200);
    }

    @Test
    void auditShowsOnlyOwnAgency() throws Exception {
        var entries = call("GET", "/api/audit", null, a.cookie()).body();
        assertThat(entries.size()).isEqualTo(5);
        assertThat(entries.toString()).contains(a.slug()).doesNotContain(b.slug());
    }

    // ---- level 2: inside one agency

    @Test
    void managerSeesOnlyAssignedClients() throws Exception {
        assertThat(clientIds(a.managerCookie())).containsExactly(a.mine().toString());
        assertThat(call("GET", "/api/clients/" + a.other(), null, a.managerCookie()).status()).isEqualTo(404);
    }

    @Test
    void externalClientSeesOnlyItself() throws Exception {
        assertThat(clientIds(a.clientCookie())).containsExactly(a.mine().toString());
        assertThat(call("GET", "/api/clients/" + a.other(), null, a.clientCookie()).status()).isEqualTo(404);
    }

    @Test
    void nonAdminsCannotUseAdminEndpoints() throws Exception {
        for (String cookie : List.of(a.managerCookie(), a.clientCookie())) {
            assertThat(call("GET", "/api/users", null, cookie).status()).isEqualTo(403);
            assertThat(call("GET", "/api/audit", null, cookie).status()).isEqualTo(403);
            assertThat(call("POST", "/api/clients", Map.of("name", "X", "stateCode", "33"), cookie).status()).isEqualTo(403);
            assertThat(call("DELETE", "/api/clients/" + a.mine(), null, cookie).status()).isEqualTo(403);
        }
    }

    // ---- layer 3: what if the Java code has a bug? These skip every controller check.

    @Test
    void appUserCannotBypassRls() {
        assertThat(jdbc.queryForObject("SELECT current_user", String.class)).isEqualTo("clientflow_app");
        assertThat(jdbc.queryForObject("SELECT rolsuper OR rolbypassrls FROM pg_roles WHERE rolname = current_user",
                Boolean.class)).isFalse();
    }

    @Test
    void sqlWithoutScopeSeesNothing() {
        for (String table : List.of("tenants", "users", "clients", "audit_logs")) {
            assertThat(jdbc.queryForObject("SELECT count(*) FROM clientflow." + table, Integer.class)).isZero();
        }
    }

    @Test
    void rawSqlWithoutWhereStillSeesOneAgency() {
        assertThat(as(admin(a), () -> jdbc.queryForList("SELECT id FROM clientflow.clients", UUID.class)))
                .containsExactlyInAnyOrder(a.mine(), a.other());
    }

    @Test
    void rawUpdateAndDeleteCannotTouchAnotherAgency() {
        assertThat(as(admin(a), () -> jdbc.update("UPDATE clientflow.clients SET name = 'Hacked' WHERE id = ?", b.other()))).isZero();
        assertThat(as(admin(a), () -> jdbc.update("DELETE FROM clientflow.clients WHERE id = ?", b.other()))).isZero();
    }

    @Test
    void rawInsertCannotPlantARowInAnotherAgency() {
        assertThatThrownBy(() -> as(admin(a), () -> jdbc.update(
                "INSERT INTO clientflow.clients (id, tenant_id, name, state_code) VALUES (?, ?, 'Planted', '33')",
                UUID.randomUUID(), b.tenant())))
                .isInstanceOf(DataAccessException.class).hasStackTraceContaining("row-level security");
    }

    @Test
    void foreignKeyCannotPointAcrossAgencies() {
        assertThatThrownBy(() -> as(admin(a), () -> jdbc.update(
                "UPDATE clientflow.clients SET manager_id = ? WHERE id = ?", b.manager(), a.other())))
                .isInstanceOf(DataAccessException.class).hasStackTraceContaining("foreign key");
    }

    @Test
    void rawSqlAlsoSeparatesClientsInsideAnAgency() {
        var external = new Scope(a.tenant(), a.clientUser(), "CLIENT", a.mine());
        assertThat(as(external, () -> jdbc.queryForList("SELECT id FROM clientflow.clients", UUID.class))).containsExactly(a.mine());
        assertThat(as(external, () -> jdbc.update("UPDATE clientflow.clients SET name = 'Hacked'"))).isZero();
    }

    @Test
    void usersCannotPromoteThemselves() {
        assertThatThrownBy(() -> as(admin(a), () -> jdbc.update(
                "UPDATE clientflow.users SET role = 'ADMIN' WHERE id = ?", a.manager())))
                .isInstanceOf(DataAccessException.class).hasStackTraceContaining("permission denied");
    }

    @Test
    void hibernateFiltersByTenant() {
        assertThat(as(admin(a), () -> clients.findById(b.mine()))).isEmpty();
        assertThat(as(admin(a), () -> clients.findAll().stream().map(Client::getId).toList())).doesNotContain(b.mine(), b.other());
    }

    @Test
    void auditCannotBeChangedByAppOrEvenOwner() {
        assertThatThrownBy(() -> as(admin(a), () -> jdbc.update("DELETE FROM clientflow.audit_logs")))
                .hasStackTraceContaining("permission denied");
        var owner = new JdbcTemplate(PG.getPostgresDatabase());
        for (String sql : List.of("UPDATE clientflow.audit_logs SET detail = 'x'",
                "DELETE FROM clientflow.audit_logs", "TRUNCATE clientflow.audit_logs")) {
            assertThatThrownBy(() -> owner.execute(sql)).hasStackTraceContaining("append-only");
        }
    }

    @Test
    void reusedThreadsAndConnectionsNeverLeakScope() throws Exception {
        try (var pool = Executors.newFixedThreadPool(30)) {
            var jobs = new ArrayList<Callable<Boolean>>();
            for (int i = 0; i < 400; i++) {
                int kind = i % 4;
                jobs.add(() -> switch (kind) {
                    case 0 -> Set.copyOf(clientIds(a.cookie())).equals(Set.of(a.mine().toString(), a.other().toString()));
                    case 1 -> Set.copyOf(clientIds(b.cookie())).equals(Set.of(b.mine().toString(), b.other().toString()));
                    case 2 -> clientIds(a.clientCookie()).equals(List.of(a.mine().toString()));
                    default -> call("GET", "/api/clients", null, null).status() == 401;
                });
            }
            for (var result : pool.invokeAll(jobs)) assertThat(result.get()).isTrue();
        }
    }

    // ---- login and session

    @Test
    void forgedOrMissingSessionIsRejected() throws Exception {
        String[] parts = a.cookie().split("\\.");
        String otherPayload = parts[0] + "." + b.cookie().split("\\.")[1] + "." + parts[2];
        assertThat(call("GET", "/api/clients", null, otherPayload).status()).isEqualTo(401);
        assertThat(call("GET", "/api/clients", null, "clientflow_session=garbage").status()).isEqualTo(401);
        assertThat(call("GET", "/api/clients", null, null).status()).isEqualTo(401);
    }

    @Test
    void sessionCookieIsHardened() throws Exception {
        assertThat(login(a.slug(), "admin@example.com").setCookie()).contains("HttpOnly", "SameSite=Strict");
    }

    @Test
    void writesWithoutCsrfHeaderAreRejected() throws Exception {
        assertThat(call("POST", "/api/clients", Map.of("name", "X", "stateCode", "33"), a.cookie(), false).status())
                .isEqualTo(403);
    }

    @Test
    void deactivationWorksImmediately() throws Exception {
        assertThat(call("POST", "/api/users/" + a.manager() + "/deactivate", null, a.cookie()).status()).isEqualTo(204);
        assertThat(call("GET", "/api/auth/me", null, a.managerCookie()).status()).isEqualTo(401);
        assertThat(login(a.slug(), "manager@example.com").status()).isEqualTo(401);
    }

    @Test
    void passwordGuessingIsRateLimited() throws Exception {
        var guess = Map.of("workspace", a.slug(), "email", "victim@example.com", "password", "wrong-password");
        for (int i = 0; i < 10; i++) assertThat(call("POST", "/api/auth/login", guess, null).status()).isEqualTo(401);
        assertThat(call("POST", "/api/auth/login", guess, null).status()).isEqualTo(429);
    }

    @Test
    void invalidInputAndDuplicatesGetClearErrors() throws Exception {
        var bad = call("POST", "/api/clients", Map.of("name", "X", "stateCode", "99"), a.cookie());
        assertThat(bad.status()).isEqualTo(400);
        assertThat(bad.body().get("detail").asString()).contains("GST state code");
        assertThat(call("POST", "/api/clients", Map.of("name", "Mine", "stateCode", "33"), a.cookie()).status()).isEqualTo(409);
    }

    @Test
    void failedChangeLeavesNoAuditRow() throws Exception {
        assertThat(call("DELETE", "/api/clients/" + a.mine(), null, a.cookie()).status()).isEqualTo(409); // has a user
        assertThat(call("GET", "/api/audit", null, a.cookie()).body().size()).isEqualTo(5);
    }

    @Test
    void adminEditAndDeleteAreAudited() throws Exception {
        String path = "/api/clients/" + a.other();
        assertThat(call("PUT", path, Map.of("name", "Renamed", "stateCode", "27"), a.cookie()).status()).isEqualTo(200);
        assertThat(call("DELETE", path, null, a.cookie()).status()).isEqualTo(204);
        assertThat(call("GET", "/api/audit", null, a.cookie()).body().toString()).contains("CLIENT_UPDATED", "CLIENT_DELETED");
    }
}
