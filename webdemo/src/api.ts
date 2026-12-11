// Thin client for the FastAPI backend. Set VITE_API_KEY if the backend has API_KEY configured.
const BASE = (import.meta.env.VITE_API_URL ?? "") + "/api";
const KEY = import.meta.env.VITE_API_KEY as string | undefined;

/** Built with VITE_DEMO=true (GitHub Pages): no server, data lives in the browser. */
export const DEMO = import.meta.env.VITE_DEMO === "true";

async function req<T>(path: string, init: RequestInit = {}): Promise<T> {
  if (DEMO) {
    const { demoRequest } = await import("./demo");
    const body = init.body instanceof FormData ? init.body.get("file") : init.body ? JSON.parse(String(init.body)) : undefined;
    return (await demoRequest(init.method ?? "GET", path, body)) as T;
  }
  const headers: Record<string, string> = { ...(init.headers as Record<string, string>) };
  if (KEY) headers["X-API-Key"] = KEY;
  if (init.body && !(init.body instanceof FormData)) headers["Content-Type"] = "application/json";
  const r = await fetch(BASE + path, { ...init, headers });
  if (!r.ok) {
    let msg = r.statusText;
    try {
      msg = (await r.json()).detail ?? msg;
    } catch { /* not json */ }
    throw new Error(`${r.status}: ${typeof msg === "string" ? msg : JSON.stringify(msg)}`);
  }
  return r.json();
}

export const get = <T>(p: string) => req<T>(p);
export const post = <T>(p: string, body?: unknown) =>
  req<T>(p, { method: "POST", body: body === undefined ? undefined : JSON.stringify(body) });
export const upload = <T>(p: string, file: File) => {
  const fd = new FormData();
  fd.append("file", file);
  return req<T>(p, { method: "POST", body: fd });
};
export const fileUrl = (p: string) => BASE + p;

/** Downloads a file from the API (sends the API key, which a plain link cannot). */
export async function download(p: string, fallbackName: string) {
  if (DEMO) {
    // Demo: the file is generated in the browser.
    const { demoFile } = await import("./demo");
    const f = demoFile(p, fallbackName);
    const a = document.createElement("a");
    a.href = URL.createObjectURL(f.blob);
    a.download = f.name;
    document.body.appendChild(a);
    a.click();
    a.remove();
    return;
  }
  const headers: Record<string, string> = {};
  if (KEY) headers["X-API-Key"] = KEY;
  const r = await fetch(BASE + p, { headers });
  if (!r.ok) throw new Error(`${r.status}: ${r.statusText}`);
  const name = /filename="([^"]+)"/.exec(r.headers.get("Content-Disposition") ?? "")?.[1] ?? fallbackName;
  const url = URL.createObjectURL(await r.blob());
  const a = document.createElement("a");
  a.href = url;
  a.download = name;
  document.body.appendChild(a);
  a.click();
  a.remove();
  setTimeout(() => URL.revokeObjectURL(url), 1000);
}

export const patch = <T>(p: string, body: unknown) => req<T>(p, { method: "PATCH", body: JSON.stringify(body) });

export type Zone = { id: number; code: string; name: string };
export type Site = {
  id: number; code: string; name: string; type: string; system: string; external_id: string | null;
  country: string | null; brand: string | null; zones: Zone[];
};
export type CountSession = {
  id: number; name: string; site_id: number; site: string; site_system: string; status: string;
  created_at: string; closed_at: string | null; posted_at: string | null; created_by: string | null;
  unique_epcs: number; unknown_epcs: number; expected_units: number; progress_pct: number | null;
};
export type Result = {
  id: number; zone: string | null; gtin: string; sku: string | null; style: string | null; color: string | null;
  size: string | null; description: string | null; expected: number; counted: number; variance: number; approved: boolean;
};
export type Product = { gtin: string; sku: string; style: string | null; color: string | null; size: string | null; description: string | null; oracle_item: string | null; retailpro_upc: string | null; category: string | null };
export type HistoryRow = {
  site_id: number; country: string; brand: string; store: string; store_code: string;
  count_id: number | null; count_name: string | null; count_date: string | null;
  expected: number | null; counted: number | null; variance_pct: number | null;
  days_since: number | null; is_latest: boolean; overdue: boolean;
};
export type DashRow = { site_id: number; site: string; type: string; system: string; open_sessions: number; last_count: string | null; last_accuracy_pct: number | null };
export type LabelTemplateRow = { id: string; layout: string; size: string; type: string; version: number; edited: boolean; by: string; at: string | null };
export type LabelTemplateVersion = { v: number; zpl: string; by: string; at: string | null; note: string };
export type LabelTemplate = LabelTemplateRow & { zpl: string; versions: LabelTemplateVersion[] };
