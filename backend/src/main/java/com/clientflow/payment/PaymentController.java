package com.clientflow.payment;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
class PaymentController {
    private final PaymentService payments;

    PaymentController(PaymentService payments) {
        this.payments = payments;
    }

    @PostMapping("/api/invoices/{id}/pay")
    @PreAuthorize("hasRole('CLIENT')")
    public PaymentService.PayResult pay(@PathVariable UUID id) {
        return payments.pay(id);
    }
}
