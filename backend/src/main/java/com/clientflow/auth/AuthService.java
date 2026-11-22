package com.clientflow.auth;

import com.clientflow.audit.AuditService;
import com.clientflow.team.*;
import com.clientflow.tenancy.TenantContext;
import com.clientflow.tenancy.TenantContext.Scope;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

@Service
class AuthService {
    record Identity(UUID tenantId, UUID userId) {}

    private final JdbcTemplate jdbc;
    private final UserRepository users;
    private final Passwords passwords;
    private final AuditService audit;
    private final TransactionTemplate tx;

    AuthService(JdbcTemplate jdbc, UserRepository users, Passwords passwords, AuditService audit, TransactionTemplate tx) {
        this.jdbc = jdbc;
        this.users = users;
        this.passwords = passwords;
        this.audit = audit;
        this.tx = tx;
    }

    // The scope must exist BEFORE the transaction begins, hence TransactionTemplate here.
    Identity register(AuthController.Register r) {
        var id = new Identity(UUID.randomUUID(), UUID.randomUUID());
        String hash = passwords.hash(r.password());
        TenantContext.callAs(new Scope(id.tenantId(), id.userId(), Role.ADMIN.name(), null), () -> tx.execute(status -> {
            jdbc.update("INSERT INTO clientflow.tenants (id, slug, name, state_code) VALUES (?, ?, ?, ?)",
                    id.tenantId(), r.workspace(), r.agencyName().trim(), r.stateCode());
            jdbc.update("INSERT INTO clientflow.users (id, tenant_id, email, password_hash, name, role) VALUES (?, ?, ?, ?, ?, 'ADMIN')",
                    id.userId(), id.tenantId(), r.email().toLowerCase(Locale.ROOT), hash, r.name().trim());
            audit.record("AGENCY_CREATED", id.tenantId(), r.agencyName().trim());
            return id;
        }));
        return id;
    }

    Optional<Identity> login(String workspace, String email, String password) {
        UUID tenant = jdbc.queryForObject("SELECT clientflow.tenant_id_for_slug(?)", UUID.class, workspace);
        AppUser user = tenant == null ? null : TenantContext.callAs(Scope.auth(tenant),
                () -> tx.execute(status -> users.findByEmail(email).orElse(null)));
        boolean ok = passwords.matches(password, user == null ? null : user.getPasswordHash());
        return ok && user.isActive() ? Optional.of(new Identity(tenant, user.getId())) : Optional.empty();
    }
}
