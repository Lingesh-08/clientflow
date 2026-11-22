package com.clientflow.payment;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;

/**
 * Razorpay calls this after a payment. There is no login, so the signature is the proof:
 * HMAC-SHA256(body, secret known only to Razorpay and us).
 */
@RestController
class WebhookController {
    private final PaymentProperties props;
    private final PaymentService payments;
    private final ObjectMapper json = new ObjectMapper();

    WebhookController(PaymentProperties props, PaymentService payments) {
        this.props = props;
        this.payments = payments;
    }

    @PostMapping("/api/webhooks/razorpay")
    public ResponseEntity<Void> receive(@RequestBody byte[] body,
                                        @RequestHeader(value = "X-Razorpay-Signature", defaultValue = "") String signature)
            throws GeneralSecurityException {
        // 1. Is it really from Razorpay?
        if (!isGenuine(body, signature)) return ResponseEntity.status(401).build();

        // 2. Is it the event we care about?
        JsonNode event = json.readTree(body);
        if (!"payment_link.paid".equals(event.path("event").asString(""))) return ResponseEntity.ok().build();

        // 3. Which invoice? We put these notes there when we created the link.
        JsonNode link = event.path("payload").path("payment_link").path("entity");
        String tenant = link.path("notes").path("tenant_id").asString("");
        String invoice = link.path("notes").path("invoice_id").asString("");
        if (tenant.isEmpty() || invoice.isEmpty()) return ResponseEntity.ok().build(); // a link we did not make

        // 4. Mark it paid.
        payments.markPaid(UUID.fromString(tenant), UUID.fromString(invoice), link.path("id").asString(""),
                event.path("payload").path("payment").path("entity").path("id").asString(""),
                link.path("amount_paid").asLong(0));
        return ResponseEntity.ok().build();
    }

    private boolean isGenuine(byte[] body, String signature) throws GeneralSecurityException {
        if (props.webhookSecret().isBlank()) return false;
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(props.webhookSecret().getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        String expected = HexFormat.of().formatHex(mac.doFinal(body));
        return MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8), signature.getBytes(StandardCharsets.UTF_8));
    }
}
