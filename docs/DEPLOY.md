# Put ClientFlow online (about 45 minutes)

## The idea in three lines

1. **GitHub** keeps the code and runs the tests.
2. **Supabase** is the PostgreSQL database.
3. **Render** builds the `Dockerfile` and runs one app: Spring Boot with React inside it.

```
Browser  -->  Render (Spring Boot + React)  -->  Supabase (PostgreSQL)
```

Never paste a password or key into chat, code or a commit.

---

## Step 1. GitHub (10 min)

Your commits contain your name and email, and a public repository shows both. Decide on that before the first push.

1. Open https://github.com/new, name it `clientflow`, and choose **Private** and add no README, .gitignore or license.
2. In the ClientFlow folder, run this, with your username in place of `YOUR-USERNAME`:

```powershell
git remote add origin https://github.com/YOUR-USERNAME/clientflow.git
```

```powershell
git push -u origin main
```

**Check:** the **Actions** tab shows two green ticks after a few minutes.

## Step 2. Supabase (10 min)

1. Create a **new** project named `clientflow`. Don't reuse another project's.
2. Pick the **Singapore** region and save the database password in a password manager.
3. Click **Connect**, choose **Session pooler**, and note the host and the project ref (the part after `postgres.`).

You don't create tables. The app does that on first start.

## Step 3. Render (15 min)

1. Sign in at https://render.com. When it asks for GitHub access, choose **Only select repositories** and pick
   `clientflow`, so it sees nothing else. Then choose **New**, then **Blueprint**, then your repository. It reads `render.yaml`.
2. Type these four values:

| Key | Value |
|---|---|
| `DB_URL` | `jdbc:postgresql://HOST:5432/postgres?sslmode=require` |
| `DB_OWNER_USER` | `postgres.PROJECT_REF` |
| `DB_OWNER_PASSWORD` | your Supabase database password |
| `DB_APP_USER` | `clientflow_app.PROJECT_REF` |

3. Deploy. The first build takes several minutes.

**Check:** `https://YOUR-APP.onrender.com/actuator/health` shows `{"status":"UP"}`.

## Step 4. Try it (10 min)

Create an agency on the live URL and do the five-line workflow from LEARN.md. Use invented names and emails only:
it is a public demo, and Pay is fake ("Paid (demo)").

---

## Step 5. Razorpay test payment (20 min, can be done later)

Test mode moves no money and needs no card or bank account of yours.

1. Sign up at https://razorpay.com, stay in **Test Mode**, and skip activation (KYC is only for live payments).
2. Generate test API keys. The key id starts with `rzp_test_`.
3. **Accounts & Settings > Webhooks > Add:** URL `https://YOUR-APP.onrender.com/api/webhooks/razorpay`, a new long
   random secret, event `payment_link.paid`. The test-mode OTP is `754081`.
4. In Render, **Environment**, add `RAZORPAY_KEY_ID`, `RAZORPAY_KEY_SECRET` and `RAZORPAY_WEBHOOK_SECRET`, then save
   and deploy. The fake Pay button switches itself off once keys exist.
5. As a client, press Pay. Use test card `4100 2800 0000 1007`, any future date, any CVV and any 4 to 10 digit OTP.

**Check:** you return to Invoices, and after a refresh it says **Paid**, without "(demo)".

Test mode allows 30 payment links in total, so don't click through them casually.

---

## Good to know

- **It sleeps.** Free Render stops after 15 idle minutes. Waking takes about 3 minutes: Java took 153 seconds
  to start in a local test limited to 0.1 CPU. Open the link before an interview.
- **Monthly billing pauses while it sleeps**, then catches up when it wakes.
- **Free Supabase can pause** when unused for about a week. Press Restore in its dashboard.
- **Don't regenerate `DB_APP_PASSWORD`.** The database user is created with it on the first start only.
- **Anyone can sign up** on the public URL. That is fine for a demo, not for real customers.
- **Deploys are manual:** press **Manual Deploy** in Render after a push.

## If something fails

| You see | Do |
|---|---|
| `Tenant or user not found` | The username needs `.PROJECT_REF` at the end, and the host must match your project's |
| Same error only for `clientflow_app` | Wait two minutes and redeploy, because the user was just created |
| `UnknownHost` or a connection timeout | Use the Session pooler host, not the direct one |
| `password authentication failed` for `clientflow_app` | `DB_APP_PASSWORD` changed after the first start. Put the old value back |
| `can bypass RLS` | `DB_APP_USER` must be `clientflow_app...`, never `postgres...` |
| Out of memory | Lower `-Xmx220m` in the Dockerfile |

## Interview questions

1. **How is it deployed?** One Docker container with Spring Boot serving React, and managed Postgres.
2. **Why one container?** One URL, so the cookie works without CORS, and there is less to manage.
3. **What is a multi-stage Dockerfile?** Build with big images, then copy only the jar into a small one.
4. **Where are the secrets?** In the host's environment variables, never in Git.
5. **What is CI?** The tests run automatically on every push.
