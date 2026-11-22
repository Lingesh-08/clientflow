# Learn ClientFlow in two days

Read only this file first. It has the workflow, the code and the questions.

Parts marked **LATER** are built and working, but you don't need them for your first interview.

---

## 1. The app in five lines

1. An **agency** signs up. Its admin invites **managers** and **clients**.
2. A manager creates a **deliverable** (a piece of work) and sends it for approval.
3. The client **approves** it or **asks for changes**.
4. The manager turns approved work into an **invoice with GST**.
5. The client **pays**, and the invoice shows **Paid**.

Say these five lines aloud until you don't need to look.

| Who | Can do |
|---|---|
| Admin | Everything in their own agency, except approve or pay for a client |
| Manager | Work and invoices of the clients assigned to them |
| Client | See their own company, approve work, pay invoices |

**30-second pitch:** "ClientFlow is a multi-tenant portal where agencies share work with their clients, get it
approved and bill for it with GST. I used Spring Boot, React and PostgreSQL. The main challenge was isolation: one
agency must never see another's data, so it is checked in the backend and again in the database."

---

## 2. The one path every click follows

```
React page -> api.ts -> SessionFilter -> Controller -> Service -> PostgreSQL
 (button)    (fetch)    (who are you?)   (allowed?)    (rules)    (only your rows)
```

| Layer | Its one job | Example file |
|---|---|---|
| React page | Show data and buttons | `frontend/src/pages/Invoices.tsx` |
| `api.ts` | Send the HTTP request | `frontend/src/api.ts` |
| Filter | Cookie to user | `auth/SessionFilter.java` |
| Controller | URL, input check, role check | `billing/InvoiceController.java` |
| Service | Business rules | `billing/InvoiceService.java` |
| Database | Store, and hide other agencies' rows | `V3__billing.sql` |

Java paths start at `backend/src/main/java/com/clientflow/`.

---

## 3. Day 1 morning: use it

Start the app (see the README) and use workspace `north-studio`.

1. **Manager:** Deliverables, add one, Start work, Send for approval.
2. **Client:** Deliverables, Approve.
3. **Manager:** Invoices, choose the work, enter 10000, Create invoice.
4. **Client:** Invoices, Pay. Locally this is a demo payment and no money moves.
5. **Admin:** Audit log. See who did what.
6. Log in to `south-labs`. None of the above is visible there.

---

## 4. Day 1 afternoon: login

**Step 1. Check the password.** It is stored as a BCrypt hash, never as text. (`auth/AuthService.java`)

```java
boolean ok = passwords.matches(password, user == null ? null : user.getPasswordHash());
```

**Step 2. Give a signed token in a cookie.** (`auth/SessionService.java`)

```java
return ResponseCookie.from(COOKIE, value).httpOnly(true).secure(props.cookieSecure())
        .sameSite("Strict").path("/api").maxAge(ttl).build();
```

- The token (JWT) says "user X of agency Y" and is signed, so it can't be edited.
- `httpOnly`: JavaScript can't read the cookie.
- `SameSite=Strict`: other websites can't use it.

**Step 3. On every request, find out who it is.** (`auth/SessionFilter.java`)

```java
var scope = cookie == null ? null : sessions.resolve(cookie.getValue()).orElse(null);
```

`scope` holds four things: agency, user, role, client.

**Step 4. Check the role.** (any controller)

```java
@PreAuthorize("hasAnyRole('ADMIN', 'MANAGER')")
```

**Remember:** 401 = I don't know you. 403 = I know you, but you can't do this. 404 = it doesn't exist for you.

---

## 5. Day 1 evening: how Agency A can't see Agency B

This is the question you will get. The answer is three small steps.

**Step 1. Every table has a `tenant_id` column.** Tenant just means agency.

**Step 2. At the start of each transaction, Spring tells Postgres the agency.**
(`tenancy/TenantTransactionManager.java`)

```sql
SELECT set_config('app.tenant_id', ?, true)   -- shortened; true = only for this transaction
```

**Step 3. Postgres adds that rule to every query.** This is Row-Level Security. (`V3__billing.sql`)

```sql
CREATE POLICY invoice_rule ON invoices TO clientflow_app
    USING (tenant_id = current_tenant() AND EXISTS (SELECT 1 FROM clients c WHERE c.id = client_id));
```

In words: *you get a row only if it is your agency's, and it belongs to a client you are allowed to see.*

So even `SELECT * FROM invoices`, with no WHERE, returns only your agency's invoices.

**Why not just write `WHERE tenant_id = ?` everywhere?** Forget it once and data leaks. The database never forgets.

**Try it:** open `InvoiceService.list()`. It has no WHERE, and it is still safe.

---

## 6. Day 2 morning: deliverables and approval

```
Draft -> In progress -> Waiting for client -> Approved
                              |      ^
                              v      |
                        Changes requested
```

**The rules are one list.** (`deliverable/Action.java`)

```java
START(Set.of(DRAFT), IN_PROGRESS, Set.of(ADMIN, MANAGER), false),
SUBMIT(Set.of(IN_PROGRESS, CHANGES_REQUESTED), SUBMITTED, Set.of(ADMIN, MANAGER), true),
APPROVE(Set.of(SUBMITTED), APPROVED, Set.of(CLIENT), false),
REQUEST_CHANGES(Set.of(SUBMITTED), Status.CHANGES_REQUESTED, Set.of(CLIENT), true);
```

Read a line as: *from this status, to that status, by these roles, is a note needed?*

**Three checks run.** (`DeliverableService.act`, shortened)

```java
if (!action.isAllowedFor(role))          // 403 wrong person
if (d.getVersion() != seenVersion)       // 409 it changed since you looked
if (!action.isValidFrom(d.getStatus()))  // 409 wrong step
```

**Why a version?** The client opens version 1. The content becomes version 2. Their click must not approve text
they never saw. This is called optimistic locking.

---

## 7. Day 2 afternoon: invoice, GST, payment

### GST (`billing/Gst.java`)

```java
if (agencyState.equals(clientState)) {
    long half = Math.round(amountPaise * rate / 200.0);
    return new Gst(half, half, 0);
}
return new Gst(0, 0, Math.round(amountPaise * rate / 100.0));
```

Do this on paper. The agency is in Tamil Nadu and the work costs ₹10,000 at 18%.

| Client in | CGST | SGST | IGST | Total |
|---|---|---|---|---|
| Tamil Nadu | 900 | 900 | 0 | 11,800 |
| Karnataka | 0 | 0 | 1,800 | 11,800 |

Money is saved in **paise as whole numbers**, because decimals like 0.1 + 0.2 are not exact in computers.

### Create invoice (`billing/InvoiceService.java`)

1. Is the work approved? If not, 409.
2. Calculate GST.
3. Take the agency's next number: INV-00001, INV-00002.
4. Save. `UNIQUE (deliverable_id)` stops double billing.

### Monthly billing (`billing/MonthlyBillingJob.java`)

Every minute: find plans whose date has come, move the date one month ahead, create the invoice.

```sql
UPDATE clientflow.recurring_plans SET next_date = ? WHERE id = ? AND next_date = ? AND active
```

If the job runs twice, the second update changes 0 rows, so there is no second invoice.

### Payment (`payment/` folder)

```
Client clicks Pay -> we ask Razorpay for a link -> client pays on Razorpay's page
                                                        |
Invoice = PAID <- we check the signature <- Razorpay calls our webhook
```

A **webhook** is another company's server calling your API when something happens.

**Is it really Razorpay?** Both sides share a secret. We hash the body with it and compare.

```java
if (!isGenuine(body, signature)) return ResponseEntity.status(401).build();
```

**What if Razorpay sends it five times?** This updates only once. That is called idempotency.

```sql
UPDATE clientflow.invoices SET status = 'PAID' ... WHERE id = ? AND status = 'UNPAID'
```

---

## 8. Day 2 evening: 25 questions

Cover the answers and say them aloud.

### Project
1. **What is it?** A portal where agencies get work approved by clients and bill them with GST.
2. **Why this stack?** Spring Boot for security and transactions, Postgres for relations and Row-Level Security, React for role-based screens.
3. **What was hardest?** Isolation. Forgetting one WHERE leaks data, so the database enforces it.
4. **A bug you can talk about?** The database URL contained the admin user, which skips Row-Level Security. A startup check caught it.
5. **What would you improve?** Emails, pagination, PDF invoices, deployment.

### Java and Spring
6. **Controller vs service?** A controller handles HTTP. A service holds the rules.
7. **What is dependency injection?** Spring creates objects and passes them into constructors.
8. **What is a filter?** Code that runs before every controller. Mine identifies the user.
9. **What does `@Transactional` do?** All database changes in the method succeed together or roll back together.
10. **Why an enum for actions?** A fixed list, checked by the compiler, with the rules in one place.
11. **What is a record?** A short immutable class for carrying data.

### Security
12. **Authentication vs authorization?** Who you are, and what you may do.
13. **Why BCrypt?** It is slow and salted, so stolen hashes are hard to crack.
14. **What is a JWT?** Signed data. Readable, but not editable without the secret.
15. **Why a cookie and not localStorage?** A malicious script can read localStorage, but not an HttpOnly cookie.
16. **What is CSRF?** Another site using your cookie. SameSite plus a required custom header stop it.
17. **How do you prevent SQL injection?** Every value is a `?` parameter, never joined into the SQL string.

### Database
18. **What is multi-tenancy?** One app and database serving many organisations, each isolated.
19. **What is Row-Level Security?** A database rule that filters rows for every query.
20. **What is a foreign key?** A column that must point to an existing row.
21. **Why unique constraints?** They stop duplicates even when two requests arrive together.
22. **What is Flyway?** Numbered SQL files that version the schema. Never edit one that has run.

### Billing
23. **CGST, SGST, IGST?** Same state is CGST + SGST. Different states is IGST.
24. **How do you trust a webhook?** HMAC signature with a shared secret.
25. **What is idempotency?** Doing it many times has the same result as once.

### When you don't know
Say: "I haven't gone deep into that part yet. My understanding is ..." Never invent an answer.

If asked whether you used AI, say yes, and then show that you understand it: draw the path from section 2 and
explain any file on it.

---

## 9. Small changes to practise (interviewers ask for these live)

1. Change the monthly job from every minute to every 5 minutes. (`fixedDelay`)
2. Add a 12% GST rate. (two places: Java and React)
3. Show the number of unpaid invoices above the table. (React only)

Then run `.\mvnw.cmd test` in `backend`.

---

## 10. LATER: built, but learn it afterwards

Don't put these on your resume until you can explain them.

| Topic | Where | Read |
|---|---|---|
| Dependencies and topological sort | `DependencyGraph.java` | PHASE2.md, questions 5 to 7 |
| Advisory locks | `DeliverableService.lockGraph` | PHASE2.md, question 6 |
| Triggers that repeat the workflow | `V2`, `guard_deliverable` | PHASE2.md, question 2 |
| `SECURITY DEFINER` functions | `V1`, `V2` | PHASE1.md follow-ups, PHASE2.md question 10 |
| Hibernate `@TenantId` | `TenancyConfig.java` | PHASE1.md, question 2 |
| Invite token hashing | `invite/` | PHASE2.md, question 8 |
| Login rate limiter | `LoginRateLimiter.java` | PHASE1.md follow-ups |

## Honest limits (say them if asked)

- Not a legal tax invoice yet: no GSTIN, SAC code, financial-year numbering or PDF. Union territory tax is shown as SGST.
- The Razorpay code is tested against a fake server. It has not been run with a real Razorpay test account.
- No refunds, part payments or invoice cancellation.
- Not deployed, and not load tested.
