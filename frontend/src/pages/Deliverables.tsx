import { useState, type FormEvent } from "react";
import { api, type Action, type Client, type Deliverable, type HistoryEvent, type Role, type Status } from "../api";
import { ErrorNote, Field, Heading, useAction, useData } from "../components";

const STATUS: Record<Status, string> = {
  DRAFT: "Draft",
  IN_PROGRESS: "In progress",
  SUBMITTED: "Waiting for client",
  CHANGES_REQUESTED: "Changes requested",
  APPROVED: "Approved",
};

export default function Deliverables({ role }: { role: Role }) {
  const staff = role !== "CLIENT";
  const work = useData<Deliverable[]>("/deliverables");
  const clients = useData<Client[]>("/clients");
  const { busy, error, run } = useAction();

  const create = async (e: FormEvent<HTMLFormElement>) => {
    e.preventDefault();
    const form = e.currentTarget;
    const body = Object.fromEntries(new FormData(form));
    if (await run(() => api("/deliverables", "POST", { ...body, dueDate: body.dueDate || null }))) {
      form.reset();
      await work.reload();
    }
  };

  return (
    <>
      <Heading title="Deliverables">
        {staff ? "Listed in the order they can be worked on. Only the client can approve." : "Review what your agency delivers, then approve it or ask for changes."}
      </Heading>
      {staff && (
        <form className="card row" onSubmit={create}>
          <Field label="Title" name="title" required maxLength={160} />
          <label>
            Client
            <select name="clientId" required>
              <option value="">Choose…</option>
              {clients.data?.map((c) => <option key={c.id} value={c.id}>{c.name}</option>)}
            </select>
          </label>
          <Field label="Details" name="description" maxLength={2000} />
          <Field label="Due date" name="dueDate" type="date" />
          <button className="primary" disabled={busy}>Add deliverable</button>
        </form>
      )}
      <ErrorNote message={error || work.error || clients.error} />
      {work.data?.length === 0 && <p className="card empty">No deliverables yet.</p>}
      {work.data?.map((item) => (
        <Item key={item.id} item={item} all={work.data!} staff={staff} reload={work.reload}
          client={clients.data?.find((c) => c.id === item.clientId)?.name} />
      ))}
    </>
  );
}

type ItemProps = { item: Deliverable; all: Deliverable[]; staff: boolean; client?: string; reload: () => Promise<void> };

function Item({ item, all, staff, client, reload }: ItemProps) {
  const { busy, error, run } = useAction();
  const [note, setNote] = useState("");
  const [showHistory, setShowHistory] = useState(false);
  const path = `/deliverables/${item.id}`;

  const act = async (action: Action) => {
    // Send the version on screen: the server refuses if the content changed since.
    if (await run(() => api(`${path}/actions`, "POST", { action, version: item.version, note }))) setNote("");
    await reload();
  };
  const depend = async (needs: string, method: "PUT" | "DELETE") => {
    await run(() => api(`${path}/dependencies/${needs}`, method));
    await reload();
  };

  const draft = staff && item.status === "DRAFT";
  const canSubmit = staff && (item.status === "IN_PROGRESS" || item.status === "CHANGES_REQUESTED");
  const canReview = !staff && item.status === "SUBMITTED";
  const choices = all.filter((o) => o.id !== item.id && o.clientId === item.clientId && !item.dependsOn.includes(o.id));

  return (
    <article className="card item" aria-label={item.title}>
      <div className="item-head">
        <h2>{item.title}</h2>
        <span className={`tag ${item.status}`}>{STATUS[item.status]}</span>
        {item.blocked && <span className="tag blocked">Blocked</span>}
      </div>
      <p className="meta">{client}{item.dueDate && `, due ${new Date(item.dueDate).toLocaleDateString()}`}</p>
      {item.description && <p>{item.description}</p>}
      {item.submission && <p className="note"><strong>Delivered:</strong> {item.submission}</p>}
      {item.feedback && <p className="note feedback"><strong>Client feedback:</strong> {item.feedback}</p>}

      {item.dependsOn.length > 0 && (
        <ul className="needs">
          {item.dependsOn.map((id) => (
            <li key={id}>
              Needs: {all.find((o) => o.id === id)?.title}{" "}
              {draft && <button className="link danger" disabled={busy} onClick={() => depend(id, "DELETE")}>Remove</button>}
            </li>
          ))}
        </ul>
      )}

      {(canSubmit || canReview) && (
        <label>
          {canSubmit ? "What was delivered (text or link)" : "Feedback (required to request changes)"}
          <textarea value={note} onChange={(e) => setNote(e.target.value)} maxLength={2000} rows={2} />
        </label>
      )}

      <div className="actions">
        {draft && <button className="primary" disabled={busy || item.blocked} onClick={() => act("START")}>Start work</button>}
        {draft && choices.length > 0 && (
          <select aria-label={`Add a dependency to ${item.title}`} value="" disabled={busy} onChange={(e) => depend(e.target.value, "PUT")}>
            <option value="">Add a dependency…</option>
            {choices.map((o) => <option key={o.id} value={o.id}>{o.title}</option>)}
          </select>
        )}
        {canSubmit && <button className="primary" disabled={busy || !note.trim()} onClick={() => act("SUBMIT")}>Send for approval</button>}
        {canReview && <button className="primary" disabled={busy} onClick={() => act("APPROVE")}>Approve</button>}
        {canReview && <button className="secondary" disabled={busy || !note.trim()} onClick={() => act("REQUEST_CHANGES")}>Request changes</button>}
        <button className="link" aria-expanded={showHistory} onClick={() => setShowHistory(!showHistory)}>History</button>
      </div>
      <ErrorNote message={error} />
      {showHistory && <History key={item.version} path={`${path}/history`} />}
    </article>
  );
}

function History({ path }: { path: string }) {
  const { data, error } = useData<HistoryEvent[]>(path);
  return (
    <ol className="history">
      <ErrorNote message={error} />
      {data?.map((e, i) => (
        <li key={i}>
          <strong>{STATUS[e.status]}</strong> by {e.actor}, {new Date(e.createdAt).toLocaleString()}
          {e.note && <div>{e.note}</div>}
        </li>
      ))}
    </ol>
  );
}
