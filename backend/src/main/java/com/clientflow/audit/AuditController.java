package com.clientflow.audit;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.util.List;

@RestController
@RequestMapping("/api/audit")
class AuditController {
    record Entry(long id, String actor, String action, String detail, Instant createdAt) {}

    private final JdbcTemplate jdbc;

    AuditController(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @GetMapping
    @PreAuthorize("hasRole('ADMIN')")
    @Transactional(readOnly = true)
    public List<Entry> latest() {
        // Native SQL, so @TenantId does not apply. RLS alone scopes this query.
        return jdbc.query("""
                        SELECT a.id, u.name, a.action, a.detail, a.created_at
                        FROM clientflow.audit_logs a JOIN clientflow.users u ON u.id = a.actor_id
                        ORDER BY a.id DESC LIMIT 100""",
                (r, i) -> new Entry(r.getLong(1), r.getString(2), r.getString(3), r.getString(4), r.getTimestamp(5).toInstant()));
    }
}
