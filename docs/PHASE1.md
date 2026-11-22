# Phase 1: how ClientFlow works

## The idea in one minute

ClientFlow is one app used by many agencies. Each agency is a **tenant**. An agency has clients, and three kinds of user.

| Role | Sees | Can change |
|---|---|---|
| Admin | Everything in their agency | Clients, people |
| Account manager | Clients assigned to them | Nothing yet |
| External client | Their own company | Nothing yet |

There are two walls: **agency from agency**, and **client from client** inside an agency.

## What happens on one request

```
React        GET /api/clients   (the browser attaches the HttpOnly cookie)
  |
SessionFilter               verify the token, load the user, reject if deactivated
  |                         put {tenant, user, role, client} in TenantContext
Spring Security             is this role allowed on this endpoint?           LAYER 1
  |
TenantTransactionManager    BEGIN; set_config('app.tenant_id', ..., true)
  |
Hibernate @TenantId         adds  WHERE tenant_id = ?                        LAYER 2
  |
PostgreSQL RLS              hides every row the policy does not allow        LAYER 3
  |
SessionFilter (finally)     clear TenantContext, because the thread is reused
```

## Read the code in this order

Paths are under `backend/src/main/java/com/clientflow/` unless shown otherwise.

1. `backend/src/main/resources/db/migration/V1__tenancy.sql`: tables and policies. The most important file.
2. `tenancy/TenantContext.java`: who the current thread works for.
3. `tenancy/TenantTransactionManager.java`: passes that to Postgres.
4. `tenancy/TenancyConfig.java`: passes it to Hibernate, and checks the database user at startup.
5. `auth/SessionFilter.java` and `auth/SessionService.java`: from cookie to user.
6. `client/ClientController.java`: notice that `list()` has no role checks.
7. `backend/src/test/java/com/clientflow/IsolationTest.java`: the attacks.
8. `frontend/src/api.ts`, then `frontend/src/App.tsx`.

## Words to know

- **Tenant:** one customer organisation of the SaaS.
- **RLS (Row-Level Security):** Postgres adds a condition to every query on a table.
- **JWT:** a signed token. It can be read by anyone, but not altered.
- **HttpOnly cookie:** a cookie JavaScript cannot read.
- **CSRF:** another website making your browser send a request with your cookie.
- **ThreadLocal:** a variable with a separate value per thread.
- **Connection pool:** database connections reused across requests.
- **Composite foreign key:** a reference on two columns, here `(tenant_id, id)`.

## 10 interview questions

**1. Why a shared schema instead of a database per tenant?**
It is cheap, needs one migration and onboards a tenant with one insert. The risk is leakage, which I handle with
RLS. For a bank-sized tenant that needs physical isolation, I would move it to its own database.

**2. Isn't Hibernate `@TenantId` enough?**
No. It filters queries, but an entity update or delete runs as `WHERE id = ?`, and native SQL is not filtered.
RLS covers both, and my tests run raw SQL to prove it.

**3. How does Postgres know the tenant when all requests share one database user?**
At the start of each transaction I call `set_config('app.tenant_id', value, true)`. Policies read it with
`current_setting`. `true` makes it local to that transaction.

**4. Connections are pooled. Why doesn't the tenant leak?**
The setting disappears at commit or rollback. With no setting, the policy compares with NULL and returns no rows,
so it fails closed. A test sends 400 mixed requests on 30 threads over 3 connections.

**5. What can go wrong with ThreadLocal?**
Tomcat reuses threads, so a value left behind reaches the next request. My only setter is `callAs`, which restores
in `finally`. It also does not pass to `@Async` threads, so a background job must set its own scope.

**6. Why two database users?**
Table owners and Supabase's `postgres` user bypass RLS. Migrations use the owner and the app uses
`clientflow_app`. This caught a real bug: a JDBC URL contained `user=postgres`, and the startup check stopped the app.

**7. Why a cookie instead of localStorage? What about CSRF?**
An XSS bug can read localStorage but not an HttpOnly cookie. Cookies bring CSRF, so I use `SameSite=Strict` and
require a custom header that another site cannot send without CORS permission.

**8. A JWT is stateless. Why read the user on every request?**
For immediate revocation and role accuracy. It costs one primary-key lookup. At larger scale I would cache it
for a few seconds, or use short access tokens with refresh tokens.

**9. Why 404 and not 403 for another agency's client?**
A 403 confirms that the id exists. 404 reveals nothing.

**10. How is the audit log immutable, and what is the limit?**
The app has only SELECT and INSERT, and triggers reject UPDATE, DELETE and TRUNCATE even for the owner. The owner
could still drop a trigger, so for stronger proof I would hash-chain the rows or ship them to write-once storage.

### Follow-ups to be ready for

- **Rate limiter complexity?** Token bucket, O(1) per call, LRU-capped map. It works on one server; several need Redis.
- **Why does login need `SECURITY DEFINER`?** The tenant is unknown before login, so RLS would hide it. The function
  returns only an id, and pins `search_path` so it cannot be hijacked.
- **Why composite foreign keys?** Foreign key checks ignore RLS. `(tenant_id, manager_id)` makes a cross-agency
  reference impossible.
- **How do you know the tests work?** With RLS disabled on `clients`, 8 of the 27 tests failed.

## Your exercise: add a phone number to clients (about 30 minutes)

1. Create `V2__client_phone.sql` next to V1 and add a nullable `phone varchar(15)` column. Never edit V1.
2. Add the field to `Client`, to `Input` and `View` in `ClientController`, and to the React form and table.
3. Edit a client's phone. **It will fail.** Find out why in V1, and fix it in V2.
4. Add a test that Agency A cannot change Agency B's phone.

Hint for step 3: read the `GRANT` lines. Being able to explain that failure is the point of the exercise.

## Known limits after phase 1

- Admins set temporary passwords. Invite links come in phase 2.
- No email verification or password reset.
- Agency sign-up has no rate limit, and the login limiter is in memory.
- The audit screen shows only the latest 100 rows.
- Supabase, deployment and load testing are not done. Do not put performance numbers on a resume yet.
