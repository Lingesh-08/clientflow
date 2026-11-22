package com.clientflow.invite;

import com.clientflow.audit.AuditService;
import com.clientflow.client.ClientRepository;
import com.clientflow.team.*;
import com.clientflow.tenancy.TenantContext;
import com.clientflow.web.ApiException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.sql.Timestamp;
import java.time.*;
import java.util.*;

@RestController
@RequestMapping("/api/invites")
@PreAuthorize("hasRole('ADMIN')")
class InviteController {
    private static final Duration VALID_FOR = Duration.ofDays(7);

    record Input(@NotBlank @Size(max = 120) String name, @NotBlank @Email @Size(max = 254) String email,
                 @NotNull Role role, UUID clientId) {}

    record Created(UUID id, String token, Instant expiresAt) {}

    record Pending(UUID id, String name, String email, Role role, Instant expiresAt) {}

    private final JdbcTemplate jdbc;
    private final UserRepository users;
    private final ClientRepository clients;
    private final AuditService audit;

    InviteController(JdbcTemplate jdbc, UserRepository users, ClientRepository clients, AuditService audit) {
        this.jdbc = jdbc;
        this.users = users;
        this.clients = clients;
        this.audit = audit;
    }

    @GetMapping
    @Transactional(readOnly = true)
    public List<Pending> pending() {
        return jdbc.query("""
                        SELECT id, name, email, role, expires_at FROM clientflow.invites
                        WHERE accepted_at IS NULL AND revoked_at IS NULL AND expires_at > now() ORDER BY expires_at DESC""",
                (r, i) -> new Pending(r.getObject(1, UUID.class), r.getString(2), r.getString(3),
                        Role.valueOf(r.getString(4)), r.getTimestamp(5).toInstant()));
    }

    /** The token is returned once and cannot be read again. Inviting the same email replaces the old link. */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    public Created create(@Valid @RequestBody Input in) {
        if ((in.role() == Role.CLIENT) != (in.clientId() != null)) {
            throw ApiException.badRequest("Only client users belong to a client, and they must have one");
        }
        if (in.clientId() != null && !clients.existsById(in.clientId())) throw ApiException.badRequest("Unknown client");
        String email = in.email().toLowerCase(Locale.ROOT);
        if (users.findByEmail(email).isPresent()) throw ApiException.conflict("That person already has an account");

        var scope = TenantContext.current();
        for (UUID old : jdbc.queryForList("""
                SELECT id FROM clientflow.invites
                WHERE email = ? AND accepted_at IS NULL AND revoked_at IS NULL""", UUID.class, email)) {
            revokeRow(old);
        }

        UUID id = UUID.randomUUID();
        String token = InviteTokens.create();
        Instant expires = Instant.now().plus(VALID_FOR);
        jdbc.update("""
                        INSERT INTO clientflow.invites (id, tenant_id, email, name, role, client_id, token_hash, created_by, expires_at)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)""",
                id, scope.tenantId(), email, in.name().trim(), in.role().name(), in.clientId(),
                InviteTokens.hash(token), scope.userId(), Timestamp.from(expires));
        audit.record("INVITE_CREATED", id, email + " as " + in.role());
        return new Created(id, token, expires);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional
    public void revoke(@PathVariable UUID id) {
        if (revokeRow(id) == 0) throw ApiException.notFound();
        audit.record("INVITE_REVOKED", id, "Link cancelled");
    }

    private int revokeRow(UUID id) {
        return jdbc.update("""
                UPDATE clientflow.invites SET revoked_at = now()
                WHERE id = ? AND accepted_at IS NULL AND revoked_at IS NULL""", id);
    }
}
