import { useEffect, useState, type FormEvent } from "react";
import { api, type InvitePreview } from "../api";
import { ErrorNote, Field, useAction } from "../components";

export default function AcceptInvite() {
  // The token is after "#", which browsers never send to a server, so it stays out of access logs.
  const [token] = useState(() => location.hash.slice(1));
  const [invite, setInvite] = useState<InvitePreview>();
  const [problem, setProblem] = useState(token ? "" : "This invite link is incomplete.");
  const { busy, error, run } = useAction();

  useEffect(() => {
    if (token) api<InvitePreview>("/auth/invite/preview", "POST", { token }).then(setInvite, (e: Error) => setProblem(e.message));
  }, [token]);

  const submit = (e: FormEvent<HTMLFormElement>) => {
    e.preventDefault();
    const password = new FormData(e.currentTarget).get("password");
    void run(async () => {
      await api("/auth/invite/accept", "POST", { token, password });
      location.replace("/"); // also removes the token from browser history
    });
  };

  return (
    <div className="auth">
      <section className="intro">
        <div className="brand">ClientFlow</div>
        <h1>{invite ? `Join ${invite.agency}` : "Your invitation"}</h1>
      </section>
      <form onSubmit={submit}>
        {invite ? (
          <>
            <h2>Hello, {invite.name}</h2>
            <p>
              You will sign in to workspace <strong>{invite.workspace}</strong> as <strong>{invite.email}</strong>.
            </p>
            <Field label="Choose a password" name="password" type="password" required minLength={10} maxLength={72} autoComplete="new-password" />
            <button className="primary" disabled={busy}>Join workspace</button>
          </>
        ) : !problem && <p>Checking your link…</p>}
        <ErrorNote message={problem || error} />
        {problem && <a href="/">Go to sign in</a>}
      </form>
    </div>
  );
}
