package com.clientflow.client;

import com.clientflow.audit.AuditService;
import com.clientflow.team.*;
import com.clientflow.web.ApiException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/clients")
class ClientController {
    record Input(@NotBlank @Size(max = 120) String name,
                 @NotNull @Pattern(regexp = "0[1-9]|[12][0-9]|3[0-8]|97", message = "must be a GST state code") String stateCode,
                 UUID managerId) {}

    record View(UUID id, String name, String stateCode, UUID managerId) {
        static View of(Client c) {
            return new View(c.getId(), c.getName(), c.getStateCode(), c.getManagerId());
        }
    }

    private final ClientRepository clients;
    private final UserRepository users;
    private final AuditService audit;

    ClientController(ClientRepository clients, UserRepository users, AuditService audit) {
        this.clients = clients;
        this.users = users;
        this.audit = audit;
    }

    // No role "if"s: RLS gives an admin all clients, a manager theirs, a client only itself.
    @GetMapping
    @Transactional(readOnly = true)
    public List<View> list() {
        return clients.findAll(Sort.by("name")).stream().map(View::of).toList();
    }

    @GetMapping("/{id}")
    @Transactional(readOnly = true)
    public View get(@PathVariable UUID id) {
        return View.of(find(id));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasRole('ADMIN')")
    @Transactional
    public View create(@Valid @RequestBody Input in) {
        checkManager(in.managerId());
        var c = clients.saveAndFlush(new Client(in.name().trim(), in.stateCode(), in.managerId()));
        audit.record("CLIENT_CREATED", c.getId(), c.getName());
        return View.of(c);
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    @Transactional
    public View update(@PathVariable UUID id, @Valid @RequestBody Input in) {
        var c = find(id);
        checkManager(in.managerId());
        String before = describe(c);
        c.edit(in.name().trim(), in.stateCode(), in.managerId());
        clients.flush();
        audit.record("CLIENT_UPDATED", id, before + " -> " + describe(c));
        return View.of(c);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasRole('ADMIN')")
    @Transactional
    public void delete(@PathVariable UUID id) {
        var c = find(id);
        clients.delete(c);
        clients.flush();
        audit.record("CLIENT_DELETED", id, c.getName());
    }

    private Client find(UUID id) {
        return clients.findById(id).orElseThrow(ApiException::notFound);
    }

    private void checkManager(UUID id) {
        if (id != null && users.findById(id).filter(u -> u.isActive() && u.getRole() == Role.MANAGER).isEmpty()) {
            throw ApiException.badRequest("Choose an active account manager");
        }
    }

    private static String describe(Client c) {
        return c.getName() + " [state=" + c.getStateCode() + ", manager=" + c.getManagerId() + "]";
    }
}
