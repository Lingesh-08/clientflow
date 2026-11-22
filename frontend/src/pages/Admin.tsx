import { useState, type FormEvent } from "react";
import { api, STATES, type AuditEntry, type Client, type Invite, type Me, type Member, type Role } from "../api";
import { ErrorNote, Field, Heading, StateSelect, Table, useAction, useData } from "../components";

export function Clients() {
  const clients = useData<Client[]>("/clients");
  const people = useData<Member[]>("/users");
  const { busy, error, run } = useAction();
  const managers = people.data?.filter((p) => p.role === "MANAGER") ?? [];

  const add = async (e: FormEvent<HTMLFormElement>) => {
    e.preventDefault();
    const form = e.currentTarget;
    const body = Object.fromEntries(new FormData(form));
    if (await run(() => api("/clients", "POST", { ...body, managerId: body.managerId || null }))) {
      form.reset();
      await clients.reload();
    }
  };

  const assign = async (c: Client, managerId: string) => {
    await run(() => api(`/clients/${c.id}`, "PUT", { name: c.name, stateCode: c.stateCode, managerId: managerId || null }));
    await clients.reload();
  };

  const remove = async (c: Client) => {
    if (!confirm(`Delete ${c.name}?`)) return;
    if (await run(() => api(`/clients/${c.id}`, "DELETE"))) await clients.reload();
  };

  return (
    <>
      <Heading title="Clients">Companies your agency works for. Only the assigned manager and the client can see each one.</Heading>
      <form className="card row" onSubmit={add}>
        <Field label="Client name" name="name" required maxLength={120} />
        <StateSelect />
        <label>
          Account manager
          <select name="managerId">
            <option value="">Unassigned</option>
            {managers.filter((m) => m.active).map((m) => <option key={m.id} value={m.id}>{m.name}</option>)}
          </select>
        </label>
        <button className="primary" disabled={busy}>Add client</button>
      </form>
      <ErrorNote message={error || clients.error || people.error} />
      <Table head={["Client", "State", "Account manager", ""]} empty={clients.data?.length === 0 && "No clients yet."}>
        {clients.data?.map((c) => (
          <tr key={c.id}>
            <td>{c.name}</td>
            <td>{STATES[c.stateCode] ?? c.stateCode}</td>
            <td>
              <select aria-label={`Manager for ${c.name}`} value={c.managerId ?? ""} disabled={busy} onChange={(e) => assign(c, e.target.value)}>
                <option value="">Unassigned</option>
                {managers.filter((m) => m.active || m.id === c.managerId).map((m) => (
                  <option key={m.id} value={m.id}>{m.name}{m.active ? "" : " (inactive)"}</option>
                ))}
              </select>
            </td>
            <td><button className="link danger" disabled={busy} onClick={() => remove(c)}>Delete</button></td>
          </tr>
        ))}
      </Table>
    </>
  );
}

const ROLE_NAME: Record<Role, string> = { ADMIN: "Admin", MANAGER: "Account manager", CLIENT: "External client" };

export function Team({ me }: { me: Me }) {
  const people = useData<Member[]>("/users");
  const invites = useData<Invite[]>("/invites");
  const clients = useData<Client[]>("/clients");
  const [role, setRole] = useState<Role>("MANAGER");
  const [link, setLink] = useState<{ id: string; url: string; name: string }>();
  const [copied, setCopied] = useState(false);
  const { busy, error, run } = useAction();

  const invite = async (e: FormEvent<HTMLFormElement>) => {
    e.preventDefault();
    const form = e.currentTarget;
    const body = Object.fromEntries(new FormData(form));
    await run(async () => {
      const made = await api<{ id: string; token: string }>("/invites", "POST", { ...body, role });
      setLink({ id: made.id, url: `${location.origin}/invite#${made.token}`, name: String(body.name) });
      setCopied(false);
      form.reset();
      setRole("MANAGER");
      await invites.reload();
    });
  };

  const revoke = async (i: Invite) => {
    if (await run(() => api(`/invites/${i.id}`, "DELETE"))) {
      if (link?.id === i.id) setLink(undefined);
      await invites.reload();
    }
  };

  const deactivate = async (p: Member) => {
    if (!confirm(`Deactivate ${p.name}? They lose access immediately.`)) return;
    if (await run(() => api(`/users/${p.id}/deactivate`, "POST"))) await people.reload();
  };

  return (
    <>
      <Heading title="People">Your team, and the client users who can sign in to this workspace.</Heading>
      <form className="card row" onSubmit={invite}>
        <Field label="Name" name="name" required maxLength={120} />
        <Field label="Email" name="email" type="email" required />
        <label>
          Role
          <select value={role} onChange={(e) => setRole(e.target.value as Role)}>
            {Object.entries(ROLE_NAME).map(([value, name]) => <option key={value} value={value}>{name}</option>)}
          </select>
        </label>
        {role === "CLIENT" && (
          <label>
            Company
            <select name="clientId" required>
              <option value="">Choose…</option>
              {clients.data?.map((c) => <option key={c.id} value={c.id}>{c.name}</option>)}
            </select>
          </label>
        )}
        <button className="primary" disabled={busy}>Create invite link</button>
      </form>
      <ErrorNote message={error || people.error || clients.error || invites.error} />
      {link && (
        <div className="card share">
          <Field label={`Invite link for ${link.name}`} value={link.url} readOnly onFocus={(e) => e.target.select()} />
          <button className="secondary" onClick={() => run(() => navigator.clipboard.writeText(link.url).then(() => setCopied(true)))}>
            {copied ? "Copied" : "Copy link"}
          </button>
          <p>Send it yourself. It works once, expires in 7 days and is not shown again.</p>
        </div>
      )}
      {!!invites.data?.length && (
        <Table head={["Invited", "Email", "Role", "Expires", ""]}>
          {invites.data.map((i) => (
            <tr key={i.id}>
              <td>{i.name}</td>
              <td>{i.email}</td>
              <td>{ROLE_NAME[i.role]}</td>
              <td>{new Date(i.expiresAt).toLocaleDateString()}</td>
              <td><button className="link danger" disabled={busy} onClick={() => revoke(i)}>Revoke</button></td>
            </tr>
          ))}
        </Table>
      )}
      <Table head={["Name", "Email", "Role", "Company", "Access"]}>
        {people.data?.map((p) => (
          <tr key={p.id}>
            <td>{p.name}</td>
            <td>{p.email}</td>
            <td><span className={`tag ${p.role}`}>{ROLE_NAME[p.role]}</span></td>
            <td>{clients.data?.find((c) => c.id === p.clientId)?.name ?? "—"}</td>
            <td>
              {!p.active ? "Deactivated" : p.id === me.id ? "You" : (
                <button className="link danger" disabled={busy} onClick={() => deactivate(p)}>Deactivate</button>
              )}
            </td>
          </tr>
        ))}
      </Table>
    </>
  );
}

export function AuditLog() {
  const { data, error } = useData<AuditEntry[]>("/audit");
  return (
    <>
      <Heading title="Audit log">The latest 100 changes. The database rejects any edit or delete of these rows.</Heading>
      <ErrorNote message={error} />
      <Table head={["When", "Who", "Action", "Detail"]}>
        {data?.map((a) => (
          <tr key={a.id}>
            <td>{new Date(a.createdAt).toLocaleString()}</td>
            <td>{a.actor}</td>
            <td>{a.action.toLowerCase().replaceAll("_", " ")}</td>
            <td className="detail">{a.detail}</td>
          </tr>
        ))}
      </Table>
    </>
  );
}
