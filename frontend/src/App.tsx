import { useCallback, useEffect, useState } from "react";
import { Navigate, NavLink, Route, Routes, useLocation, useNavigate } from "react-router";
import { api, ApiError, type Me, type Role } from "./api";
import { ErrorNote } from "./components";
import Deliverables from "./pages/Deliverables";
import Invoices from "./pages/Invoices";
import Login from "./pages/Login";
import AcceptInvite from "./pages/AcceptInvite";
import { AuditLog, Clients, Team } from "./pages/Admin";
import { ClientPortal, ManagerPortal } from "./pages/Portals";

const PORTAL: Record<Role, { title: string; links: [path: string, label: string][] }> = {
  ADMIN: { title: "Admin portal", links: [["/admin/clients", "Clients"], ["/admin/work", "Deliverables"], ["/admin/invoices", "Invoices"], ["/admin/team", "People"], ["/admin/audit", "Audit log"]] },
  MANAGER: { title: "Account manager portal", links: [["/manager", "My clients"], ["/manager/work", "Deliverables"], ["/manager/invoices", "Invoices"]] },
  CLIENT: { title: "Client portal", links: [["/portal", "My company"], ["/portal/work", "Deliverables"], ["/portal/invoices", "Invoices"]] },
};

export default function App() {
  const [me, setMe] = useState<Me | null>();
  const [error, setError] = useState("");
  const { pathname } = useLocation();
  const navigate = useNavigate();

  const load = useCallback(async () => {
    setError("");
    try {
      setMe(await api<Me>("/auth/me"));
    } catch (e) {
      setMe(null);
      if (!(e instanceof ApiError && e.status === 401)) setError((e as Error).message);
    }
  }, []);

  useEffect(() => {
    void load();
    const ended = () => setMe(null);
    window.addEventListener("session-ended", ended);
    return () => window.removeEventListener("session-ended", ended);
  }, [load]);

  if (pathname === "/invite") return <AcceptInvite />;
  if (me === undefined) return <p className="loading">Loading…</p>;
  if (me === null) return <Login onDone={load} serverError={error} />;

  const { title, links } = PORTAL[me.role];
  const logout = () =>
    api("/auth/logout", "POST").then(() => {
      setMe(null);
      navigate("/"); // the next person must not land on this page
    }, (e: Error) => setError(e.message));

  return (
    <div className="shell">
      <aside>
        <div className="brand">ClientFlow</div>
        <div className="agency">
          <strong>{me.agency}</strong>
          <small>{title}</small>
        </div>
        <nav>
          {links.map(([path, label]) => <NavLink key={path} to={path} end>{label}</NavLink>)}
        </nav>
        <div className="account">
          <span>{me.name}</span>
          <small>{me.email}</small>
          <button onClick={logout}>Log out</button>
        </div>
      </aside>
      <main>
        <ErrorNote message={error} />
        {/* Hiding pages is only for usability. The server and database do the enforcing. */}
        <Routes>
          {me.role === "ADMIN" && (
            <>
              <Route path="/admin/invoices" element={<Invoices role={me.role} />} />
              <Route path="/admin/work" element={<Deliverables role={me.role} />} />
              <Route path="/admin/clients" element={<Clients />} />
              <Route path="/admin/team" element={<Team me={me} />} />
              <Route path="/admin/audit" element={<AuditLog />} />
            </>
          )}
          {me.role === "MANAGER" && (
            <>
              <Route path="/manager" element={<ManagerPortal />} />
              <Route path="/manager/invoices" element={<Invoices role={me.role} />} />
              <Route path="/manager/work" element={<Deliverables role={me.role} />} />
            </>
          )}
          {me.role === "CLIENT" && (
            <>
              <Route path="/portal" element={<ClientPortal agency={me.agency} />} />
              <Route path="/portal/invoices" element={<Invoices role={me.role} />} />
              <Route path="/portal/work" element={<Deliverables role={me.role} />} />
            </>
          )}
          <Route path="*" element={<Navigate to={links[0][0]} replace />} />
        </Routes>
      </main>
    </div>
  );
}
