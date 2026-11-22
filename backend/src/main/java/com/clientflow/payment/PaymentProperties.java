package com.clientflow.payment;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("payments")
public record PaymentProperties(String keyId, String keySecret, String webhookSecret, String baseUrl, String appUrl,
                                boolean demo) {

    boolean hasRazorpay() {
        return !keyId.isBlank() && !keySecret.isBlank();
    }

    /** Fake "paid" button for local demos. Never active once real keys are set. */
    boolean demoMode() {
        return demo && !hasRazorpay();
    }

    @Override
    public String toString() {
        return "PaymentProperties[secrets hidden]";
    }
}
