package com.clientflow.deliverable;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.*;

@RestController
@RequestMapping("/api/deliverables")
class DeliverableController {
    record Create(@NotNull UUID clientId, @NotBlank @Size(max = 160) String title,
                  @Size(max = 2000) String description, LocalDate dueDate) {}

    record Act(@NotNull Action action, @NotNull Integer version, @Size(max = 2000) String note) {}

    private final DeliverableService service;

    DeliverableController(DeliverableService service) {
        this.service = service;
    }

    @GetMapping
    public List<DeliverableService.View> list() {
        return service.list();
    }

    @GetMapping("/{id}/history")
    public List<DeliverableService.Event> history(@PathVariable UUID id) {
        return service.history(id);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAnyRole('ADMIN', 'MANAGER')")
    public Map<String, UUID> create(@Valid @RequestBody Create in) {
        return Map.of("id", service.create(in.clientId(), in.title(), in.description(), in.dueDate()));
    }

    @PostMapping("/{id}/actions")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void act(@PathVariable UUID id, @Valid @RequestBody Act in) {
        service.act(id, in.action(), in.version(), in.note());
    }

    @PutMapping("/{id}/dependencies/{needs}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasAnyRole('ADMIN', 'MANAGER')")
    public void addDependency(@PathVariable UUID id, @PathVariable UUID needs) {
        service.addDependency(id, needs);
    }

    @DeleteMapping("/{id}/dependencies/{needs}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasAnyRole('ADMIN', 'MANAGER')")
    public void removeDependency(@PathVariable UUID id, @PathVariable UUID needs) {
        service.removeDependency(id, needs);
    }
}
