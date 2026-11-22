# ClientFlow on your resume

Rule: a line goes on the resume only when you can explain it for two minutes without notes.

## Stage 1: use for applying now, and learn LEARN.md before any interview

**ClientFlow: Multi-Tenant Client Portal and GST Invoicing** | Java, Spring Boot, React, TypeScript, PostgreSQL

- Built a full-stack portal with Admin, Manager and Client roles, where agencies share work, get client approval and raise invoices.
- Isolated each agency's data using role-based access control and PostgreSQL Row-Level Security, with cookie-based JWT login.
- Implemented GST invoicing (CGST/SGST/IGST) and scheduled monthly billing that avoids duplicate invoices.

Before the interview, check that you can:

- [ ] draw the path of one click
- [ ] explain why Agency A can't see Agency B
- [ ] work out both GST examples on paper
- [ ] make one change from LEARN.md section 9 by yourself

## Stage 2: add each line only after its condition is met

| Line | Add it when |
|---|---|
| Integrated Razorpay payment links with signature-verified, idempotent webhooks. | You completed one payment with your own Razorpay **test** account |
| Modelled client approvals as a state machine with optimistic locking to prevent approving stale content. | You can explain LEARN.md section 6 |
| Resolved task dependencies using topological sort with cycle detection. | You can write Kahn's algorithm on paper |
| Secured onboarding with single-use, hashed invite tokens. | You can explain PHASE2.md questions 8 and 9 |
| Verified tenant isolation and billing with integration tests on real PostgreSQL and a Playwright browser test. | You ran the tests and can explain three of them |
| Deployed as a Docker container on Render with Supabase PostgreSQL, with a live link. | The live link works |
| Set up GitHub Actions to run tests on every push. | The Actions tab is green |

## Links

- A private repository link shows 404 to recruiters, so leave it off until the repository is public.
- Add a live link only after you have opened it yourself in a private window.

## Don't write

- "Production-ready", "used by N agencies" or "GST compliant": not true.
- Speed or scale numbers: nothing was measured.
- "Ledger", "microservices" or "Kafka": not in this project.
