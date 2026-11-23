# ClientFlow

Multi-tenant B2B client portal and invoicing engine for agencies and service providers.

**Live demo:** https://clientflow-02p9.onrender.com (free hosting: the first load can take about 3 minutes. Please use invented data.)

**Payments run in Razorpay test mode: no real money moves.** On the checkout page, use test card `4100 2800 0000 1007`, any future expiry, any CVV and OTP `1234`. Never enter a real card.

[![test](https://github.com/Lingesh-08/clientflow/actions/workflows/test.yml/badge.svg)](https://github.com/Lingesh-08/clientflow/actions/workflows/test.yml)

**Stack:** Java 21, Spring Boot 4.1, Spring Security, Hibernate, PostgreSQL with Row-Level Security, Flyway, React 19, TypeScript, Vite, Docker, GitHub Actions.

| Phase | Scope | Status |
|---|---|---|
| 1 | Tenancy, login, roles, three portals, audit log, attack tests | **Done** |
| 2 | Deliverables, approvals, dependencies, invite links | **Done** |
| 3 | Invoices, GST, monthly billing | **Done** |
| 4 | Payment links and webhook (Razorpay) | **Done**, verified in Razorpay test mode |
| 5 | One-container deploy, CI | **Live** on Render and Supabase |

## Run on Windows (no Docker, no Supabase needed)

Needs Java 21 and Node 22.22 or newer. All commands are for PowerShell, each run from the repository folder.

First time only:

```powershell
cd frontend; npm install
```

```powershell
cd backend; .\mvnw.cmd spring-boot:test-run "-Dspring-boot.run.arguments=--seed"
```

Every time, window 1 (wait for `Started LocalClientFlow`):

```powershell
cd backend; .\mvnw.cmd spring-boot:test-run
```

Window 2, then open http://127.0.0.1:3100 :

```powershell
cd frontend; npm run dev
```

Demo workspaces are `north-studio` and `south-labs`. Emails are `admin@example.com`, `manager@example.com`
and `client@example.com`. The password is in `backend\.localdb\demo-login.txt`.

Stop each window with Ctrl+C. Closing the backend window with X can leave Postgres running on port 5440.
If the next start fails for that reason, end `postgres.exe` in Task Manager.

API docs: http://127.0.0.1:8090/swagger-ui.html

## Test

```powershell
cd backend; .\mvnw.cmd test
```

Add the browser test (uses installed Microsoft Edge):

```powershell
cd backend; $env:E2E="1"; .\mvnw.cmd test; Remove-Item Env:E2E
```

The tests carry Postgres binaries for Windows and Linux (amd64).

## Payments

The live demo uses Razorpay **test mode**. Locally, without keys, **Pay** is a demo: the invoice becomes "Paid (demo)" and no money moves.

For Razorpay test mode, set these on the server. Never commit them.

| Variable | Value |
|---|---|
| `RAZORPAY_KEY_ID` | test key id (`rzp_test_...`) |
| `RAZORPAY_KEY_SECRET` | test key secret |
| `RAZORPAY_WEBHOOK_SECRET` | the secret you typed when creating the webhook |

The webhook is `POST /api/webhooks/razorpay`, event `payment_link.paid`. Razorpay cannot reach localhost, so it
needs a deployed URL or a tunnel.

## Deploy (Render and Supabase)

`render.yaml` is a Render blueprint for the `Dockerfile`. The database settings are:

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

1. An agency signs up and invites account managers and clients.
2. A manager sends a deliverable for approval.
3. The client approves it or asks for changes.
4. Approved work becomes an invoice with GST, or clients are billed monthly.
5. The client pays, and the invoice is marked paid.

```
React -> session filter -> controller -> service -> PostgreSQL (Row-Level Security)
```

Every request runs inside one agency's scope, and PostgreSQL filters the rows again, so a query that forgets a
`WHERE` clause still cannot read another agency's data.
