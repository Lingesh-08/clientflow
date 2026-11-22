package com.clientflow.payment;

import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.util.*;

/** The only class that talks to Razorpay. One call: "make a payment link". */
@Component
class RazorpayClient {
    record Link(String id, String url) {}

    private final RestClient http;
    private final String appUrl;
    private final ObjectMapper json = new ObjectMapper();

    RazorpayClient(PaymentProperties props) {
        this.appUrl = props.appUrl();
        var timeouts = new SimpleClientHttpRequestFactory();
        timeouts.setConnectTimeout(Duration.ofSeconds(5));
        timeouts.setReadTimeout(Duration.ofSeconds(15));
        this.http = RestClient.builder().baseUrl(props.baseUrl()).requestFactory(timeouts)
                .defaultHeaders(h -> h.setBasicAuth(props.keyId(), props.keySecret())).build();
    }

    Link createLink(UUID tenantId, UUID invoiceId, long totalPaise, String number) {
        var request = new HashMap<String, Object>(Map.of(
                "amount", totalPaise,
                "currency", "INR",
                "reference_id", invoiceId.toString(),
                "description", "Payment for " + number,
                // Razorpay sends these notes back in the webhook.
                "notes", Map.of("tenant_id", tenantId.toString(), "invoice_id", invoiceId.toString())));
        if (!appUrl.isBlank()) { // after paying, bring the client back to their invoices
            request.put("callback_url", appUrl + "/portal/invoices");
            request.put("callback_method", "get");
        }
        String body = json.writeValueAsString(request);
        String reply = http.post().uri("/v1/payment_links")
                .header("Content-Type", "application/json").body(body)
                .retrieve().body(String.class);
        JsonNode link = json.readTree(reply);
        return new Link(link.path("id").asString(), link.path("short_url").asString());
    }
}
