package com.clientflow.payment;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/** A fake Razorpay server: checks what we send and how we read the reply. */
class RazorpayClientTest {

    @Test
    void createsAPaymentLink() throws Exception {
        var sent = new AtomicReference<String>();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/payment_links", request -> {
            sent.set(request.getRequestHeaders().getFirst("Authorization")
                    + new String(request.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] reply = "{\"id\":\"plink_1\",\"short_url\":\"https://rzp.io/i/test\"}".getBytes();
            request.sendResponseHeaders(200, reply.length);
            request.getResponseBody().write(reply);
            request.close();
        });
        server.start();
        try {
            var props = new PaymentProperties("id", "secret", "", "http://127.0.0.1:" + server.getAddress().getPort(), "", true);
            var link = new RazorpayClient(props).createLink(UUID.randomUUID(), UUID.randomUUID(), 1_180_000, "INV-00001");
            assertThat(link).isEqualTo(new RazorpayClient.Link("plink_1", "https://rzp.io/i/test"));
            assertThat(sent.get()).startsWith("Basic ").contains("1180000", "tenant_id", "invoice_id");
            assertThat(props.demoMode()).as("demo is off when keys exist").isFalse();
        } finally {
            server.stop(0);
        }
    }

    @Test
    void demoIsOffUnlessSwitchedOn() {
        assertThat(new PaymentProperties("", "", "", "http://unused", "", false).demoMode()).isFalse();
    }
}
