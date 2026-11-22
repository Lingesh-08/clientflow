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

/** Phase 2: the approval state machine, dependencies, and who can see what. */
class DeliverableTest extends ApiTestBase {

    UUID create(String cookie, UUID client, String title) throws Exception {
        return id(call("POST", "/api/deliverables", Map.of("clientId", client, "title", title), cookie));
    }

    int act(String cookie, UUID id, String action, int version, String note) throws Exception {
        var body = new HashMap<String, Object>(Map.of("action", action, "version", version));
        if (note != null) body.put("note", note);
        return call("POST", "/api/deliverables/" + id + "/actions", body, cookie).status();
    }

    UUID submitted(Agency x) throws Exception {
        UUID d = create(x.managerCookie(), x.mine(), "Logo");
        assertThat(act(x.managerCookie(), d, "START", 0, null)).isEqualTo(204);
        assertThat(act(x.managerCookie(), d, "SUBMIT", 1, "Version one")).isEqualTo(204);
        return d;
    }

    int depend(String cookie, UUID task, UUID needs) throws Exception {
        return call("PUT", "/api/deliverables/" + task + "/dependencies/" + needs, null, cookie).status();
    }

    Scope externalUser(Agency x) {
        return new Scope(x.tenant(), x.clientUser(), "CLIENT", x.mine());
    }

    @Test
    void fullReviewLoopWithHistory() throws Exception {
        UUID d = submitted(a);
        assertThat(act(a.clientCookie(), d, "REQUEST_CHANGES", 2, "Bigger text")).isEqualTo(204);
        assertThat(act(a.managerCookie(), d, "SUBMIT", 3, "Version two")).isEqualTo(204);
        assertThat(act(a.clientCookie(), d, "APPROVE", 4, null)).isEqualTo(204);
        var history = call("GET", "/api/deliverables/" + d + "/history", null, a.clientCookie()).body();
        assertThat(history.size()).isEqualTo(6);
        assertThat(history.get(5).get("status").asString()).isEqualTo("APPROVED");
        assertThat(history.get(5).get("actor").asString()).isEqualTo("CLIENT");
        assertThat(history.toString()).contains("Version one", "Bigger text", "Version two");
        assertThat(call("GET", "/api/audit", null, a.cookie()).body().toString()).contains("DELIVERABLE_APPROVED");
    }

    @Test
    void staffCannotApproveAndClientsCannotSubmit() throws Exception {
        UUID d = submitted(a);
        assertThat(act(a.cookie(), d, "APPROVE", 2, null)).isEqualTo(403);
        assertThat(act(a.managerCookie(), d, "APPROVE", 2, null)).isEqualTo(403);
        assertThat(act(a.clientCookie(), d, "SUBMIT", 2, "x")).isEqualTo(403);
    }

    @Test
    void invalidTransitionsAreRejected() throws Exception {
        UUID d = create(a.cookie(), a.mine(), "Draft");
        assertThat(act(a.cookie(), d, "SUBMIT", 0, "too early")).isEqualTo(409);
        UUID done = submitted(a);
        assertThat(act(a.clientCookie(), done, "APPROVE", 2, null)).isEqualTo(204);
        assertThat(act(a.clientCookie(), done, "REQUEST_CHANGES", 3, "too late")).isEqualTo(409);
    }

    @Test
    void notesAreRequiredWhereTheyMatter() throws Exception {
        UUID d = submitted(a);
        assertThat(act(a.clientCookie(), d, "REQUEST_CHANGES", 2, "  ")).isEqualTo(400);
    }

    @Test
    void cannotApproveAVersionYouHaveNotSeen() throws Exception {
        UUID d = submitted(a);
        assertThat(act(a.clientCookie(), d, "REQUEST_CHANGES", 2, "Fix")).isEqualTo(204);
        assertThat(act(a.managerCookie(), d, "SUBMIT", 3, "Different content")).isEqualTo(204);
        assertThat(act(a.clientCookie(), d, "APPROVE", 2, null)).isEqualTo(409);
    }

    @Test
    void simultaneousDecisionsHaveOneWinner() throws Exception {
        UUID d = submitted(a);
        try (var pool = Executors.newFixedThreadPool(20)) {
            var jobs = new ArrayList<Callable<Integer>>();
            for (int i = 0; i < 20; i++) {
                String action = i % 2 == 0 ? "APPROVE" : "REQUEST_CHANGES";
                jobs.add(() -> act(a.clientCookie(), d, action, 2, "decision"));
            }
            var codes = new ArrayList<Integer>();
            for (var f : pool.invokeAll(jobs)) codes.add(f.get());
            assertThat(codes).containsOnly(204, 409);
            assertThat(Collections.frequency(codes, 204)).isEqualTo(1);
        }
    }

    @Test
    void draftsAreHiddenFromClients() throws Exception {
        UUID d = create(a.cookie(), a.mine(), "Secret draft");
        assertThat(call("GET", "/api/deliverables", null, a.clientCookie()).body().size()).isZero();
        assertThat(call("GET", "/api/deliverables/" + d + "/history", null, a.clientCookie()).status()).isEqualTo(404);
    }

    @Test
    void managerOnlyWorksOnAssignedClients() throws Exception {
        UUID hidden = create(a.cookie(), a.other(), "Not yours");
        assertThat(call("GET", "/api/deliverables", null, a.managerCookie()).body().size()).isZero();
        assertThat(act(a.managerCookie(), hidden, "START", 0, null)).isEqualTo(404);
        assertThat(call("POST", "/api/deliverables", Map.of("clientId", a.other(), "title", "X"), a.managerCookie()).status())
                .isEqualTo(400);
    }

    @Test
    void otherClientInSameAgencySeesNothing() throws Exception {
        UUID d = submitted(a);
        String second = join(a.cookie(), a.slug(), "second@example.com", "CLIENT", a.other());
        assertThat(call("GET", "/api/deliverables", null, second).body().size()).isZero();
        assertThat(act(second, d, "APPROVE", 2, null)).isEqualTo(404);
    }

    @Test
    void otherAgencyCanDoNothing() throws Exception {
        UUID d = submitted(b);
        assertThat(call("GET", "/api/deliverables", null, a.cookie()).body().size()).isZero();
        assertThat(act(a.clientCookie(), d, "APPROVE", 2, null)).isEqualTo(404);
        assertThat(call("GET", "/api/deliverables/" + d + "/history", null, a.cookie()).status()).isEqualTo(404);
        assertThat(depend(a.cookie(), d, d)).isEqualTo(404);
        assertThat(call("POST", "/api/deliverables", Map.of("clientId", b.mine(), "title", "X"), a.cookie()).status())
                .isEqualTo(400);
    }

    @Test
    void clientsCannotCreateWork() throws Exception {
        assertThat(call("POST", "/api/deliverables", Map.of("clientId", a.mine(), "title", "X"), a.clientCookie()).status())
                .isEqualTo(403);
    }

    @Test
    void workWaitsForItsDependency() throws Exception {
        UUID design = create(a.cookie(), a.mine(), "Z design"), build = create(a.cookie(), a.mine(), "A build");
        assertThat(depend(a.cookie(), build, design)).isEqualTo(204);
        var list = call("GET", "/api/deliverables", null, a.cookie()).body();
        assertThat(list.get(0).get("title").asString()).isEqualTo("Z design");
        assertThat(list.get(1).get("blocked").asBoolean()).isTrue();
        assertThat(act(a.cookie(), build, "START", 0, null)).isEqualTo(409);
        assertThat(act(a.cookie(), design, "START", 0, null)).isEqualTo(204);
        assertThat(act(a.cookie(), design, "SUBMIT", 1, "Design")).isEqualTo(204);
        assertThat(act(a.clientCookie(), design, "APPROVE", 2, null)).isEqualTo(204);
        assertThat(act(a.cookie(), build, "START", 0, null)).isEqualTo(204);
        assertThat(call("DELETE", "/api/deliverables/" + build + "/dependencies/" + design, null, a.cookie()).status())
                .isEqualTo(409);
    }

    @Test
    void cyclesAndCrossClientDependenciesAreRejected() throws Exception {
        UUID x = create(a.cookie(), a.mine(), "X"), y = create(a.cookie(), a.mine(), "Y"), z = create(a.cookie(), a.mine(), "Z");
        assertThat(depend(a.cookie(), x, y)).isEqualTo(204);
        assertThat(depend(a.cookie(), y, z)).isEqualTo(204);
        assertThat(depend(a.cookie(), z, x)).isEqualTo(409);
        assertThat(depend(a.cookie(), x, x)).isEqualTo(409);
        assertThat(depend(a.cookie(), x, create(a.cookie(), a.other(), "Elsewhere"))).isEqualTo(400);
        assertThat(call("DELETE", "/api/deliverables/" + x + "/dependencies/" + y, null, a.cookie()).status()).isEqualTo(204);
    }

    @Test
    void oppositeEdgesAtTheSameMomentCannotMakeACycle() throws Exception {
        try (var pool = Executors.newFixedThreadPool(2)) {
            for (int i = 0; i < 15; i++) {
                UUID x = create(a.cookie(), a.mine(), "X" + i), y = create(a.cookie(), a.mine(), "Y" + i);
                var results = pool.invokeAll(List.<Callable<Integer>>of(
                        () -> depend(a.cookie(), x, y), () -> depend(a.cookie(), y, x)));
                assertThat(List.of(results.get(0).get(), results.get(1).get())).containsExactlyInAnyOrder(204, 409);
            }
        }
    }

    // ---- what if the Java code has a bug?

    @Test
    void databaseRejectsApprovalByAnAdmin() throws Exception {
        UUID d = submitted(a);
        assertThatThrownBy(() -> as(admin(a), () -> jdbc.update(
                "UPDATE clientflow.deliverables SET status = 'APPROVED', version = 3 WHERE id = ?", d)))
                .hasStackTraceContaining("illegal transition");
    }

    @Test
    void databaseRejectsStartingBlockedWork() throws Exception {
        UUID first = create(a.cookie(), a.mine(), "First"), next = create(a.cookie(), a.mine(), "Next");
        depend(a.cookie(), next, first);
        assertThatThrownBy(() -> as(admin(a), () -> jdbc.update(
                "UPDATE clientflow.deliverables SET status = 'IN_PROGRESS', version = 1 WHERE id = ?", next)))
                .hasStackTraceContaining("dependencies are not approved");
    }

    @Test
    void approvedWorkCannotBeReworded() throws Exception {
        UUID d = submitted(a);
        act(a.clientCookie(), d, "APPROVE", 2, null);
        assertThatThrownBy(() -> as(admin(a), () -> jdbc.update(
                "UPDATE clientflow.deliverables SET title = 'Other' WHERE id = ?", d)))
                .hasStackTraceContaining("permission denied");
        assertThatThrownBy(() -> as(admin(a), () -> jdbc.update(
                "UPDATE clientflow.deliverables SET submission = 'Other', version = 4 WHERE id = ?", d)))
                .hasStackTraceContaining("illegal transition");
    }

    @Test
    void clientCannotRewriteWhatItApproves() throws Exception {
        UUID d = submitted(a);
        assertThatThrownBy(() -> as(externalUser(a), () -> jdbc.update(
                "UPDATE clientflow.deliverables SET status = 'APPROVED', submission = 'Other', version = 3 WHERE id = ?", d)))
                .hasStackTraceContaining("illegal transition");
    }

    @Test
    void historyCannotBeForged() throws Exception {
        UUID d = submitted(a);
        assertThatThrownBy(() -> as(admin(a), () -> jdbc.update("""
                INSERT INTO clientflow.deliverable_events (tenant_id, deliverable_id, version, status, actor_id, actor_name)
                VALUES (?, ?, 3, 'APPROVED', ?, 'Client')""", a.tenant(), d, a.clientUser())))
                .hasStackTraceContaining("permission denied");
        assertThatThrownBy(() -> new JdbcTemplate(PG.getPostgresDatabase()).execute("DELETE FROM clientflow.deliverable_events"))
                .hasStackTraceContaining("append-only");
    }

    @Test
    void rawSqlIsStillScoped() throws Exception {
        UUID theirs = submitted(b);
        assertThat(as(admin(a), () -> jdbc.queryForList("SELECT id FROM clientflow.deliverables"))).isEmpty();
        assertThat(as(admin(a), () -> jdbc.queryForList("SELECT id FROM clientflow.deliverable_events"))).isEmpty();
        assertThat(as(externalUser(a), () -> jdbc.update(
                "UPDATE clientflow.deliverables SET status = 'APPROVED', version = 3 WHERE id = ?", theirs))).isZero();
    }
}
