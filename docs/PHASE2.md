# Phase 2: deliverables, approvals and invites

## The idea in one minute

An agency does work (a **deliverable**) for a client and sends it for review. The client approves it or asks for
changes. Nobody at the agency, admins included, can approve on the client's behalf. New people join through
one-time invite links, so an admin never knows their password.

```
DRAFT --start--> IN_PROGRESS --submit--> SUBMITTED --approve--> APPROVED (final)
 staff              staff                 |     ^     client
                          request changes |     | submit again
                                   client v     | staff
                                  CHANGES_REQUESTED
```

- A draft is invisible to the client.
- A deliverable cannot start until everything it depends on is approved.
- Every step writes a history row that the app itself cannot forge.

## What happens when a client clicks Approve

1. React sends `{action: "APPROVE", version: 2}`, where 2 is the version on the screen.
2. `Action` checks that the role may do this.
3. RLS decides whether the row is visible. If not, the answer is 404.
4. The service compares versions. If the content changed since the client saw it, the answer is 409.
5. Hibernate runs `UPDATE ... WHERE id = ? AND version = ?`, so of two simultaneous decisions one wins.
6. The trigger `guard_deliverable` checks the transition again inside Postgres.
7. The trigger `record_deliverable_event` writes history, then the service writes the audit row. All one transaction.

## What happens with an invite

1. The admin gets `/invite#<256-bit random token>` once. The database keeps only its SHA-256 hash.
2. The part after `#` never reaches a server, so it is not in access logs.
3. The invitee chooses a password. `accept_invite` claims the link, creates the user and audits, in one statement.
4. The link fails if it was used, revoked, replaced, expired, or created by an admin who was deactivated.

## Read the code in this order

Paths are under `backend/src/main/java/com/clientflow/` unless shown otherwise.

1. `deliverable/Action.java`: the whole state machine on one screen.
2. `backend/src/main/resources/db/migration/V2__deliverables_and_invites.sql`
3. `deliverable/DeliverableService.java`
4. `deliverable/DependencyGraph.java`: your DSA talking point.
5. `invite/InviteController.java`, then `auth/InviteAcceptController.java`
6. `DeliverableTest` and `InviteTest` under `backend/src/test/java/com/clientflow/`
7. `frontend/src/pages/Deliverables.tsx`

## 10 interview questions

**1. Why a state machine and not a status field anyone can set?**
Every legal move is listed once with its roles, so illegal moves are impossible by default. A new move is one enum
constant and one database rule, with no scattered `if`s.

**2. Why enforce it in both Java and Postgres?**
Java gives clear errors. The database is the guarantee: a bug, a script or a future service using the app's
database user still cannot fake an approval. The cost is two places to change.

**3. A manager edits the submission while the client clicks Approve. What happens?**
The client sends the version they saw. If it moved, they get 409 and must review again.

**4. Optimistic or pessimistic locking?**
Optimistic for approvals: conflicts are rare and no lock is held while a person thinks. Pessimistic, an advisory
lock per client, for dependency changes, because that check reads many rows.

**5. How do you detect circular dependencies?**
Kahn's topological sort: repeatedly take a node with no unmet dependency. If some are never taken, there is a
cycle. With a heap for due-date order it is O((V + E) log V).

**6. Why is cycle detection alone not enough?**
"A needs B" and "B needs A" can arrive together. Each sees no cycle and both commit, which is called write skew.
A per-client lock makes them run one after the other. My test fails if I remove that lock.

**7. Why not SERIALIZABLE isolation for that?**
It would work, but needs retry logic. The lock is narrow, explicit and released automatically at commit.

**8. Why hash invite tokens, and why SHA-256 when passwords use BCrypt?**
A database leak must not yield working links. BCrypt is slow to protect guessable passwords. A 256-bit random
token cannot be guessed, so a fast hash is enough and allows an indexed lookup.

**9. Two people open the same invite at once. How is it single-use?**
`UPDATE ... WHERE accepted_at IS NULL RETURNING`. The second waits on the row lock, re-checks and matches nothing.
A test sends 10 at once and exactly one succeeds.

**10. How can history not be forged if the app writes to the database?**
The app has no INSERT on that table. A `SECURITY DEFINER` trigger writes it from the real state change, with a
pinned `search_path`. The limit: the database owner could still tamper by dropping triggers.

### Follow-ups to be ready for

- **N+1 queries?** The list uses one query for deliverables and one for all edges.
- **How did you migrate safely?** V1 was never edited. A test inserts V1 data, runs V2 and checks it survived.
- **Why is the clients rule not repeated?** The deliverable policies query `clients`, whose own RLS policy applies.

## Your exercise: let staff withdraw a submission (about 30 minutes)

`SUBMITTED` goes back to `IN_PROGRESS`, for staff only.

1. Add `WITHDRAW` to `Action` and the `switch` in `Deliverable`, then try it. **It will fail.** Work out which layer stopped you.
2. Fix that in a new migration with `CREATE OR REPLACE FUNCTION`. Never edit V2.
3. Add the button, a test that a client cannot withdraw, and a test that approving after a withdrawal fails.

## Known limits after phase 2

- Invite links are copied by hand. Email is not integrated.
- Submissions are text or a link, with no file upload.
- Titles and details cannot be edited, and drafts cannot be deleted.
- Lists are not paginated.
- A deactivated person cannot be re-invited with the same email.
