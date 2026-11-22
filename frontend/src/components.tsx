import { useCallback, useEffect, useState, type InputHTMLAttributes, type ReactNode } from "react";
import { api, STATES } from "./api";

export function useData<T>(path: string) {
  const [data, setData] = useState<T>();
  const [error, setError] = useState("");
  const reload = useCallback(() =>
      api<T>(path).then((value) => {
        setData(value);
        setError(""); // a successful reload clears an old error
      }, (e: Error) => setError(e.message)), [path]);
  useEffect(() => void reload(), [reload]);
  return { data, error, reload };
}

/** Runs one write at a time and keeps its error. */
export function useAction() {
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");
  const run = async (work: () => Promise<unknown>) => {
    setBusy(true);
    setError("");
    try {
      await work();
      return true;
    } catch (e) {
      setError((e as Error).message);
      return false;
    } finally {
      setBusy(false);
    }
  };
  return { busy, error, run };
}

export const ErrorNote = ({ message }: { message?: string }) =>
  message ? <p className="error" role="alert">{message}</p> : null;

export const Field = ({ label, ...input }: { label: string } & InputHTMLAttributes<HTMLInputElement>) => (
  <label>{label}<input {...input} /></label>
);

export const StateSelect = () => (
  <label>
    State
    <select name="stateCode" defaultValue="33">
      {Object.entries(STATES).sort((a, b) => a[1].localeCompare(b[1])).map(([code, name]) => (
        <option key={code} value={code}>{name} ({code})</option>
      ))}
    </select>
  </label>
);

export const Heading = ({ title, children }: { title: string; children: ReactNode }) => (
  <header>
    <h1>{title}</h1>
    <p>{children}</p>
  </header>
);

export function Table({ head, children, empty }: { head: string[]; children: ReactNode; empty?: string | false }) {
  return (
    <div className="card table">
      <table>
        <thead><tr>{head.map((h) => <th key={h}>{h}</th>)}</tr></thead>
        <tbody>{children}</tbody>
      </table>
      {empty && <p className="empty">{empty}</p>}
    </div>
  );
}
