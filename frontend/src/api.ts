export type Role = "ADMIN" | "MANAGER" | "CLIENT";
export type Me = { id: string; name: string; email: string; role: Role; agency: string; workspace: string };
export type Client = { id: string; name: string; stateCode: string; managerId: string | null };
export type Member = { id: string; name: string; email: string; role: Role; clientId: string | null; active: boolean };
export type AuditEntry = { id: number; actor: string; action: string; detail: string; createdAt: string };

export class ApiError extends Error {
  status: number;

  constructor(status: number, message: string) {
    super(message);
    this.status = status;
  }
}

export type Status = "DRAFT" | "IN_PROGRESS" | "SUBMITTED" | "CHANGES_REQUESTED" | "APPROVED";
export type Action = "START" | "SUBMIT" | "APPROVE" | "REQUEST_CHANGES";
export type Deliverable = {
  id: string; clientId: string; title: string; description: string; dueDate: string | null; status: Status;
  submission: string | null; feedback: string | null; version: number; dependsOn: string[]; blocked: boolean;
};
export type HistoryEvent = { status: Status; actor: string; note: string | null; createdAt: string };
export type Invite = { id: string; name: string; email: string; role: Role; expiresAt: string };
export type InvitePreview = { email: string; name: string; role: Role; agency: string; workspace: string };

export type Invoice = {
  id: string; number: string; clientId: string; deliverableId: string | null; description: string; invoiceDate: string;
  amountPaise: number; gstRate: number; cgstPaise: number; sgstPaise: number; igstPaise: number; totalPaise: number;
  status: "UNPAID" | "PAID"; paymentId: string | null;
};
export type Plan = { id: string; clientId: string; description: string; amountPaise: number; nextDate: string };

/** The session is an HttpOnly cookie: this code never sees or stores a token. */
export async function api<T = void>(path: string, method = "GET", body?: unknown): Promise<T> {
  const res = await fetch(`/api${path}`, {
    method,
    headers: { "Content-Type": "application/json", "X-ClientFlow": "1" }, // custom header = CSRF defence
    body: body === undefined ? undefined : JSON.stringify(body),
  }).catch(() => {
    throw new ApiError(0, "Cannot reach the server.");
  });
  const text = await res.text();
  let data: unknown;
  try {
    data = text ? JSON.parse(text) : undefined;
  } catch {
    data = undefined;
  }
  if (!res.ok) {
    if (res.status === 401 && !path.startsWith("/auth/")) window.dispatchEvent(new Event("session-ended"));
    const detail = (data as { detail?: string } | undefined)?.detail;
    throw new ApiError(res.status, detail ?? (res.status >= 500 ? "Server error. Is the backend running?" : `Request failed (${res.status})`));
  }
  return data as T;
}

export const STATES: Record<string, string> = {
  "01": "Jammu and Kashmir", "02": "Himachal Pradesh", "03": "Punjab", "04": "Chandigarh", "05": "Uttarakhand",
  "06": "Haryana", "07": "Delhi", "08": "Rajasthan", "09": "Uttar Pradesh", "10": "Bihar", "11": "Sikkim",
  "12": "Arunachal Pradesh", "13": "Nagaland", "14": "Manipur", "15": "Mizoram", "16": "Tripura", "17": "Meghalaya",
  "18": "Assam", "19": "West Bengal", "20": "Jharkhand", "21": "Odisha", "22": "Chhattisgarh", "23": "Madhya Pradesh",
  "24": "Gujarat", "26": "Dadra & Nagar Haveli and Daman & Diu", "27": "Maharashtra", "29": "Karnataka", "30": "Goa",
  "31": "Lakshadweep", "32": "Kerala", "33": "Tamil Nadu", "34": "Puducherry", "35": "Andaman & Nicobar Islands",
  "36": "Telangana", "37": "Andhra Pradesh", "38": "Ladakh", "97": "Other Territory",
};
