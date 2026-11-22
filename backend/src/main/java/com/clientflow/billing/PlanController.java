package com.clientflow.billing;

import com.clientflow.audit.AuditService;
import com.clientflow.client.ClientRepository;
import com.clientflow.tenancy.TenantContext;
import com.clientflow.web.ApiException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.*;

/** "Bill this client this much, every month." */
@RestController
@RequestMapping("/api/plans")
@PreAuthorize("hasAnyRole('ADMIN', 'MANAGER')")
class PlanController {
    record Create(@NotNull UUID clientId, @NotBlank @Size(max = 160) String description,
                  @NotNull @Min(100) @Max(1_000_000_000) Long amountPaise, @NotNull Integer gstRate,
                  @NotNull LocalDate firstDate) {}

    record Plan(UUID id, UUID clientId, String description, long amountPaise, LocalDate nextDate) {}

    private final JdbcTemplate jdbc;
    private final ClientRepository clients;
    private final AuditService audit;

    PlanController(JdbcTemplate jdbc, ClientRepository clients, AuditService audit) {
        this.jdbc = jdbc;
        this.clients = clients;
        this.audit = audit;
    }

    @GetMapping
    @Transactional(readOnly = true)
    public List<Plan> list() {
        return jdbc.query("""
                        SELECT id, client_id, description, amount_paise, next_date
                        FROM clientflow.recurring_plans WHERE active ORDER BY next_date""",
                (r, i) -> new Plan(r.getObject(1, UUID.class), r.getObject(2, UUID.class), r.getString(3),
                        r.getLong(4), r.getObject(5, LocalDate.class)));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    public Map<String, UUID> create(@Valid @RequestBody Create in) {
        Gst.checkRate(in.gstRate());
        if (in.firstDate().isBefore(LocalDate.now(InvoiceService.INDIA))) throw ApiException.badRequest("The first date cannot be in the past");
        if (in.firstDate().getDayOfMonth() > 28) throw ApiException.badRequest("Choose day 1 to 28, so every month has that day");
        if (!clients.existsById(in.clientId())) throw ApiException.badRequest("Unknown client");

        UUID id = UUID.randomUUID();
        jdbc.update("""
                        INSERT INTO clientflow.recurring_plans (id, tenant_id, client_id, description, amount_paise, gst_rate, next_date)
                        VALUES (?, ?, ?, ?, ?, ?, ?)""",
                id, TenantContext.current().tenantId(), in.clientId(), in.description().trim(),
                in.amountPaise(), in.gstRate(), in.firstDate());
        audit.record("PLAN_CREATED", id, in.description().trim());
        return Map.of("id", id);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional
    public void stop(@PathVariable UUID id) {
        if (jdbc.update("UPDATE clientflow.recurring_plans SET active = false WHERE id = ? AND active", id) == 0) {
            throw ApiException.notFound();
        }
        audit.record("PLAN_STOPPED", id, "Monthly billing stopped");
    }
}
