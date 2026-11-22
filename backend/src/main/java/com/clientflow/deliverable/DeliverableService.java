package com.clientflow.deliverable;

import com.clientflow.audit.AuditService;
import com.clientflow.client.ClientRepository;
import com.clientflow.deliverable.DependencyGraph.Edge;
import com.clientflow.team.Role;
import com.clientflow.tenancy.TenantContext;
import com.clientflow.web.ApiException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.*;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class DeliverableService {

    public record View(UUID id, UUID clientId, String title, String description, LocalDate dueDate, Status status,
                       String submission, String feedback, int version, List<UUID> dependsOn, boolean blocked) {}

    public record Event(Status status, String actor, String note, Instant createdAt) {}

    private static final Comparator<Deliverable> SOONEST = Comparator
            .comparing(Deliverable::getDueDate, Comparator.nullsLast(Comparator.<LocalDate>naturalOrder()))
            .thenComparing(Deliverable::getTitle);

    private final DeliverableRepository repo;
    private final ClientRepository clients;
    private final AuditService audit;
    private final JdbcTemplate jdbc;

    DeliverableService(DeliverableRepository repo, ClientRepository clients, AuditService audit, JdbcTemplate jdbc) {
        this.repo = repo;
        this.clients = clients;
        this.audit = audit;
        this.jdbc = jdbc;
    }

    /** In a workable order. Two queries in total, however many rows, so no N+1. */
    @Transactional(readOnly = true)
    public List<View> list() {
        var byId = repo.findAll().stream().collect(Collectors.toMap(Deliverable::getId, Function.identity()));
        var edges = edges();
        var needs = edges.stream().collect(
                Collectors.groupingBy(Edge::task, Collectors.mapping(Edge::needs, Collectors.toList())));
        return DependencyGraph.order(byId, edges, SOONEST).orElseThrow().stream().map(d -> {
            var deps = needs.getOrDefault(d.getId(), List.of()).stream().filter(byId::containsKey).toList();
            boolean blocked = d.getStatus() == Status.DRAFT
                    && deps.stream().anyMatch(x -> byId.get(x).getStatus() != Status.APPROVED);
            return new View(d.getId(), d.getClientId(), d.getTitle(), d.getDescription(), d.getDueDate(),
                    d.getStatus(), d.getSubmission(), d.getFeedback(), d.getVersion(), deps, blocked);
        }).toList();
    }

    @Transactional(readOnly = true)
    public List<Event> history(UUID id) {
        find(id);
        return jdbc.query("""
                        SELECT status, actor_name, note, created_at FROM clientflow.deliverable_events
                        WHERE deliverable_id = ? ORDER BY version""",
                (r, i) -> new Event(Status.valueOf(r.getString(1)), r.getString(2), r.getString(3),
                        r.getTimestamp(4).toInstant()), id);
    }

    @Transactional
    public UUID create(UUID clientId, String title, String description, LocalDate due) {
        if (!clients.existsById(clientId)) throw ApiException.badRequest("Unknown client");
        var d = repo.saveAndFlush(new Deliverable(clientId, title.trim(), description == null ? "" : description.trim(), due));
        audit.record("DELIVERABLE_CREATED", d.getId(), d.getTitle());
        return d.getId();
    }

    /** @param seenVersion the version on the user's screen, so nobody approves text they have not seen */
    @Transactional
    public void act(UUID id, Action action, int seenVersion, String rawNote) {
        if (!action.isAllowedFor(Role.valueOf(TenantContext.current().role()))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Your role cannot do that");
        }
        // Lock before reading, or a dependency could be added between the check and the start.
        if (action == Action.START) lockGraph(clientOf(id));
        var d = find(id);
        if (d.getVersion() != seenVersion) throw ApiException.conflict("This changed since you opened it. Refresh and review it again.");
        if (!action.isValidFrom(d.getStatus())) throw ApiException.conflict("That is not possible from " + d.getStatus());

        String note = rawNote == null || rawNote.isBlank() ? null : rawNote.trim();
        if (action.needsNote() && note == null) throw ApiException.badRequest("Please write a note");
        if (action == Action.START && hasUnapprovedDependency(id)) {
            throw ApiException.conflict("Waiting for its dependencies to be approved");
        }

        d.apply(action, note);
        repo.flush();
        audit.record("DELIVERABLE_" + action.target(), id, d.getTitle() + " (version " + d.getVersion() + ")");
    }

    @Transactional
    public void addDependency(UUID id, UUID needsId) {
        UUID client = clientOf(id);
        // Without this lock, "A needs B" and "B needs A" at the same moment would both pass the cycle check.
        lockGraph(client);
        var task = draft(id);
        var needs = find(needsId);
        if (!needs.getClientId().equals(client)) throw ApiException.badRequest("Both must belong to the same client");

        var edges = new ArrayList<>(edges());
        var edge = new Edge(id, needsId);
        if (edges.contains(edge)) return;
        edges.add(edge);
        var nodes = repo.findAll().stream().collect(Collectors.toMap(Deliverable::getId, Function.identity()));
        if (DependencyGraph.order(nodes, edges, SOONEST).isEmpty()) {
            throw ApiException.conflict("That would create a circular dependency");
        }
        jdbc.update("INSERT INTO clientflow.deliverable_dependencies VALUES (?, ?, ?, ?)",
                TenantContext.current().tenantId(), client, id, needsId);
        audit.record("DEPENDENCY_ADDED", id, task.getTitle() + " needs " + needs.getTitle());
    }

    @Transactional
    public void removeDependency(UUID id, UUID needsId) {
        lockGraph(clientOf(id));
        var task = draft(id);
        if (jdbc.update("DELETE FROM clientflow.deliverable_dependencies WHERE deliverable_id = ? AND depends_on_id = ?",
                id, needsId) == 0) {
            throw ApiException.notFound();
        }
        audit.record("DEPENDENCY_REMOVED", id, task.getTitle());
    }

    private Deliverable find(UUID id) {
        return repo.findById(id).orElseThrow(ApiException::notFound);
    }

    private Deliverable draft(UUID id) {
        var d = find(id);
        if (d.getStatus() != Status.DRAFT) throw ApiException.conflict("Dependencies can only change while it is a draft");
        return d;
    }

    /** Plain SQL on purpose: loading the entity here would cache its state from before the lock. */
    private UUID clientOf(UUID id) {
        return jdbc.queryForList("SELECT client_id FROM clientflow.deliverables WHERE id = ?", UUID.class, id)
                .stream().findFirst().orElseThrow(ApiException::notFound);
    }

    private void lockGraph(UUID clientId) {
        jdbc.query("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))", r -> { }, clientId.toString());
    }

    private boolean hasUnapprovedDependency(UUID id) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM clientflow.deliverable_dependencies d
                               JOIN clientflow.deliverables p ON p.id = d.depends_on_id
                               WHERE d.deliverable_id = ? AND p.status <> 'APPROVED')""", Boolean.class, id));
    }

    private List<Edge> edges() {
        return jdbc.query("SELECT deliverable_id, depends_on_id FROM clientflow.deliverable_dependencies",
                (r, i) -> new Edge(r.getObject(1, UUID.class), r.getObject(2, UUID.class)));
    }
}
