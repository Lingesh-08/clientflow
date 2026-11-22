package com.clientflow.deliverable;

import com.clientflow.team.Role;

import java.util.Set;

import static com.clientflow.deliverable.Status.*;
import static com.clientflow.team.Role.*;

/**
 * The state machine as data: who may do what, from where, to where. A trigger in V2 enforces it again.
 *
 *   DRAFT -start-> IN_PROGRESS -submit-> SUBMITTED -approve-> APPROVED
 *                                           |   ^
 *                           request changes v   | submit
 *                                    CHANGES_REQUESTED
 */
public enum Action {
    START(Set.of(DRAFT), IN_PROGRESS, Set.of(ADMIN, MANAGER), false),
    SUBMIT(Set.of(IN_PROGRESS, CHANGES_REQUESTED), SUBMITTED, Set.of(ADMIN, MANAGER), true),
    APPROVE(Set.of(SUBMITTED), APPROVED, Set.of(CLIENT), false),
    REQUEST_CHANGES(Set.of(SUBMITTED), Status.CHANGES_REQUESTED, Set.of(CLIENT), true);

    private final Set<Status> from;
    private final Status to;
    private final Set<Role> roles;
    private final boolean needsNote;

    Action(Set<Status> from, Status to, Set<Role> roles, boolean needsNote) {
        this.from = from;
        this.to = to;
        this.roles = roles;
        this.needsNote = needsNote;
    }

    boolean isAllowedFor(Role role) { return roles.contains(role); }
    boolean isValidFrom(Status status) { return from.contains(status); }
    boolean needsNote() { return needsNote; }
    Status target() { return to; }
}
