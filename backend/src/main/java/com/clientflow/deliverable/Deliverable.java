package com.clientflow.deliverable;

import jakarta.persistence.*;
import org.hibernate.annotations.TenantId;

import java.time.LocalDate;
import java.util.UUID;

@Entity
@Table(name = "deliverables", schema = "clientflow")
public class Deliverable {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @TenantId
    @Column(updatable = false)
    private UUID tenantId;

    @Column(updatable = false)
    private UUID clientId;
    @Column(updatable = false)
    private String title;
    @Column(updatable = false)
    private String description;
    @Column(updatable = false)
    private LocalDate dueDate;

    @Enumerated(EnumType.STRING)
    private Status status = Status.DRAFT;
    private String submission;
    private String feedback;

    /** Adds "AND version = ?" to the UPDATE, so of two simultaneous decisions only one wins. */
    @Version
    private int version;

    protected Deliverable() {
    }

    Deliverable(UUID clientId, String title, String description, LocalDate dueDate) {
        this.clientId = clientId;
        this.title = title;
        this.description = description;
        this.dueDate = dueDate;
    }

    void apply(Action action, String note) {
        status = action.target();
        switch (action) {
            case START -> { }
            case SUBMIT -> {
                submission = note;
                feedback = null;
            }
            case APPROVE, REQUEST_CHANGES -> feedback = note;
        }
    }

    UUID getId() { return id; }
    UUID getClientId() { return clientId; }
    String getTitle() { return title; }
    String getDescription() { return description; }
    LocalDate getDueDate() { return dueDate; }
    Status getStatus() { return status; }
    String getSubmission() { return submission; }
    String getFeedback() { return feedback; }
    int getVersion() { return version; }
}
