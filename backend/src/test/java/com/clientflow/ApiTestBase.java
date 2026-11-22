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
abstract class ApiTestBase {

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
        p.add("DEMO_PAYMENTS", () -> "true");
        p.add("RAZORPAY_WEBHOOK_SECRET", () -> "webhook-test-secret");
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
        String managerCookie = join(admin, slug, "manager@example.com", "MANAGER", null);
        UUID manager = id(call("GET", "/api/auth/me", null, managerCookie));
        UUID mine = id(call("POST", "/api/clients", Map.of("name", "Mine", "stateCode", "33", "managerId", manager), admin));
        UUID other = id(call("POST", "/api/clients", Map.of("name", "Other", "stateCode", "29"), admin));
        String clientCookie = join(admin, slug, "client@example.com", "CLIENT", mine);
        UUID clientUser = id(call("GET", "/api/auth/me", null, clientCookie));
        return new Agency(slug, admin, tenant, adminId, manager, managerCookie, mine, other, clientCookie, clientUser);
    }

    /** The only way to get a second user: invite, then accept. */
    String join(String admin, String slug, String email, String role, UUID client) throws Exception {
        var accepted = call("POST", "/api/auth/invite/accept",
                Map.of("token", invite(admin, email, role, client), "password", PASSWORD), null);
        assertThat(accepted.status()).isEqualTo(201);
        return accepted.cookie();
    }

    String invite(String admin, String email, String role, UUID client) throws Exception {
        var body = new HashMap<String, Object>(Map.of("name", role, "email", email, "role", role));
        if (client != null) body.put("clientId", client);
        var created = call("POST", "/api/invites", body, admin);
        assertThat(created.status()).isEqualTo(201);
        return created.body().get("token").asString();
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
}
