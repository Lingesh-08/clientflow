package com.clientflow.payment;

import com.clientflow.audit.AuditService;
import com.clientflow.billing.InvoiceService;
import com.clientflow.tenancy.TenantContext;
import com.clientflow.tenancy.TenantContext.Scope;
import com.clientflow.web.ApiException;
import org.slf4j.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.RestClientException;
import org.springframework.web.server.ResponseStatusException;

import java.util.UUID;

@Service
class PaymentService {
    private static final Logger log = LoggerFactory.getLogger(PaymentService.class);

    /** url = where to pay. null = demo mode, already marked paid. */
    record PayResult(String url) {}

    private final InvoiceService invoices;
    private final RazorpayClient razorpay;
    private final PaymentProperties props;
    private final AuditService audit;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;

    PaymentService(InvoiceService invoices, RazorpayClient razorpay, PaymentProperties props,
                   AuditService audit, JdbcTemplate jdbc, TransactionTemplate tx) {
        this.invoices = invoices;
        this.razorpay = razorpay;
        this.props = props;
        this.audit = audit;
        this.jdbc = jdbc;
        this.tx = tx;
    }

    PayResult pay(UUID id) {
        var invoice = invoices.get(id); // 404 if it is not yours
        if ("PAID".equals(invoice.status())) throw ApiException.conflict("This invoice is already paid");

        if (props.demoMode()) {
            tx.executeWithoutResult(s -> {
                int changed = jdbc.update("""
                        UPDATE clientflow.invoices SET status = 'PAID', payment_id = 'DEMO', paid_at = now()
                        WHERE id = ? AND status = 'UNPAID'""", id);
                if (changed == 1) audit.record("DEMO_PAYMENT", id, invoice.number());
            });
            return new PayResult(null);
        }
        if (!props.hasRazorpay()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Online payment is not set up yet");
        }
        if (invoice.paymentUrl() != null) return new PayResult(invoice.paymentUrl());

        try {
            // Not inside a transaction: never hold a database connection while waiting for another company.
            var link = razorpay.createLink(TenantContext.current().tenantId(), id, invoice.totalPaise(), invoice.number());
            tx.executeWithoutResult(s -> jdbc.update(
                    "UPDATE clientflow.invoices SET payment_link_id = ?, payment_url = ? WHERE id = ?",
                    link.id(), link.url(), id));
            return new PayResult(link.url());
        } catch (RestClientException e) {
            log.warn("Razorpay call failed", e);
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Razorpay did not accept the request. Try again.");
        }
    }

    /**
     * Called only after the webhook signature is verified.
     * Razorpay may send the same event many times. "status = UNPAID" makes the repeats harmless.
     */
    void markPaid(UUID tenant, UUID invoice, String linkId, String paymentId, long paidPaise) {
        TenantContext.callAs(new Scope(tenant, null, "SYSTEM", null), () -> tx.execute(s -> jdbc.update("""
                        UPDATE clientflow.invoices SET status = 'PAID', payment_id = ?, paid_at = now()
                        WHERE id = ? AND payment_link_id = ? AND total_paise = ? AND status = 'UNPAID'""",
                paymentId, invoice, linkId, paidPaise)));
    }
}
