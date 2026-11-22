package com.clientflow.billing;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.*;

@RestController
@RequestMapping("/api/invoices")
class InvoiceController {
    record Create(@NotNull UUID deliverableId, @NotNull @Min(100) @Max(1_000_000_000) Long amountPaise,
                  @NotNull Integer gstRate) {}

    private final InvoiceService invoices;

    InvoiceController(InvoiceService invoices) {
        this.invoices = invoices;
    }

    @GetMapping
    public List<InvoiceService.Invoice> list() {
        return invoices.list();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAnyRole('ADMIN', 'MANAGER')")
    public Map<String, UUID> create(@Valid @RequestBody Create in) {
        return Map.of("id", invoices.createForDeliverable(in.deliverableId(), in.amountPaise(), in.gstRate()));
    }
}
