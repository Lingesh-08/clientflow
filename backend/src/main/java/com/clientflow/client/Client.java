package com.clientflow.client;

import jakarta.persistence.*;
import org.hibernate.annotations.TenantId;

import java.util.UUID;

@Entity
@Table(name = "clients", schema = "clientflow")
public class Client {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @TenantId
    @Column(updatable = false)
    private UUID tenantId;

    private String name;
    @Column(columnDefinition = "char(2)")
    private String stateCode;
    private UUID managerId;

    protected Client() {
    }

    public Client(String name, String stateCode, UUID managerId) {
        edit(name, stateCode, managerId);
    }

    public void edit(String name, String stateCode, UUID managerId) {
        this.name = name;
        this.stateCode = stateCode;
        this.managerId = managerId;
    }

    public UUID getId() { return id; }
    public String getName() { return name; }
    public String getStateCode() { return stateCode; }
    public UUID getManagerId() { return managerId; }
}
