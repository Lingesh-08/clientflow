package com.clientflow.team;

import jakarta.persistence.*;
import org.hibernate.annotations.TenantId;

import java.util.UUID;

@Entity
@Table(name = "users", schema = "clientflow")
public class AppUser {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @TenantId
    @Column(updatable = false)
    private UUID tenantId;

    @Column(updatable = false)
    private String email;
    @Column(updatable = false)
    private String passwordHash;
    @Column(updatable = false)
    private String name;
    @Enumerated(EnumType.STRING)
    @Column(updatable = false)
    private Role role;
    @Column(updatable = false)
    private UUID clientId;
    private boolean active = true;

    protected AppUser() {
    }

    public AppUser(String email, String passwordHash, String name, Role role, UUID clientId) {
        this.email = email;
        this.passwordHash = passwordHash;
        this.name = name;
        this.role = role;
        this.clientId = clientId;
    }

    public void deactivate() { active = false; }

    public UUID getId() { return id; }
    public UUID getTenantId() { return tenantId; }
    public String getEmail() { return email; }
    public String getPasswordHash() { return passwordHash; }
    public String getName() { return name; }
    public Role getRole() { return role; }
    public UUID getClientId() { return clientId; }
    public boolean isActive() { return active; }
}
