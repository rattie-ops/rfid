// In-browser demo backend (no server). Used when the app is built with VITE_DEMO=true (GitHub Pages).
// Implements the same /api routes as backend/app/main.py with data kept in localStorage.
import { decodeSgtin96, encodeSgtin96, normalizeGtin } from "./sgtin";
import { FACTORY_TEMPLATES } from "./labelTemplates";
import { countDetail, reportData } from "./reportData";

type Site = { id: number; code: string; name: string; type: string; system: string; external_id: string | null; country: string | null; brand: string | null };
type Zone = { id: number; site_id: number; code: string; name: string };
type Product = { gtin: string; sku: string; style: string | null; color: string | null; size: string | null; description: string | null; oracle_item: string | null; retailpro_upc: string | null; category: string | null };
type Stock = { site_id: number; gtin: string; qty: number };
type Sess = { id: number; site_id: number; name: string; zone_ids: number[]; status: string; created_by: string | null; created_at: string; closed_at: string | null; posted_at: string | null };
type Expected = { session_id: number; zone_id: number | null; gtin: string; qty: number };
type Read = { session_id: number; epc: string; gtin: string | null; zone_id: number | null };
type Result = { id: number; session_id: number; zone_id: number | null; gtin: string; expected: number; counted: number; variance: number; approved: boolean };
type TplVersion = { v: number; zpl: string; by: string; at: string | null; note: string };
type DB = { seq: number; sites: Site[]; zones: Zone[]; products: Product[]; sessions: Sess[]; expected: Expected[]; reads: Read[]; results: Result[]; stock: Stock[]; templates?: Record<string, TplVersion[]> };

const KEY = "asw-rfid-demo-v4";   // v4: diseños de etiqueta sin ^LS0
const PREFIX = "7501234";
let db: DB;

const now = () => new Date().toISOString();
const err = (code: number, msg: string) => new Error(`${code}: ${msg}`);
const nextId = () => ++db.seq;

function seed(): DB {
  db = { seq: 0, sites: [], zones: [], products: [], sessions: [], expected: [], reads: [], results: [], stock: [] };
  const site = (code: string, name: string, type: string, system: string, ext: string | null, country: string, brand: string | null): Site =>
    ({ id: nextId(), code, name, type, system, external_id: ext, country, brand });
  const store = site("T001", "Tienda Albrook", "store", "retail_pro", "1", "Panamá", "Tommy Hilfiger");
  const wh = site("B01", "Bodega principal", "warehouse", "oracle_wms", "PTY01", "Panamá", null);
  const multi = site("T002", "Tienda Multiplaza", "store", "retail_pro", "2", "Panamá", "Calvin Klein");
  const cost = site("T101", "Tienda Costanera", "store", "csv", null, "Chile", "Tommy Hilfiger");
  const arauco = site("T102", "Tienda Parque Arauco", "store", "csv", null, "Chile", "Calvin Klein");
  db.sites.push(store, wh, multi, cost, arauco);
  for (const [s, c, n] of [[store, "PISO", "Piso de venta"], [store, "BODEGA", "Bodega de tienda"], [wh, "A-01-01", "Pasillo A rack 01 nivel 01"], [wh, "A-01-02", "Pasillo A rack 01 nivel 02"]] as [Site, string, string][])
    db.zones.push({ id: nextId(), site_id: s.id, code: c, name: n });
  const styles: [string, string, string[], string[], string][] = [
    ["TSH-100", "Camiseta básica", ["Blanco", "Negro"], ["S", "M", "L"], "Camisetas"],
    ["JNS-200", "Jean slim", ["Índigo"], ["28", "30", "32", "34"], "Jeans"],
    ["SNK-300", "Tenis running", ["Gris"], ["39", "40", "41", "42", "43"], "Calzado"],
    ["HOD-400", "Sudadera", ["Azul marino"], ["S", "M", "L", "XL"], "Sudaderas"],
  ];
  let ref = 100;
  for (const [style, desc, colors, sizes, category] of styles)
    for (const color of colors)
      for (const size of sizes) {
        ref++;
        const body = "0" + PREFIX + String(ref).padStart(5, "0");
        const gtin = normalizeGtin(body + check(body))!;
        db.products.push({ gtin, sku: `${style}-${color.normalize("NFD").replace(/[\u0300-\u036f]/g, "").slice(0, 3).toUpperCase()}-${size}`, style, color, size, description: desc, oracle_item: `${style}${size}`, retailpro_upc: gtin.slice(1), category });
      }
  // A finished count with results, and an open one with expected stock.
  const rnd = mulberry(7);
  const s1: Sess = { id: nextId(), site_id: store.id, name: "Conteo completo tienda Albrook", zone_ids: [], status: "open", created_by: "demo", created_at: now(), closed_at: null, posted_at: null };
  db.sessions.push(s1);
  for (const p of db.products) db.expected.push({ session_id: s1.id, zone_id: null, gtin: p.gtin, qty: 3 + Math.floor(rnd() * 13) });
  simulateReads(s1.id, 0.8);
  close(s1);
  backdate(s1, 2);
  // Finished counts of other days, for "Historial de conteos" (one store overdue, one never counted).
  for (const [st, name, days, share] of [[store, "Conteo mensual Albrook", 33, 0.9], [multi, "Conteo Multiplaza", 12, 0.85],
    [cost, "Conteo Costanera", 4, 0.95], [cost, "Conteo Costanera (anterior)", 18, 0.8]] as [Site, string, number, number][]) {
    const s: Sess = { id: nextId(), site_id: st.id, name, zone_ids: [], status: "open", created_by: "demo", created_at: now(), closed_at: null, posted_at: null };
    db.sessions.push(s);
    for (const p of db.products) db.expected.push({ session_id: s.id, zone_id: null, gtin: p.gtin, qty: 2 + Math.floor(rnd() * 8) });
    simulateReads(s.id, share);
    close(s);
    backdate(s, days);
    if (days > 15) s.status = "approved";
  }
  const s2: Sess = { id: nextId(), site_id: store.id, name: "Recuento piso de venta", zone_ids: [], status: "open", created_by: "demo", created_at: now(), closed_at: null, posted_at: null };
  db.sessions.push(s2);
  for (const p of db.products) db.expected.push({ session_id: s2.id, zone_id: null, gtin: p.gtin, qty: 2 + Math.floor(rnd() * 6) });
  save();
  return db;
}

function backdate(s: Sess, days: number) {
  const t = new Date(Date.now() - days * 86400000 - 3600000).toISOString();
  s.created_at = t; s.closed_at = t;
}

function check(body13: string) {
  let sum = 0;
  for (let i = 0; i < body13.length; i++) { const d = Number(body13[body13.length - 1 - i]); sum += i % 2 === 0 ? d * 3 : d; }
  return String((10 - (sum % 10)) % 10);
}

function mulberry(a: number) {
  return () => { a |= 0; a = (a + 0x6d2b79f5) | 0; let t = Math.imul(a ^ (a >>> 15), 1 | a); t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t; return ((t ^ (t >>> 14)) >>> 0) / 4294967296; };
}

function load() {
  try {
    const raw = localStorage.getItem(KEY);
    if (raw) { db = JSON.parse(raw); db.stock ??= []; return; }
    localStorage.removeItem("asw-rfid-demo-v1"); localStorage.removeItem("asw-rfid-demo-v2"); localStorage.removeItem("asw-rfid-demo-v3");   // old demo data
  } catch { /* ignore */ }
  seed();
}
function save() { try { localStorage.setItem(KEY, JSON.stringify(db)); } catch { /* storage full or blocked */ } }
export function resetDemo() { try { localStorage.removeItem(KEY); } catch { /* ignore */ } seed(); }

// ---------------------------------------------------------------- domain helpers
function resolveGtin(code: string): string | null {
  const g = normalizeGtin(code);
  if (g && db.products.some((p) => p.gtin === g)) return g;
  const p = db.products.find((p) => p.sku === code || p.oracle_item === code || p.retailpro_upc === code);
  return p ? p.gtin : null;
}

function addReads(sid: number, epcs: string[], zoneId: number | null) {
  const have = new Set(db.reads.filter((r) => r.session_id === sid).map((r) => r.epc));
  let added = 0;
  for (const raw of epcs) {
    const epc = raw.trim().toUpperCase();
    if (!epc || have.has(epc)) continue;
    have.add(epc);
    db.reads.push({ session_id: sid, epc, gtin: decodeSgtin96(epc)?.gtin14 ?? null, zone_id: zoneId });
    added++;
  }
  return { added, total: have.size };
}

/** Fakes a handheld sweep: reads ~share of expected units, a few extras and one non-GS1 tag. */
function simulateReads(sid: number, share: number) {
  const rnd = mulberry(Date.now() & 0xffff);
  const exp = db.expected.filter((e) => e.session_id === sid);
  const pool = exp.length ? exp : db.products.slice(0, 8).map((p) => ({ gtin: p.gtin, qty: 5 }));
  const epcs: string[] = [];
  for (const e of pool) {
    let n = e.qty;
    if (rnd() > share) n -= 1 + Math.floor(rnd() * 2);   // some units not found
    if (rnd() < 0.1) n += 1;                               // a few unexpected extras
    for (let s = 1; s <= Math.max(0, n); s++) epcs.push(encodeSgtin96(e.gtin, PREFIX.length, s));
  }
  if (rnd() < 0.7) epcs.push("E28011700000020A1B2C3D" + Math.floor(rnd() * 256).toString(16).toUpperCase().padStart(2, "0"));
  return addReads(sid, epcs, null);
}

function close(s: Sess) {
  const exp = db.expected.filter((e) => e.session_id === s.id);
  const reads = db.reads.filter((r) => r.session_id === s.id);
  const byZone = exp.length > 0 && exp.every((e) => e.zone_id != null);
  const key = (z: number | null, g: string) => `${byZone ? z : ""}|${g}`;
  const E = new Map<string, number>(), C = new Map<string, number>();
  for (const e of exp) E.set(key(e.zone_id, e.gtin), (E.get(key(e.zone_id, e.gtin)) ?? 0) + e.qty);
  let unknown = 0;
  for (const r of reads) { if (!r.gtin) { unknown++; continue; } C.set(key(r.zone_id, r.gtin), (C.get(key(r.zone_id, r.gtin)) ?? 0) + 1); }
  db.results = db.results.filter((r) => r.session_id !== s.id);
  const t = { expected: 0, counted: 0, over: 0, under: 0, matched_lines: 0, lines: 0, unknown_epcs: unknown, by_zone: byZone, accuracy_pct: null as number | null };
  let found = 0;
  for (const k of new Set([...E.keys(), ...C.keys()])) {
    const [z, g] = k.split("|");
    const e = E.get(k) ?? 0, c = C.get(k) ?? 0;
    db.results.push({ id: nextId(), session_id: s.id, zone_id: z ? Number(z) : null, gtin: g, expected: e, counted: c, variance: c - e, approved: false });
    t.expected += e; t.counted += c; t.lines++;
    if (c > e) t.over += c - e; else if (c < e) t.under += e - c; else t.matched_lines++;
    found += Math.min(e, c);
  }
  t.accuracy_pct = t.expected ? Math.round((10000 * found) / t.expected) / 100 : null;
  s.status = "closed"; s.closed_at = now();
  return t;
}

function summary(s: Sess) {
  const reads = db.reads.filter((r) => r.session_id === s.id);
  const unknown = reads.filter((r) => !r.gtin).length;
  const expected = db.expected.filter((e) => e.session_id === s.id).reduce((a, e) => a + e.qty, 0);
  const site = db.sites.find((x) => x.id === s.site_id)!;
  return { ...s, site: site.name, site_system: site.system, unique_epcs: reads.length, unknown_epcs: unknown, expected_units: expected,
    progress_pct: expected ? Math.round((1000 * (reads.length - unknown)) / expected) / 10 : null };
}

function resultRows(sid: number, onlyVar: boolean) {
  return db.results.filter((r) => r.session_id === sid && (!onlyVar || r.variance !== 0))
    .sort((a, b) => a.variance - b.variance)
    .map((r) => {
      const p = db.products.find((p) => p.gtin === r.gtin);
      const z = db.zones.find((z) => z.id === r.zone_id);
      return { id: r.id, zone: z?.code ?? null, gtin: r.gtin, sku: p?.sku ?? null, style: p?.style ?? null, color: p?.color ?? null, size: p?.size ?? null,
        description: p?.description ?? "(no está en el maestro)", expected: r.expected, counted: r.counted, variance: r.variance, approved: r.approved };
    });
}

export function resultsCsv(sid: number): string {
  const rows = resultRows(sid, false);
  const head = "zona,gtin,sku,estilo,color,talla,descripcion,esperado,contado,diferencia";
  return [head, ...rows.map((r) => [r.zone ?? "", r.gtin, r.sku ?? "", r.style ?? "", r.color ?? "", r.size ?? "", r.description ?? "", r.expected, r.counted, r.variance]
    .map((v) => (/[",\n]/.test(String(v)) ? `"${String(v).replace(/"/g, '""')}"` : String(v))).join(","))].join("\r\n");
}

async function parseCsv(f: File): Promise<Record<string, string>[]> {
  const text = (await f.text()).replace(/^﻿/, "");
  const lines = text.split(/\r?\n/).filter((l) => l.trim());
  if (!lines.length) return [];
  const delim = (lines[0].match(/;/g)?.length ?? 0) > (lines[0].match(/,/g)?.length ?? 0) ? ";" : ",";
  const head = lines[0].split(delim).map((h) => h.trim().toLowerCase());
  return lines.slice(1).map((l) => { const c = l.split(delim); return Object.fromEntries(head.map((h, i) => [h, (c[i] ?? "").trim()])); });
}

// ---------------------------------------------------------------- router
export async function demoRequest(method: string, path: string, body: unknown): Promise<unknown> {
  if (!db) load();
  const [p, qs] = path.split("?");
  const q = new URLSearchParams(qs ?? "");
  const seg = p.split("/").filter(Boolean);
  const getSession = (id: string) => { const s = db.sessions.find((x) => x.id === Number(id)); if (!s) throw err(404, "Sesión no encontrada"); return s; };
  const out = route();
  save();
  return out;

  function route(): unknown | Promise<unknown> {
    if (method === "GET" && p === "/dashboard") {
      return db.sites.map((site) => {
        const last = db.sessions.filter((s) => s.site_id === site.id && ["closed", "approved", "posted"].includes(s.status)).sort((a, b) => (b.closed_at ?? "").localeCompare(a.closed_at ?? ""))[0];
        let acc: number | null = null;
        if (last) { const r = db.results.filter((x) => x.session_id === last.id); const e = r.reduce((a, x) => a + x.expected, 0); acc = e ? Math.round((1000 * r.reduce((a, x) => a + Math.min(x.expected, x.counted), 0)) / e) / 10 : null; }
        return { site_id: site.id, site: site.name, type: site.type, system: site.system, open_sessions: db.sessions.filter((s) => s.site_id === site.id && ["open", "counting"].includes(s.status)).length, last_count: last?.closed_at ?? null, last_accuracy_pct: acc };
      });
    }
    if (p === "/sites" && method === "GET") return db.sites.map((s) => ({ ...s, zones: db.zones.filter((z) => z.site_id === s.id) }));
    if (p === "/sites" && method === "POST") { const b = body as Site; const s = { ...b, country: b.country ?? null, brand: b.brand ?? null, id: nextId() }; db.sites.push(s); return { id: s.id }; }
    if (seg[0] === "sites" && seg.length === 2 && method === "PATCH") {
      const s = db.sites.find((x) => x.id === Number(seg[1])); if (!s) throw err(404, "Sitio no encontrado");
      const b = body as Partial<Site>;
      if ("country" in b) s.country = b.country?.trim() || null;
      if ("brand" in b) s.brand = b.brand?.trim() || null;
      return { ...s, zones: db.zones.filter((z) => z.site_id === s.id) };
    }
    if (seg[0] === "sites" && seg[2] === "stock" && seg[3] === "import") return (async () => {
      const sid = Number(seg[1]); const rows = await parseCsv(body as File);
      const totals = new Map<string, number>(); const unmatched: string[] = [];
      for (const r of rows) {
        const item = r.item || r.gtin || r.upc || r.ean || r.sku; if (!item) continue;
        const g = resolveGtin(item); if (!g) { unmatched.push(item); continue; }
        totals.set(g, (totals.get(g) ?? 0) + Math.trunc(Number(r.qty || r.cantidad || 0)));
      }
      db.stock = db.stock.filter((x) => x.site_id !== sid);
      for (const [gtin, qty] of totals) db.stock.push({ site_id: sid, gtin, qty });
      save();
      return { lines: totals.size, units: [...totals.values()].reduce((a, b) => a + b, 0), unmatched_items: [...new Set(unmatched)].slice(0, 100), unmatched_count: unmatched.length };
    })();
    if (p === "/reports/count-history" && method === "GET") return countHistory(q);
    if (p === "/reports/weekly" && method === "GET") return reportData();
    if (seg[0] === "reports" && seg[1] === "count" && seg[3] === "detail" && method === "GET") return countDetail(Number(seg[2]));
    if (seg[0] === "label-templates") return labelTemplates(method, seg, body);
    if (seg[0] === "sites" && seg[2] === "zones" && method === "POST") { const b = body as Zone; const z = { id: nextId(), site_id: Number(seg[1]), code: b.code, name: b.name }; db.zones.push(z); return { id: z.id }; }
    if (p === "/products" && method === "GET") {
      const s = (q.get("q") ?? "").toLowerCase();
      return db.products.filter((x) => !s || `${x.sku} ${x.gtin} ${x.description}`.toLowerCase().includes(s)).slice(0, 200);
    }
    if (p === "/products/import") return (async () => {
      const rows = await parseCsv(body as File); let ok = 0; const errors: string[] = [];
      rows.forEach((r, i) => {
        const g = normalizeGtin(r.gtin ?? ""); if (!g) { errors.push(`línea ${i + 2}: GTIN inválido ${r.gtin}`); return; }
        db.products = db.products.filter((x) => x.gtin !== g);
        db.products.push({ gtin: g, sku: r.sku || g, style: r.style || null, color: r.color || null, size: r.size || null, description: r.description || null, oracle_item: r.oracle_item || null, retailpro_upc: r.retailpro_upc || null, category: r.category || r.categoria || null });
        ok++;
      });
      save(); return { imported: ok, errors };
    })();
    if (seg[0] === "epc") {
      const d = decodeSgtin96(seg[1] ?? ""); const prod = d ? db.products.find((x) => x.gtin === d.gtin14) : undefined;
      return d ? { scheme: "sgtin-96", uri: d.uri, gtin: d.gtin14, serial: d.serial, product: prod ? { sku: prod.sku, color: prod.color, size: prod.size, description: prod.description } : null }
               : { scheme: "desconocido", gtin: null, error: "No es SGTIN-96" };
    }
    if (p === "/sessions" && method === "GET") {
      const st = q.get("status")?.split(",");
      return db.sessions.filter((s) => !st || st.includes(s.status)).sort((a, b) => b.id - a.id).map(summary);
    }
    if (p === "/sessions" && method === "POST") {
      const b = body as Sess; const s: Sess = { id: nextId(), site_id: b.site_id, name: b.name, zone_ids: b.zone_ids ?? [], status: "open", created_by: "web", created_at: now(), closed_at: null, posted_at: null };
      db.sessions.push(s); return { id: s.id };
    }
    if (seg[0] === "sessions" && seg.length === 2) return summary(getSession(seg[1]));
    if (seg[0] === "sessions") {
      const s = getSession(seg[1]); const action = seg.slice(2).join("/");
      switch (action) {
        case "expected/import": return (async () => {
          const rows = await parseCsv(body as File);
          db.expected = db.expected.filter((e) => e.session_id !== s.id);
          let lines = 0; const unmatched: string[] = [];
          for (const r of rows) {
            const item = r.item || r.gtin || r.upc || r.sku; if (!item) continue;
            const g = resolveGtin(item); if (!g) { unmatched.push(item); continue; }
            const z = r.zone ? db.zones.find((x) => x.site_id === s.site_id && x.code === r.zone) : undefined;
            db.expected.push({ session_id: s.id, zone_id: z?.id ?? null, gtin: g, qty: Number(r.qty) || 0 }); lines++;
          }
          save(); return { lines, unmatched_items: unmatched.slice(0, 100), unmatched_count: unmatched.length };
        })();
        case "expected/pull": throw err(502, "En la demo no hay conexión a Oracle WMS / Retail Pro. Importe un CSV.");
        case "simulate": {
          if (!["open", "counting"].includes(s.status)) throw err(409, "La sesión está cerrada");
          const r = simulateReads(s.id, 0.8); s.status = "counting"; return { new_unique: r.added, total_unique: r.total };
        }
        case "reads": {
          if (!["open", "counting"].includes(s.status)) throw err(409, `La sesión está ${s.status}`);
          const b = body as { zone_id: number | null; reads: { epc: string }[] };
          const r = addReads(s.id, b.reads.map((x) => x.epc), b.zone_id); s.status = "counting";
          return { received: b.reads.length, new_unique: r.added, total_unique: r.total };
        }
        case "close": if (["approved", "posted"].includes(s.status)) throw err(409, `La sesión está ${s.status}`); return close(s);
        case "reopen": if (s.status !== "closed") throw err(409, "Solo se puede reabrir una sesión cerrada"); s.status = "counting"; return { status: s.status };
        case "results": return resultRows(s.id, q.get("only_variances") === "true");
        case "approve": if (s.status !== "closed") throw err(409, "Cierre la sesión antes de aprobar"); db.results.forEach((r) => { if (r.session_id === s.id) r.approved = true; }); s.status = "approved"; return { status: s.status };
        case "post": if (s.status !== "approved") throw err(409, "Apruebe la sesión antes de enviar"); s.status = "posted"; s.posted_at = now(); return { message: "Demo: en producción esto se envía a Oracle WMS / Retail Pro." };
      }
    }
    throw err(404, "Ruta no disponible en la demo: " + p);
  }
}

// ---------------------------------------------------------------- Historial de conteos (same rules as the backend)
type HistoryRow = {
  site_id: number; country: string; brand: string; store: string; store_code: string;
  count_id: number | null; count_name: string | null; count_date: string | null;
  expected: number | null; counted: number | null; variance_pct: number | null;
  days_since: number | null; is_latest: boolean; overdue: boolean;
};

function countHistory(q: URLSearchParams): HistoryRow[] {
  const country = q.get("country") || "", brand = q.get("brand") || "", latestOnly = q.get("latest_only") === "true";
  const sites = db.sites.filter((s) => (!country || (s.country ?? "") === country) && (!brand || (s.brand ?? "") === brand));
  const out: HistoryRow[] = [];
  for (const site of sites) {
    const base = { site_id: site.id, country: site.country ?? "", brand: site.brand ?? "", store: site.name, store_code: site.code };
    const counts = db.sessions.filter((s) => s.site_id === site.id && ["closed", "approved", "posted"].includes(s.status) && s.closed_at)
      .sort((a, b) => b.closed_at!.localeCompare(a.closed_at!));
    if (!counts.length) {
      out.push({ ...base, count_id: null, count_name: null, count_date: null, expected: null, counted: null, variance_pct: null, days_since: null, is_latest: true, overdue: true });
      continue;
    }
    (latestOnly ? counts.slice(0, 1) : counts).forEach((s, i) => {
      const r = db.results.filter((x) => x.session_id === s.id);
      const e = r.reduce((a, x) => a + x.expected, 0), c = r.reduce((a, x) => a + x.counted, 0);
      const days = Math.floor((Date.now() - new Date(s.closed_at!).getTime()) / 86400000);
      out.push({ ...base, count_id: s.id, count_name: s.name, count_date: s.closed_at, expected: e, counted: c,
        variance_pct: e ? Math.round((1000 * (c - e)) / e) / 10 : null, days_since: days, is_latest: i === 0, overdue: i === 0 && days > 7 });
    });
  }
  return out.sort((a, b) => a.country.localeCompare(b.country) || a.brand.localeCompare(b.brand) || a.store.localeCompare(b.store)
    || (b.count_date ?? "").localeCompare(a.count_date ?? ""));
}

const csvCell = (v: unknown) => (/[",\n]/.test(String(v ?? "")) ? `"${String(v).replace(/"/g, '""')}"` : String(v ?? ""));

// ---------------------------------------------------------------- tiny .xlsx writer (zip without compression)
const CRC = (() => { const t = new Uint32Array(256); for (let n = 0; n < 256; n++) { let c = n; for (let k = 0; k < 8; k++) c = c & 1 ? 0xedb88320 ^ (c >>> 1) : c >>> 1; t[n] = c >>> 0; } return t; })();
const crc32 = (b: Uint8Array) => { let c = 0xffffffff; for (const x of b) c = CRC[(c ^ x) & 0xff] ^ (c >>> 8); return (c ^ 0xffffffff) >>> 0; };

function zip(files: [string, string][]): Blob {
  const enc = new TextEncoder(); const parts: Uint8Array[] = []; const central: Uint8Array[] = []; let off = 0;
  for (const [name, text] of files) {
    const n = enc.encode(name), d = enc.encode(text), crc = crc32(d);
    const h = new DataView(new ArrayBuffer(30));
    h.setUint32(0, 0x04034b50, true); h.setUint16(4, 20, true); h.setUint16(6, 0x0800, true);
    h.setUint32(14, crc, true); h.setUint32(18, d.length, true); h.setUint32(22, d.length, true); h.setUint16(26, n.length, true);
    const c = new DataView(new ArrayBuffer(46));
    c.setUint32(0, 0x02014b50, true); c.setUint16(4, 20, true); c.setUint16(6, 20, true); c.setUint16(8, 0x0800, true);
    c.setUint32(16, crc, true); c.setUint32(20, d.length, true); c.setUint32(24, d.length, true); c.setUint16(28, n.length, true); c.setUint32(42, off, true);
    parts.push(new Uint8Array(h.buffer), n, d); central.push(new Uint8Array(c.buffer), n);
    off += 30 + n.length + d.length;
  }
  const size = central.reduce((a, x) => a + x.length, 0);
  const e = new DataView(new ArrayBuffer(22));
  e.setUint32(0, 0x06054b50, true); e.setUint16(8, files.length, true); e.setUint16(10, files.length, true); e.setUint32(12, size, true); e.setUint32(16, off, true);
  return new Blob([...parts, ...central, new Uint8Array(e.buffer)] as BlobPart[], { type: "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" });
}

const xml = (v: string) => v.replace(/&/g, "&amp;").replace(/</g, "&lt;").replace(/>/g, "&gt;").replace(/"/g, "&quot;");

/** One-sheet workbook. Cell styles: 1 = bold white on dark blue header, 2 = percent, 3 = red bold. */
function xlsx(sheet: string, head: string[], rows: { v: string | number | null; s?: number }[][], widths: number[]): Blob {
  const col = (i: number) => String.fromCharCode(65 + i);
  const cell = (r: number, i: number, v: string | number | null, st = 0) =>
    v == null || v === "" ? "" : typeof v === "number"
      ? `<c r="${col(i)}${r}"${st ? ` s="${st}"` : ""}><v>${v}</v></c>`
      : `<c r="${col(i)}${r}" t="inlineStr"${st ? ` s="${st}"` : ""}><is><t>${xml(v)}</t></is></c>`;
  const data = [`<row r="1">${head.map((h, i) => cell(1, i, h, 1)).join("")}</row>`,
    ...rows.map((r, j) => `<row r="${j + 2}">${r.map((c, i) => cell(j + 2, i, c.v, c.s)).join("")}</row>`)].join("");
  return zip([
    ["[Content_Types].xml", `<?xml version="1.0" encoding="UTF-8" standalone="yes"?><Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/><Override PartName="/xl/worksheets/sheet1.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/><Override PartName="/xl/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml"/></Types>`],
    ["_rels/.rels", `<?xml version="1.0" encoding="UTF-8" standalone="yes"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/></Relationships>`],
    ["xl/workbook.xml", `<?xml version="1.0" encoding="UTF-8" standalone="yes"?><workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><sheets><sheet name="${xml(sheet)}" sheetId="1" r:id="rId1"/></sheets></workbook>`],
    ["xl/_rels/workbook.xml.rels", `<?xml version="1.0" encoding="UTF-8" standalone="yes"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/><Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/></Relationships>`],
    ["xl/styles.xml", `<?xml version="1.0" encoding="UTF-8" standalone="yes"?><styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><numFmts count="1"><numFmt numFmtId="164" formatCode="0.0%"/></numFmts><fonts count="3"><font><sz val="11"/><name val="Calibri"/></font><font><b/><sz val="11"/><color rgb="FFFFFFFF"/><name val="Calibri"/></font><font><b/><sz val="11"/><color rgb="FFCF222E"/><name val="Calibri"/></font></fonts><fills count="3"><fill><patternFill patternType="none"/></fill><fill><patternFill patternType="gray125"/></fill><fill><patternFill patternType="solid"><fgColor rgb="FF1F3864"/></patternFill></fill></fills><borders count="1"><border/></borders><cellStyleXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/></cellStyleXfs><cellXfs count="4"><xf numFmtId="0" fontId="0" fillId="0" borderId="0" xfId="0"/><xf numFmtId="0" fontId="1" fillId="2" borderId="0" xfId="0" applyFont="1" applyFill="1"/><xf numFmtId="164" fontId="0" fillId="0" borderId="0" xfId="0" applyNumberFormat="1"/><xf numFmtId="0" fontId="2" fillId="0" borderId="0" xfId="0" applyFont="1"/></cellXfs><cellStyles count="1"><cellStyle name="Normal" xfId="0" builtinId="0"/></cellStyles></styleSheet>`],
    ["xl/worksheets/sheet1.xml", `<?xml version="1.0" encoding="UTF-8" standalone="yes"?><worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheetViews><sheetView workbookViewId="0"><pane ySplit="1" topLeftCell="A2" activePane="bottomLeft" state="frozen"/></sheetView></sheetViews><cols>${widths.map((w, i) => `<col min="${i + 1}" max="${i + 1}" width="${w}" customWidth="1"/>`).join("")}</cols><sheetData>${data}</sheetData></worksheet>`],
  ]);
}

/** Files the demo can "download": results of a count (CSV) and the count-history report (real .xlsx). */
export function demoFile(path: string, fallbackName: string): { name: string; blob: Blob } {
  if (!db) load();
  const [p, qs] = path.split("?");
  const m = /^\/sessions\/(\d+)\/results\.csv$/.exec(p);
  if (m) return { name: `conteo_${m[1]}_resultados.csv`, blob: new Blob(["﻿" + resultsCsv(Number(m[1]))], { type: "text/csv;charset=utf-8" }) };
  if (p.startsWith("/reports/count-history")) {
    const rows = countHistory(new URLSearchParams(qs ?? ""));
    const head = ["País", "Marca", "Tienda", "Fecha Conteo", "Piezas Esperadas", "Piezas Contadas", "% Variación", "Días desde último conteo"];
    const body = rows.map((r) => [
      { v: r.country }, { v: r.brand }, { v: r.store },
      { v: r.count_date ? new Date(r.count_date).toLocaleDateString("es") : "Sin conteos" },
      { v: r.expected }, { v: r.counted },
      { v: r.variance_pct == null ? null : r.variance_pct / 100, s: 2 },
      { v: r.days_since ?? "Nunca", s: r.overdue ? 3 : 0 },
    ]);
    return { name: "historial_conteos.xlsx", blob: xlsx("Historial de conteos", head, body, [12, 16, 26, 14, 16, 16, 12, 24]) };
  }
  return { name: fallbackName, blob: new Blob([""]) };
}

// ---------------------------------------------------------------- Diseños de etiqueta (versions kept in the browser)
function templateVersions(id: string): TplVersion[] {
  db.templates ??= {};
  const f = FACTORY_TEMPLATES.find((t) => t.id === id);
  if (!f) throw err(404, "Diseño no encontrado");
  return (db.templates[id] ??= [{ v: 1, zpl: f.zpl, by: "fábrica", at: null, note: "Diseño original (igual al app actual)" }]);
}

function labelTemplates(method: string, seg: string[], body: unknown): unknown {
  const meta = (id: string) => { const f = FACTORY_TEMPLATES.find((t) => t.id === id)!; const vs = templateVersions(id); const cur = vs[vs.length - 1];
    return { id, layout: f.layout, size: f.size, type: f.type, version: cur.v, edited: vs.length > 1, by: cur.by, at: cur.at }; };
  if (seg.length === 1 && method === "GET") return FACTORY_TEMPLATES.map((t) => meta(t.id));
  const id = seg[1]; const vs = templateVersions(id);
  if (seg.length === 2 && method === "GET") return { ...meta(id), zpl: vs[vs.length - 1].zpl, versions: [...vs].reverse() };
  if (seg[2] === "versions" && method === "POST") {
    const b = body as { zpl: string; note?: string };
    if (!b?.zpl?.trim()) throw err(400, "El diseño está vacío");
    vs.push({ v: vs.length + 1, zpl: b.zpl, by: "web (demo)", at: now(), note: b.note?.trim() || "Sin nota" });
    return meta(id);
  }
  if (seg[2] === "restore" && method === "POST") {
    const v = Number((body as { v: number }).v); const old = vs.find((x) => x.v === v);
    if (!old) throw err(404, "Versión no encontrada");
    vs.push({ v: vs.length + 1, zpl: old.zpl, by: "web (demo)", at: now(), note: `Vuelta a la versión ${v}` });
    return meta(id);
  }
  throw err(404, "Ruta no disponible en la demo");
}
