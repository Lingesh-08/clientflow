package com.clientflow.billing;

import com.clientflow.audit.AuditService;
import com.clientflow.tenancy.TenantContext;
import com.clientflow.web.ApiException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.*;
import java.util.*;

/**
 * Plain SQL, so you can read exactly what runs.
 * There is no "WHERE tenant_id" because Row-Level Security adds that rule.
 */
@Service
public class InvoiceService {

    static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");

    public record Invoice(UUID id, String number, UUID clientId, UUID deliverableId, String description,
                          LocalDate invoiceDate, long amountPaise, int gstRate, long cgstPaise, long sgstPaise,
                          long igstPaise, long totalPaise, String status, String paymentUrl, String paymentId) {}

    private static final RowMapper<Invoice> ROW = (r, i) -> new Invoice(
            r.getObject("id", UUID.class), "INV-%05d".formatted(r.getInt("number")),
            r.getObject("client_id", UUID.class), r.getObject("deliverable_id", UUID.class),
            r.getString("description"), r.getObject("invoice_date", LocalDate.class),
            r.getLong("amount_paise"), r.getInt("gst_rate"),
            r.getLong("cgst_paise"), r.getLong("sgst_paise"), r.getLong("igst_paise"), r.getLong("total_paise"),
            r.getString("status"), r.getString("payment_url"), r.getString("payment_id"));

    private final JdbcTemplate jdbc;
    private final AuditService audit;

    InvoiceService(JdbcTemplate jdbc, AuditService audit) {
        this.jdbc = jdbc;
        this.audit = audit;
    }

    @Transactional(readOnly = true)
    public List<Invoice> list() {
        return jdbc.query("SELECT * FROM clientflow.invoices ORDER BY number DESC", ROW);
    }

    @Transactional(readOnly = true)
    public Invoice get(UUID id) {
        return jdbc.query("SELECT * FROM clientflow.invoices WHERE id = ?", ROW, id)
                .stream().findFirst().orElseThrow(ApiException::notFound);
    }

    @Transactional
    public UUID createForDeliverable(UUID deliverableId, long amountPaise, int gstRate) {
        var work = jdbc.queryForList("SELECT client_id, title, status FROM clientflow.deliverables WHERE id = ?", deliverableId)
                .stream().findFirst().orElseThrow(ApiException::notFound);
        if (!"APPROVED".equals(work.get("status"))) throw ApiException.conflict("Only approved work can be invoiced");

        String title = (String) work.get("title");
        UUID id = insert((UUID) work.get("client_id"), title, amountPaise, gstRate, LocalDate.now(INDIA), deliverableId, null);
        audit.record("INVOICE_CREATED", id, title);
        return id;
    }

    /** Used for both deliverables and monthly plans. The caller owns the transaction. */
    UUID insert(UUID clientId, String description, long amountPaise, int gstRate, LocalDate date,
                UUID deliverableId, UUID planId) {
        UUID tenant = TenantContext.current().tenantId();

        // 1. tax
        String agencyState = jdbc.queryForObject("SELECT state_code FROM clientflow.tenants WHERE id = ?", String.class, tenant);
        String clientState = jdbc.queryForObject("SELECT state_code FROM clientflow.clients WHERE id = ?", String.class, clientId);
        Gst gst = Gst.calculate(amountPaise, gstRate, agencyState, clientState);

        // 2. the agency's next invoice number, in one statement so two people can't get the same one
        Integer number = jdbc.queryForObject("""
                INSERT INTO clientflow.invoice_counters VALUES (?, 1)
                ON CONFLICT (tenant_id) DO UPDATE SET last_number = invoice_counters.last_number + 1
                RETURNING last_number""", Integer.class, tenant);

        // 3. save the numbers, so a later change of state or rate never changes an old invoice
        UUID id = UUID.randomUUID();
        jdbc.update("""
                        INSERT INTO clientflow.invoices (id, tenant_id, client_id, number, description, invoice_date,
                            amount_paise, gst_rate, cgst_paise, sgst_paise, igst_paise, total_paise, deliverable_id, plan_id)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""",
                id, tenant, clientId, number, description, date, amountPaise, gstRate,
                gst.cgst(), gst.sgst(), gst.igst(), amountPaise + gst.total(), deliverableId, planId);
        return id;
    }
}
