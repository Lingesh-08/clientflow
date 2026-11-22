package com.clientflow.team;

import com.clientflow.audit.AuditService;
import com.clientflow.auth.Passwords;
import com.clientflow.client.ClientRepository;
import com.clientflow.tenancy.TenantContext;
import com.clientflow.web.ApiException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Locale;
import java.util.UUID;

@RestController
@RequestMapping("/api/users")
@PreAuthorize("hasRole('ADMIN')")
class TeamController {
    record Input(@NotBlank @Size(max = 120) String name,
                 @NotBlank @Email @Size(max = 254) String email,
                 @NotBlank @Size(min = 10, max = 72) String password,
                 @NotNull Role role,
                 UUID clientId) {}

    record View(UUID id, String name, String email, Role role, UUID clientId, boolean active) {
        static View of(AppUser u) {
            return new View(u.getId(), u.getName(), u.getEmail(), u.getRole(), u.getClientId(), u.isActive());
        }
    }

    private final UserRepository users;
    private final ClientRepository clients;
    private final Passwords passwords;
    private final AuditService audit;

    TeamController(UserRepository users, ClientRepository clients, Passwords passwords, AuditService audit) {
        this.users = users;
        this.clients = clients;
        this.passwords = passwords;
        this.audit = audit;
    }

    @GetMapping
    @Transactional(readOnly = true)
    public List<View> list() {
        return users.findAll(Sort.by("name")).stream().map(View::of).toList();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    public View create(@Valid @RequestBody Input in) {
        if ((in.role() == Role.CLIENT) != (in.clientId() != null)) {
            throw ApiException.badRequest("Only client users belong to a client, and they must have one");
        }
        if (in.clientId() != null && !clients.existsById(in.clientId())) {
            throw ApiException.badRequest("Unknown client");
        }
        var u = users.saveAndFlush(new AppUser(in.email().toLowerCase(Locale.ROOT), passwords.hash(in.password()),
                in.name().trim(), in.role(), in.clientId()));
        audit.record("USER_CREATED", u.getId(), u.getName() + " as " + u.getRole());
        return View.of(u);
    }

    @PostMapping("/{id}/deactivate")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional
    public void deactivate(@PathVariable UUID id) {
        if (id.equals(TenantContext.current().userId())) throw ApiException.badRequest("You cannot deactivate yourself");
        var u = users.findById(id).orElseThrow(ApiException::notFound);
        u.deactivate();
        users.flush();
        audit.record("USER_DEACTIVATED", id, u.getName());
    }
}
