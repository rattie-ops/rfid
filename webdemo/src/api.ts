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

/** Downloads the results CSV of a session (generated in the browser in demo mode). */
export async function downloadResults(id: number) {
  if (!DEMO) { location.href = fileUrl(`/sessions/${id}/results.csv`); return; }
  const { resultsCsv } = await import("./demo");
  const blob = new Blob(["\ufeff" + resultsCsv(id)], { type: "text/csv;charset=utf-8" });
  const a = document.createElement("a");
  a.href = URL.createObjectURL(blob);
  a.download = `conteo_${id}_resultados.csv`;
  a.click();
  URL.revokeObjectURL(a.href);
}

export type Zone = { id: number; code: string; name: string };
export type Site = { id: number; code: string; name: string; type: string; system: string; external_id: string | null; zones: Zone[] };
export type CountSession = {
  id: number; name: string; site_id: number; site: string; site_system: string; status: string;
  created_at: string; closed_at: string | null; posted_at: string | null; created_by: string | null;
  unique_epcs: number; unknown_epcs: number; expected_units: number; progress_pct: number | null;
};
export type Result = {
  id: number; zone: string | null; gtin: string; sku: string | null; style: string | null; color: string | null;
  size: string | null; description: string | null; expected: number; counted: number; variance: number; approved: boolean;
};
export type Product = { gtin: string; sku: string; style: string | null; color: string | null; size: string | null; description: string | null; oracle_item: string | null; retailpro_upc: string | null };
export type DashRow = { site_id: number; site: string; type: string; system: string; open_sessions: number; last_count: string | null; last_accuracy_pct: number | null };
