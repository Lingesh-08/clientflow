package com.clientflow.billing;

import com.clientflow.tenancy.TenantContext;
import com.clientflow.tenancy.TenantContext.Scope;
import org.slf4j.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDate;
import java.util.*;

/**
 * Every minute: find plans whose date has come, create the invoice, move the date one month ahead.
 * Running it twice is safe, because the date can only be moved once.
 */
@Component
public class MonthlyBillingJob {
    private static final Logger log = LoggerFactory.getLogger(MonthlyBillingJob.class);
    private static final UUID NO_TENANT = new UUID(0, 0);

    private record Due(UUID id, UUID tenant, UUID client, String description, long amount, int rate, LocalDate date) {}

    private final JdbcTemplate jdbc;
    private final InvoiceService invoices;
    private final TransactionTemplate tx;

    MonthlyBillingJob(JdbcTemplate jdbc, InvoiceService invoices, TransactionTemplate tx) {
        this.jdbc = jdbc;
        this.invoices = invoices;
        this.tx = tx;
    }

    @Scheduled(initialDelay = 5_000, fixedDelay = 60_000)
    void everyMinute() {
        runDue(LocalDate.now(InvoiceService.INDIA));
    }

    public void runDue(LocalDate today) {
        List<Due> due = TenantContext.callAs(new Scope(NO_TENANT, null, "SCHEDULER", null), () -> tx.execute(s -> jdbc.query("""
                        SELECT id, tenant_id, client_id, description, amount_paise, gst_rate, next_date
                        FROM clientflow.recurring_plans WHERE active AND next_date <= ?""",
                (r, i) -> new Due(r.getObject(1, UUID.class), r.getObject(2, UUID.class), r.getObject(3, UUID.class),
                        r.getString(4), r.getLong(5), r.getInt(6), r.getObject(7, LocalDate.class)), today)));

        for (Due plan : due) {
            try {
                // From here on we act for that one agency only.
                TenantContext.callAs(new Scope(plan.tenant(), null, "SYSTEM", null), () -> tx.execute(s -> bill(plan)));
            } catch (RuntimeException e) {
                log.error("Billing failed for plan {}", plan.id(), e); // the next plan still runs
            }
        }
    }

    private boolean bill(Due p) {
        int moved = jdbc.update("""
                        UPDATE clientflow.recurring_plans SET next_date = ?
                        WHERE id = ? AND next_date = ? AND active""",
                p.date().plusMonths(1), p.id(), p.date());
        if (moved == 0) return false; // already billed by another run
        invoices.insert(p.client(), p.description(), p.amount(), p.rate(), p.date(), null, p.id());
        return true;
    }
}
