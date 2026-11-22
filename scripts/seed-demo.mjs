// Fills the LOCAL app with two demo agencies. Run while the backend is up:  node scripts/seed-demo.mjs
// The shared demo password is generated once into backend/.localdb/demo-login.txt (git-ignored).
import { existsSync, readFileSync, writeFileSync } from "node:fs";
import { randomBytes } from "node:crypto";

const API = "http://127.0.0.1:8090/api"; // deliberately not configurable: never seeds a real server
const file = new URL("../backend/.localdb/demo-login.txt", import.meta.url);
if (!existsSync(file)) writeFileSync(file, `demo-${randomBytes(6).toString("hex")}\n`);
const password = readFileSync(file, "utf8").trim();

async function post(path, body, cookie) {
  const res = await fetch(API + path, {
    method: "POST",
    headers: { "Content-Type": "application/json", "X-ClientFlow": "1", ...(cookie && { Cookie: cookie }) },
    body: JSON.stringify(body),
  });
  const text = await res.text();
  return { status: res.status, body: text ? JSON.parse(text) : null, cookie: res.headers.get("set-cookie")?.split(";")[0] };
}

const ok = (res) => {
  if (res.status >= 300) throw new Error(`${res.status} ${JSON.stringify(res.body)}`);
  return res.body;
};

const agencies = [
  { workspace: "north-studio", agencyName: "North Studio", stateCode: "33", clients: [["Kaveri Textiles", "33"], ["Deccan Foods", "29"]] },
  { workspace: "south-labs", agencyName: "South Labs", stateCode: "27", clients: [["Konkan Travels", "27"], ["Sabarmati Retail", "24"]] },
];

for (const { clients, ...agency } of agencies) {
  const { workspace } = agency;
  const reg = await post("/auth/register", { ...agency, name: "Demo Admin", email: "admin@example.com", password });
  if (reg.status === 409) {
    console.log(`${workspace}: already exists`);
    continue;
  }
  ok(reg);
  const join = async (name, email, role, clientId) => {
    const { token } = ok(await post("/invites", { name, email, role, clientId }, reg.cookie));
    const accepted = await post("/auth/invite/accept", { token, password });
    ok(accepted);
    return accepted.cookie;
  };
  const managerCookie = await join("Demo Manager", "manager@example.com", "MANAGER");
  const manager = await (await fetch(`${API}/auth/me`, { headers: { Cookie: managerCookie } })).json();
  const [first, second] = clients;
  const mine = ok(await post("/clients", { name: first[0], stateCode: first[1], managerId: manager.id }, reg.cookie));
  ok(await post("/clients", { name: second[0], stateCode: second[1] }, reg.cookie));
  await join("Demo Client", "client@example.com", "CLIENT", mine.id);
  const work = ok(await post("/deliverables", { clientId: mine.id, title: "Brand guidelines" }, managerCookie));
  ok(await post(`/deliverables/${work.id}/actions`, { action: "START", version: 0 }, managerCookie));
  ok(await post(`/deliverables/${work.id}/actions`, { action: "SUBMIT", version: 1, note: "First version, ready for review" }, managerCookie));
  console.log(`${workspace}: created`);
}

console.log("Logins: admin@example.com, manager@example.com, client@example.com");
console.log("Password: see backend/.localdb/demo-login.txt");
