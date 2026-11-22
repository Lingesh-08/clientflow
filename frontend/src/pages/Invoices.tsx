import type { FormEvent } from "react";
import { api, type Client, type Deliverable, type Invoice, type Plan, type Role } from "../api";
import { ErrorNote, Field, Heading, Table, useAction, useData } from "../components";

// The server works in paise. Rupees exist only on the screen.
const rupees = (paise: number) => (paise / 100).toLocaleString("en-IN", { style: "currency", currency: "INR" });
const toPaise = (value: FormDataEntryValue | null) => Math.round(Number(value) * 100);

const RateSelect = () => (
  <label>
    GST rate
    <select name="gstRate" defaultValue="18">
      {[0, 5, 18, 40].map((rate) => <option key={rate} value={rate}>{rate}%</option>)}
    </select>
  </label>
);

const taxText = (i: Invoice) =>
  i.igstPaise > 0 ? `IGST ${rupees(i.igstPaise)}`
    : i.cgstPaise > 0 ? `CGST ${rupees(i.cgstPaise)} + SGST ${rupees(i.sgstPaise)}`
      : "No GST";

export default function Invoices({ role }: { role: Role }) {
  const invoices = useData<Invoice[]>("/invoices");
  const clients = useData<Client[]>("/clients");
  const { busy, error, run } = useAction();
  const clientName = (id: string) => clients.data?.find((c) => c.id === id)?.name;

  const pay = (id: string) =>
    run(async () => {
      const { url } = await api<{ url: string | null }>(`/invoices/${id}/pay`, "POST");
      if (url) location.assign(url); // Razorpay's page
      else await invoices.reload(); // demo mode
    });

  return (
    <>
      <Heading title="Invoices">
        {role === "CLIENT" ? "Your bills, with GST. A payment can take a minute to appear: refresh the page." : "Bill approved work, or set up monthly billing."}
      </Heading>
      {role !== "CLIENT" && invoices.data && clients.data && (
        <StaffBilling invoices={invoices.data} clients={clients.data} reload={invoices.reload} />
      )}
      <ErrorNote message={error || invoices.error || clients.error} />
      <Table head={["Invoice", "Client", "For", "Amount", "GST", "Total", "Status"]} empty={invoices.data?.length === 0 && "No invoices yet."}>
        {invoices.data?.map((i) => (
          <tr key={i.id}>
            <td>{i.number}<small className="sub">{new Date(i.invoiceDate).toLocaleDateString()}</small></td>
            <td>{clientName(i.clientId)}</td>
            <td>{i.description}</td>
            <td>{rupees(i.amountPaise)}</td>
            <td>{taxText(i)}</td>
            <td><strong>{rupees(i.totalPaise)}</strong></td>
            <td>
              {i.status === "PAID" ? <span className="tag APPROVED">{i.paymentId === "DEMO" ? "Paid (demo)" : "Paid"}</span>
                : role === "CLIENT" ? <button className="primary" disabled={busy} onClick={() => pay(i.id)}>Pay</button>
                  : <span className="tag">Unpaid</span>}
            </td>
          </tr>
        ))}
      </Table>
    </>
  );
}

function StaffBilling({ invoices, clients, reload }: { invoices: Invoice[]; clients: Client[]; reload: () => Promise<void> }) {
  const work = useData<Deliverable[]>("/deliverables");
  const plans = useData<Plan[]>("/plans");
  const { busy, error, run } = useAction();

  const billed = new Set(invoices.map((i) => i.deliverableId));
  const billable = work.data?.filter((d) => d.status === "APPROVED" && !billed.has(d.id)) ?? [];

  const createInvoice = async (e: FormEvent<HTMLFormElement>) => {
    e.preventDefault();
    const form = e.currentTarget;
    const f = new FormData(form);
    const body = { deliverableId: f.get("deliverableId"), amountPaise: toPaise(f.get("amount")), gstRate: Number(f.get("gstRate")) };
    if (await run(() => api("/invoices", "POST", body))) {
      form.reset();
      await reload();
    }
  };

  const createPlan = async (e: FormEvent<HTMLFormElement>) => {
    e.preventDefault();
    const form = e.currentTarget;
    const f = new FormData(form);
    const body = {
      clientId: f.get("clientId"), description: f.get("description"), firstDate: f.get("firstDate"),
      amountPaise: toPaise(f.get("amount")), gstRate: Number(f.get("gstRate")),
    };
    if (await run(() => api("/plans", "POST", body))) {
      form.reset();
      await plans.reload();
    }
  };

  const stop = async (id: string) => {
    if (await run(() => api(`/plans/${id}`, "DELETE"))) await plans.reload();
  };

  return (
    <>
      <form className="card row" aria-label="New invoice" onSubmit={createInvoice}>
        <label>
          Approved work
          <select name="deliverableId" required>
            <option value="">{billable.length ? "Choose…" : "Nothing waiting to be billed"}</option>
            {billable.map((d) => <option key={d.id} value={d.id}>{d.title}</option>)}
          </select>
        </label>
        <Field label="Amount before GST (₹)" name="amount" type="number" min="1" max="10000000" step="0.01" required />
        <RateSelect />
        <button className="primary" disabled={busy}>Create invoice</button>
      </form>

      <details className="card monthly">
        <summary>Monthly billing ({plans.data?.length ?? 0})</summary>
        <form className="row" aria-label="Monthly plan" onSubmit={createPlan}>
          <label>
            Client
            <select name="clientId" required>
              <option value="">Choose…</option>
              {clients.map((c) => <option key={c.id} value={c.id}>{c.name}</option>)}
            </select>
          </label>
          <Field label="Description" name="description" maxLength={160} required />
          <Field label="Monthly amount (₹)" name="amount" type="number" min="1" max="10000000" step="0.01" required />
          <RateSelect />
          <Field label="First invoice date" name="firstDate" type="date" required />
          <button className="primary" disabled={busy}>Start monthly billing</button>
        </form>
        {plans.data?.map((p) => (
          <p key={p.id}>
            {p.description}, {clients.find((c) => c.id === p.clientId)?.name}: {rupees(p.amountPaise)} + GST, next on{" "}
            {new Date(p.nextDate).toLocaleDateString()}{" "}
            <button className="link danger" disabled={busy} onClick={() => stop(p.id)}>Stop</button>
          </p>
        ))}
      </details>
      <ErrorNote message={error || work.error || plans.error} />
    </>
  );
}
