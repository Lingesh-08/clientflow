package com.clientflow;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.*;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/** The whole payment path, with keys set: Pay -> link -> webhook -> PAID. Razorpay is a fake server here. */
class RazorpayFlowTest extends ApiTestBase {

    static final AtomicReference<String> SENT = new AtomicReference<>();
    static final HttpServer RAZORPAY = fakeRazorpay();

    static HttpServer fakeRazorpay() {
        try {
            var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/v1/payment_links", request -> {
                SENT.set(new String(request.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                byte[] reply = "{\"id\":\"plink_flow\",\"short_url\":\"https://rzp.io/i/flow\",\"status\":\"created\"}".getBytes();
                request.sendResponseHeaders(200, reply.length);
                request.getResponseBody().write(reply);
                request.close();
            });
            server.start();
            return server;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @DynamicPropertySource
    static void razorpayKeys(DynamicPropertyRegistry p) {
        p.add("RAZORPAY_KEY_ID", () -> "test-id");
        p.add("RAZORPAY_KEY_SECRET", () -> "test-key");
        p.add("RAZORPAY_BASE_URL", () -> "http://127.0.0.1:" + RAZORPAY.getAddress().getPort());
        p.add("APP_URL", () -> "https://clientflow.example.com");
    }

    @AfterAll
    static void stopFake() {
        RAZORPAY.stop(0);
    }

    @Test
    void payCreatesALinkAndTheWebhookMarksItPaid() throws Exception {
        UUID work = id(call("POST", "/api/deliverables", Map.of("clientId", a.mine(), "title", "Logo"), a.cookie()));
        String[] steps = {"START", "SUBMIT", "APPROVE"};
        for (int version = 0; version < steps.length; version++) {
            String who = version == 2 ? a.clientCookie() : a.cookie();
            assertThat(call("POST", "/api/deliverables/" + work + "/actions",
                    Map.of("action", steps[version], "version", version, "note", "n"), who).status()).isEqualTo(204);
        }
        UUID invoice = id(call("POST", "/api/invoices",
                Map.of("deliverableId", work, "amountPaise", 1_000_000, "gstRate", 18), a.cookie()));

        // 1. Pay gives a Razorpay link and does not mark anything paid
        var pay = call("POST", "/api/invoices/" + invoice + "/pay", null, a.clientCookie());
        assertThat(pay.body().get("url").asString()).isEqualTo("https://rzp.io/i/flow");
        var sent = json.readTree(SENT.get());
        assertThat(sent.get("amount").asLong()).isEqualTo(1_180_000);
        assertThat(sent.get("callback_url").asString()).isEqualTo("https://clientflow.example.com/portal/invoices");
        assertThat(sent.get("callback_method").asString()).isEqualTo("get");
        assertThat(call("GET", "/api/invoices", null, a.cookie()).body().get(0).get("status").asString()).isEqualTo("UNPAID");

        // 2. The webhook, shaped like the one in Razorpay's documentation
        String body = json.writeValueAsString(Map.of(
                "entity", "event", "event", "payment_link.paid", "contains", List.of("payment_link", "order", "payment"),
                "payload", Map.of(
                        "payment_link", Map.of("entity", Map.of("id", "plink_flow", "amount_paid", 1_180_000,
                                "status", "paid", "notes", sent.get("notes"))),
                        "order", Map.of("entity", Map.of("id", "order_flow", "notes", List.of())),
                        "payment", Map.of("entity", Map.of("id", "pay_flow", "status", "captured")))));
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec("webhook-test-secret".getBytes(), "HmacSHA256"));
        var webhook = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/webhooks/razorpay"))
                .header("Content-Type", "application/json")
                .header("X-Razorpay-Signature", HexFormat.of().formatHex(mac.doFinal(body.getBytes())))
                .POST(HttpRequest.BodyPublishers.ofString(body)).build();
        assertThat(http.send(webhook, HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(200);

        var saved = call("GET", "/api/invoices", null, a.clientCookie()).body().get(0);
        assertThat(saved.get("status").asString()).isEqualTo("PAID");
        assertThat(saved.get("paymentId").asString()).isEqualTo("pay_flow");
    }
}
