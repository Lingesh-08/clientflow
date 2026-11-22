import { useState, type FormEvent } from "react";
import { api } from "../api";
import { ErrorNote, Field, StateSelect, useAction } from "../components";

export default function Login({ onDone, serverError }: { onDone: () => Promise<void>; serverError: string }) {
  const [register, setRegister] = useState(false);
  const { busy, error, run } = useAction();

  const submit = (e: FormEvent<HTMLFormElement>) => {
    e.preventDefault();
    const body = Object.fromEntries(new FormData(e.currentTarget));
    void run(async () => {
      await api(register ? "/auth/register" : "/auth/login", "POST", body);
      await onDone();
    });
  };

  return (
    <div className="auth">
      <section className="intro">
        <div className="brand">ClientFlow</div>
        <h1>One place for your agency, your team and every client.</h1>
        <p>Each agency has its own workspace, and each client sees only their own company.</p>
      </section>
      <form key={String(register)} onSubmit={submit}>
        <h2>{register ? "Create your agency" : "Sign in"}</h2>
        {register && <Field label="Agency name" name="agencyName" required maxLength={120} />}
        <Field label="Workspace" name="workspace" required placeholder="acme-studio" autoCapitalize="none" />
        {register && (
          <>
            <StateSelect />
            <Field label="Your name" name="name" required maxLength={120} />
          </>
        )}
        <Field label="Email" name="email" type="email" required autoComplete="email" />
        <Field label="Password" name="password" type="password" required minLength={register ? 10 : undefined}
          maxLength={72} autoComplete={register ? "new-password" : "current-password"} />
        <ErrorNote message={error || serverError} />
        <button className="primary" disabled={busy}>{register ? "Create workspace" : "Sign in"}</button>
        <button type="button" className="link" onClick={() => setRegister(!register)}>
          {register ? "I already have a workspace" : "Create a new agency"}
        </button>
      </form>
    </div>
  );
}
