# ClientFlow

Multi-tenant B2B client portal and invoicing engine for agencies and service providers.

**Stack:** Java 21, Spring Boot 4.1, Spring Security, Hibernate, PostgreSQL with Row-Level Security, Flyway, React 19, TypeScript, Vite.

| Phase | Scope | Status |
|---|---|---|
| 1 | Tenancy, login, roles, three portals, audit log, attack tests | **Done** |
| 2 | Deliverables, approvals, dependencies, invite links | **Done** |
| 3 | Invoices, GST rules, recurring billing | Next |
| 4 | Razorpay test mode, idempotent webhooks, payment ledger | Planned |
| 5 | CI, Docker, Supabase deploy, load test | Planned |

## Run on Windows (no Docker, no Supabase needed)

Needs Java 21 and Node 22.22 or newer. All commands are for PowerShell.

First time only:

```powershell
cd C:\Users\linge\Documents\ClientFlow\frontend; npm install
```

```powershell
cd C:\Users\linge\Documents\ClientFlow\backend; .\mvnw.cmd spring-boot:test-run "-Dspring-boot.run.arguments=--seed"
```

Every time, window 1 (wait for `Started LocalClientFlow`):

```powershell
cd C:\Users\linge\Documents\ClientFlow\backend; .\mvnw.cmd spring-boot:test-run
```

Window 2, then open http://127.0.0.1:3100 :

```powershell
cd C:\Users\linge\Documents\ClientFlow\frontend; npm run dev
```

Demo workspaces are `north-studio` and `south-labs`. Emails are `admin@example.com`, `manager@example.com`
and `client@example.com`. The password is in `backend\.localdb\demo-login.txt`.

Stop each window with Ctrl+C. Closing the backend window with X can leave Postgres running on port 5440.
If the next start fails for that reason, end `postgres.exe` in Task Manager.

API docs: http://127.0.0.1:8090/swagger-ui.html

## Test

```powershell
cd C:\Users\linge\Documents\ClientFlow\backend; .\mvnw.cmd test
```

Add the browser test (uses installed Microsoft Edge):

```powershell
cd C:\Users\linge\Documents\ClientFlow\backend; $env:E2E="1"; .\mvnw.cmd test; Remove-Item Env:E2E
```

The embedded Postgres test dependency is Windows-only for now. Linux CI comes in phase 5.

## Supabase (not yet tested)

Use a project created only for ClientFlow, with these environment variables:

| Variable | Value |
|---|---|
| `DB_URL` | `jdbc:postgresql://<session-pooler-host>:5432/postgres?sslmode=require` (never put a user in the URL) |
| `DB_OWNER_USER` | `postgres.<project-ref>`, used by migrations only |
| `DB_OWNER_PASSWORD` | the database password |
| `DB_APP_USER` | `clientflow_app.<project-ref>` |
| `DB_APP_PASSWORD` | a new random value, letters and digits only |
| `JWT_SECRET` | a new random value, at least 32 characters |

The app refuses to start if its database user can bypass Row-Level Security.

## How it works

- [Phase 1: tenancy and login](docs/PHASE1.md)
- [Phase 2: deliverables, approvals and invites](docs/PHASE2.md)
