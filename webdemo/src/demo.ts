// In-browser demo backend (no server). Used when the app is built with VITE_DEMO=true (GitHub Pages).
// Implements the same /api routes as backend/app/main.py with data kept in localStorage.
import { decodeSgtin96, encodeSgtin96, normalizeGtin } from "./sgtin";

type Site = { id: number; code: string; name: string; type: string; system: string; external_id: string | null };
type Zone = { id: number; site_id: number; code: string; name: string };
type Product = { gtin: string; sku: string; style: string | null; color: string | null; size: string | null; description: string | null; oracle_item: string | null; retailpro_upc: string | null };
type Sess = { id: number; site_id: number; name: string; zone_ids: number[]; status: string; created_by: string | null; created_at: string; closed_at: string | null; posted_at: string | null };
type Expected = { session_id: number; zone_id: number | null; gtin: string; qty: number };
type Read = { session_id: number; epc: string; gtin: string | null; zone_id: number | null };
type Result = { id: number; session_id: number; zone_id: number | null; gtin: string; expected: number; counted: number; variance: number; approved: boolean };
type DB = { seq: number; sites: Site[]; zones: Zone[]; products: Product[]; sessions: Sess[]; expected: Expected[]; reads: Read[]; results: Result[] };

const KEY = "asw-rfid-demo-v1";
const PREFIX = "7501234";
let db: DB;

const now = () => new Date().toISOString();
const err = (code: number, msg: string) => new Error(`${code}: ${msg}`);
const nextId = () => ++db.seq;

function seed(): DB {
  db = { seq: 0, sites: [], zones: [], products: [], sessions: [], expected: [], reads: [], results: [] };
  const store: Site = { id: nextId(), code: "T001", name: "Tienda Albrook", type: "store", system: "retail_pro", external_id: "1" };
  const wh: Site = { id: nextId(), code: "B01", name: "Bodega principal", type: "warehouse", system: "oracle_wms", external_id: "PTY01" };
  db.sites.push(store, wh);
  for (const [s, c, n] of [[store, "PISO", "Piso de venta"], [store, "BODEGA", "Bodega de tienda"], [wh, "A-01-01", "Pasillo A rack 01 nivel 01"], [wh, "A-01-02", "Pasillo A rack 01 nivel 02"]] as [Site, string, string][])
    db.zones.push({ id: nextId(), site_id: s.id, code: c, name: n });
  const styles: [string, string, string[], string[]][] = [
    ["TSH-100", "Camiseta básica", ["Blanco", "Negro"], ["S", "M", "L"]],
    ["JNS-200", "Jean slim", ["Índigo"], ["28", "30", "32", "34"]],
    ["SNK-300", "Tenis running", ["Gris"], ["39", "40", "41", "42", "43"]],
    ["HOD-400", "Sudadera", ["Azul marino"], ["S", "M", "L", "XL"]],
  ];
  let ref = 100;
  for (const [style, desc, colors, sizes] of styles)
    for (const color of colors)
      for (const size of sizes) {
        ref++;
        const body = "0" + PREFIX + String(ref).padStart(5, "0");
        const gtin = normalizeGtin(body + check(body))!;
        db.products.push({ gtin, sku: `${style}-${color.normalize("NFD").replace(/[\u0300-\u036f]/g, "").slice(0, 3).toUpperCase()}-${size}`, style, color, size, description: desc, oracle_item: `${style}${size}`, retailpro_upc: gtin.slice(1) });
      }
  // A finished count with results, and an open one with expected stock.
  const rnd = mulberry(7);
  const s1: Sess = { id: nextId(), site_id: store.id, name: "Conteo completo tienda Albrook", zone_ids: [], status: "open", created_by: "demo", created_at: now(), closed_at: null, posted_at: null };
  db.sessions.push(s1);
  for (const p of db.products) db.expected.push({ session_id: s1.id, zone_id: null, gtin: p.gtin, qty: 3 + Math.floor(rnd() * 13) });
  simulateReads(s1.id, 0.8);
  close(s1);
  const s2: Sess = { id: nextId(), site_id: store.id, name: "Recuento piso de venta", zone_ids: [], status: "open", created_by: "demo", created_at: now(), closed_at: null, posted_at: null };
  db.sessions.push(s2);
  for (const p of db.products) db.expected.push({ session_id: s2.id, zone_id: null, gtin: p.gtin, qty: 2 + Math.floor(rnd() * 6) });
  save();
  return db;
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
  try { const raw = localStorage.getItem(KEY); if (raw) { db = JSON.parse(raw); return; } } catch { /* ignore */ }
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
    if (p === "/sites" && method === "POST") { const b = body as Site; const s = { ...b, id: nextId() }; db.sites.push(s); return { id: s.id }; }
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
        db.products.push({ gtin: g, sku: r.sku || g, style: r.style || null, color: r.color || null, size: r.size || null, description: r.description || null, oracle_item: r.oracle_item || null, retailpro_upc: r.retailpro_upc || null });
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
