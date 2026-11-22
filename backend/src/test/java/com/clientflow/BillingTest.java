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

import com.clientflow.billing.Gst;
import com.clientflow.billing.MonthlyBillingJob;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.time.LocalDate;

import static org.assertj.core.api.Assertions.*;

/** Invoices, GST, monthly billing and payment. Read this to learn the billing rules. */
class BillingTest extends ApiTestBase {

    @Autowired MonthlyBillingJob job;

    UUID approvedWork(Agency x) throws Exception {
        UUID d = id(call("POST", "/api/deliverables", Map.of("clientId", x.mine(), "title", "Website"), x.cookie()));
        step(x.cookie(), d, "START", 0);
        step(x.cookie(), d, "SUBMIT", 1);
        step(x.clientCookie(), d, "APPROVE", 2);
        return d;
    }

    void step(String cookie, UUID d, String action, int version) throws Exception {
        assertThat(call("POST", "/api/deliverables/" + d + "/actions",
                Map.of("action", action, "version", version, "note", "note"), cookie).status()).isEqualTo(204);
    }

    Res bill(String cookie, UUID work, int rate) throws Exception {
        return call("POST", "/api/invoices", Map.of("deliverableId", work, "amountPaise", 1_000_000, "gstRate", rate), cookie);
    }

    JsonNode list(String cookie) throws Exception {
        return call("GET", "/api/invoices", null, cookie).body();
    }

    int webhook(UUID tenant, UUID invoice, long amount, String secret) throws Exception {
        String body = json.writeValueAsString(Map.of("event", "payment_link.paid", "payload", Map.of(
                "payment_link", Map.of("entity", Map.of("id", "plink_test", "amount_paid", amount,
                        "notes", Map.of("tenant_id", tenant, "invoice_id", invoice))),
                "payment", Map.of("entity", Map.of("id", "pay_test")))));
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(), "HmacSHA256"));
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/webhooks/razorpay"))
                .header("Content-Type", "application/json")
                .header("X-Razorpay-Signature", HexFormat.of().formatHex(mac.doFinal(body.getBytes())))
                .POST(HttpRequest.BodyPublishers.ofString(body)).build();
        return http.send(request, HttpResponse.BodyHandlers.ofString()).statusCode();
    }

    UUID invoiceWithLink() throws Exception {
        UUID invoice = id(bill(a.cookie(), approvedWork(a), 18));
        as(admin(a), () -> jdbc.update("UPDATE clientflow.invoices SET payment_link_id = 'plink_test' WHERE id = ?", invoice));
        return invoice;
    }

    @Test
    void sameStateIsCgstPlusSgst() {
        assertThat(Gst.calculate(1_000_000, 18, "33", "33")).isEqualTo(new Gst(90_000, 90_000, 0));
    }

    @Test
    void otherStateIsIgst() {
        assertThat(Gst.calculate(1_000_000, 18, "33", "29")).isEqualTo(new Gst(0, 0, 180_000));
    }

    @Test
    void halfAPaisaRoundsUp() {
        assertThat(Gst.calculate(1_025, 40, "33", "33").cgst()).isEqualTo(205);
        assertThat(Gst.calculate(150, 5, "33", "29").igst()).isEqualTo(8);
    }

    @Test
    void approvedWorkBecomesAnInvoice() throws Exception {
        id(bill(a.managerCookie(), approvedWork(a), 18));
        var invoice = list(a.clientCookie()).get(0);
        assertThat(invoice.get("number").asString()).isEqualTo("INV-00001");
        assertThat(invoice.get("totalPaise").asLong()).isEqualTo(1_180_000);
    }

    @Test
    void unapprovedWorkCannotBeBilled() throws Exception {
        UUID draft = id(call("POST", "/api/deliverables", Map.of("clientId", a.mine(), "title", "Draft"), a.cookie()));
        assertThat(bill(a.cookie(), draft, 18).status()).isEqualTo(409);
    }

    @Test
    void workIsBilledOnlyOnceAndOnlyAtRealRates() throws Exception {
        UUID work = approvedWork(a);
        assertThat(bill(a.cookie(), work, 17).status()).isEqualTo(400);
        assertThat(bill(a.cookie(), work, 18).status()).isEqualTo(201);
        assertThat(bill(a.cookie(), work, 18).status()).isEqualTo(409);
    }

    @Test
    void clientsCannotCreateInvoicesOrPlans() throws Exception {
        assertThat(bill(a.clientCookie(), approvedWork(a), 18).status()).isEqualTo(403);
        assertThat(call("GET", "/api/plans", null, a.clientCookie()).status()).isEqualTo(403);
    }

    @Test
    void invoicesArePrivate() throws Exception {
        UUID work = approvedWork(b);
        UUID invoice = id(bill(b.cookie(), work, 18));
        assertThat(list(a.cookie()).size()).isZero();
        assertThat(bill(a.cookie(), work, 18).status()).isEqualTo(404);
        assertThat(call("POST", "/api/invoices/" + invoice + "/pay", null, a.clientCookie()).status()).isEqualTo(404);
        String otherClient = join(b.cookie(), b.slug(), "second@example.com", "CLIENT", b.other());
        assertThat(list(otherClient).size()).isZero();
    }

    @Test
    void anInvoiceAmountCanNeverChange() throws Exception {
        id(bill(a.cookie(), approvedWork(a), 18));
        assertThatThrownBy(() -> as(admin(a), () -> jdbc.update("UPDATE clientflow.invoices SET total_paise = 1")))
                .hasStackTraceContaining("permission denied");
    }

    @Test
    void invoicesCreatedTogetherGetDifferentNumbers() throws Exception {
        var work = new ArrayList<UUID>();
        for (int i = 0; i < 8; i++) work.add(approvedWork(a));
        try (var pool = Executors.newFixedThreadPool(8)) {
            var jobs = work.stream().<Callable<Integer>>map(w -> () -> bill(a.cookie(), w, 18).status()).toList();
            for (var f : pool.invokeAll(jobs)) assertThat(f.get()).isEqualTo(201);
        }
        var numbers = new HashSet<String>();
        for (JsonNode i : list(a.cookie())) numbers.add(i.get("number").asString());
        assertThat(numbers).hasSize(8);
    }

    @Test
    void monthlyJobNeverBillsTwice() throws Exception {
        LocalDate first = LocalDate.now().plusYears(2).withDayOfMonth(1);
        id(call("POST", "/api/plans", Map.of("clientId", a.mine(), "description", "Retainer", "amountPaise", 500_000,
                "gstRate", 18, "firstDate", first.toString()), a.managerCookie()));
        try (var pool = Executors.newFixedThreadPool(5)) {
            var runs = Collections.<Callable<Void>>nCopies(5, () -> {
                job.runDue(first);
                return null;
            });
            for (var f : pool.invokeAll(runs)) f.get();
        }
        assertThat(list(a.cookie()).size()).isEqualTo(1);
        job.runDue(first.plusMonths(1));
        assertThat(list(a.cookie()).size()).isEqualTo(2);
    }

    @Test
    void stoppedPlanAndOtherAgencysPlan() throws Exception {
        LocalDate first = LocalDate.now().plusYears(3).withDayOfMonth(1);
        UUID plan = id(call("POST", "/api/plans", Map.of("clientId", a.mine(), "description", "Support", "amountPaise", 1_000,
                "gstRate", 5, "firstDate", first.toString()), a.cookie()));
        assertThat(call("GET", "/api/plans", null, b.cookie()).body().size()).isZero();
        assertThat(call("DELETE", "/api/plans/" + plan, null, b.cookie()).status()).isEqualTo(404);
        assertThat(call("DELETE", "/api/plans/" + plan, null, a.cookie()).status()).isEqualTo(204);
        job.runDue(first);
        assertThat(list(a.cookie()).size()).isZero();
    }

    @Test
    void onlyTheClientPays() throws Exception {
        UUID invoice = id(bill(a.cookie(), approvedWork(a), 18));
        String path = "/api/invoices/" + invoice + "/pay";
        assertThat(call("POST", path, null, a.cookie()).status()).isEqualTo(403);
        assertThat(call("POST", path, null, a.clientCookie()).status()).isEqualTo(200);
        assertThat(list(a.cookie()).get(0).get("status").asString()).isEqualTo("PAID");
        assertThat(call("POST", path, null, a.clientCookie()).status()).isEqualTo(409);
    }

    @Test
    void genuineWebhookMarksPaidAndRepeatsAreHarmless() throws Exception {
        UUID invoice = invoiceWithLink();
        for (int i = 0; i < 5; i++) assertThat(webhook(a.tenant(), invoice, 1_180_000, "webhook-test-secret")).isEqualTo(200);
        var saved = list(a.cookie()).get(0);
        assertThat(saved.get("status").asString()).isEqualTo("PAID");
        assertThat(saved.get("paymentId").asString()).isEqualTo("pay_test");
    }

    @Test
    void fakeWebhookIsRejected() throws Exception {
        UUID invoice = invoiceWithLink();
        assertThat(webhook(a.tenant(), invoice, 1_180_000, "wrong-secret")).isEqualTo(401);
        assertThat(list(a.cookie()).get(0).get("status").asString()).isEqualTo("UNPAID");
    }

    @Test
    void wrongAmountOrAgencyDoesNotPay() throws Exception {
        UUID invoice = invoiceWithLink();
        webhook(a.tenant(), invoice, 100, "webhook-test-secret");
        webhook(b.tenant(), invoice, 1_180_000, "webhook-test-secret");
        assertThat(list(a.cookie()).get(0).get("status").asString()).isEqualTo("UNPAID");
    }
}
