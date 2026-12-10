import { useEffect, useMemo, useState } from "react";
import { CountSession, DEMO, DashRow, Product, Result, Site, downloadResults, get, post, upload } from "./api";
import Logo from "./Logo";
import DownloadApp from "./DownloadApp";

// ------------------------------------------------------------------ helpers
function useRoute() {
  const [hash, setHash] = useState(location.hash || "#/");
  useEffect(() => {
    const on = () => setHash(location.hash || "#/");
    addEventListener("hashchange", on);
    return () => removeEventListener("hashchange", on);
  }, []);
  return hash.slice(1).split("/").filter(Boolean);
}

function useLoad<T>(path: string | null, deps: unknown[] = [], pollMs?: number) {
  const [data, setData] = useState<T | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [tick, setTick] = useState(0);
  useEffect(() => {
    if (!path) return;
    let alive = true;
    const load = () => get<T>(path).then((d) => alive && (setData(d), setError(null))).catch((e) => alive && setError(String(e.message)));
    load();
    const t = pollMs ? setInterval(load, pollMs) : undefined;
    return () => { alive = false; if (t) clearInterval(t); };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [path, tick, ...deps]);
  return { data, error, reload: () => setTick((x) => x + 1) };
}

/** confirm() that also works where dialogs are blocked (embedded previews): then it just proceeds. */
const ask = (m: string) => { try { return window.self !== window.top ? true : confirm(m); } catch { return true; } };

const fmt = (d: string | null) => (d ? new Date(d).toLocaleString("es-PA") : "—");
const STATUS: Record<string, string> = { open: "abierta", counting: "contando", closed: "cerrada", approved: "aprobada", posted: "enviada" };
const TYPE: Record<string, string> = { store: "tienda", warehouse: "bodega" };
const SYSTEM: Record<string, string> = { csv: "CSV", oracle_wms: "Oracle WMS", retail_pro: "Retail Pro" };

function Status({ s }: { s: string }) {
  return <span className={`badge st-${s}`}>{STATUS[s] ?? s}</span>;
}

function Err({ msg }: { msg: string | null }) {
  return msg ? <div className="error">{msg}</div> : null;
}

// ------------------------------------------------------------------ pages
function Dashboard() {
  const { data, error } = useLoad<DashRow[]>("/dashboard", [], 15000);
  return (
    <>
      <h1>Panel</h1>
      <Err msg={error} />
      <div className="cards">
        {data?.map((r) => (
          <div className="card" key={r.site_id}>
            <div className="muted">{TYPE[r.type] ?? r.type} · {SYSTEM[r.system] ?? r.system}</div>
            <h3>{r.site}</h3>
            <div className="big">{r.last_accuracy_pct == null ? "—" : `${r.last_accuracy_pct}%`}</div>
            <div className="muted">exactitud del último conteo · {fmt(r.last_count)}</div>
            <div>{r.open_sessions} sesión(es) abierta(s)</div>
          </div>
        ))}
      </div>
    </>
  );
}

function Sessions() {
  const sessions = useLoad<CountSession[]>("/sessions", [], 5000);
  const sites = useLoad<Site[]>("/sites");
  const [siteId, setSiteId] = useState<number | "">("");
  const [name, setName] = useState("");
  const [zones, setZones] = useState<number[]>([]);
  const [err, setErr] = useState<string | null>(null);
  const site = sites.data?.find((s) => s.id === siteId);

  const create = async () => {
    try {
      const { id } = await post<{ id: number }>("/sessions", { site_id: siteId, name: name || `Conteo ${new Date().toLocaleDateString("es-PA")}`, zone_ids: zones });
      location.hash = `#/sessions/${id}`;
    } catch (e) { setErr(String((e as Error).message)); }
  };

  return (
    <>
      <h1>Sesiones de conteo</h1>
      <div className="panel row">
        <select value={siteId} onChange={(e) => { setSiteId(Number(e.target.value) || ""); setZones([]); }}>
          <option value="">Sitio…</option>
          {sites.data?.map((s) => <option key={s.id} value={s.id}>{s.code} — {s.name}</option>)}
        </select>
        <input placeholder="Nombre de la sesión" value={name} onChange={(e) => setName(e.target.value)} />
        {site && site.zones.length > 0 && (
          <span className="zones">
            {site.zones.map((z) => (
              <label key={z.id}>
                <input type="checkbox" checked={zones.includes(z.id)}
                  onChange={(e) => setZones(e.target.checked ? [...zones, z.id] : zones.filter((x) => x !== z.id))} />
                {z.code}
              </label>
            ))}
            <span className="muted">(ninguna = todo el sitio)</span>
          </span>
        )}
        <button disabled={!siteId} onClick={create}>Nueva sesión</button>
      </div>
      <Err msg={err ?? sessions.error} />
      <table>
        <thead><tr><th>#</th><th>Nombre</th><th>Sitio</th><th>Estado</th><th className="num">EPC únicos</th><th className="num">Esperado</th><th className="num">Avance</th><th>Creada</th></tr></thead>
        <tbody>
          {sessions.data?.map((s) => (
            <tr key={s.id} className="link" onClick={() => (location.hash = `#/sessions/${s.id}`)}>
              <td>{s.id}</td><td>{s.name}</td><td>{s.site}</td><td><Status s={s.status} /></td>
              <td className="num">{s.unique_epcs}</td><td className="num">{s.expected_units}</td>
              <td className="num">{s.progress_pct == null ? "—" : `${s.progress_pct}%`}</td><td>{fmt(s.created_at)}</td>
            </tr>
          ))}
        </tbody>
      </table>
    </>
  );
}

function SessionDetail({ id }: { id: number }) {
  const live = (s: CountSession | null) => s && ["open", "counting"].includes(s.status);
  const sess = useLoad<CountSession>(`/sessions/${id}`, [], 3000);
  const s = sess.data;
  const showResults = s && !live(s);
  const [onlyVar, setOnlyVar] = useState(true);
  const results = useLoad<Result[]>(showResults ? `/sessions/${id}/results?only_variances=${onlyVar}` : null, [s?.status, onlyVar]);
  const [msg, setMsg] = useState<string | null>(null);
  const [err, setErr] = useState<string | null>(null);
  const [filter, setFilter] = useState("");

  // eslint-disable-next-line @typescript-eslint/no-explicit-any
  const act = async (fn: () => Promise<unknown>, ok: (r: any) => string) => {
    setErr(null);
    try { const r = await fn(); setMsg(ok(r)); sess.reload(); results.reload(); } catch (e) { setErr(String((e as Error).message)); }
  };

  const rows = useMemo(() => {
    const f = filter.toLowerCase();
    return (results.data ?? []).filter((r) => !f || `${r.sku} ${r.gtin} ${r.description} ${r.zone}`.toLowerCase().includes(f));
  }, [results.data, filter]);
  const totals = useMemo(() => rows.reduce((a, r) => ({ e: a.e + r.expected, c: a.c + r.counted, o: a.o + Math.max(0, r.variance), u: a.u + Math.max(0, -r.variance) }), { e: 0, c: 0, o: 0, u: 0 }), [rows]);

  if (!s) return <Err msg={sess.error} />;
  return (
    <>
      <a href="#/sessions">← Sesiones</a>
      <h1>{s.name} <Status s={s.status} /></h1>
      <div className="muted">{s.site} · origen: {SYSTEM[s.site_system] ?? s.site_system} · creada {fmt(s.created_at)} · cerrada {fmt(s.closed_at)}</div>

      <div className="cards">
        <div className="card"><div className="muted">EPC únicos leídos</div><div className="big">{s.unique_epcs}</div></div>
        <div className="card"><div className="muted">Unidades esperadas</div><div className="big">{s.expected_units}</div></div>
        <div className="card"><div className="muted">Leído vs esperado</div><div className="big">{s.progress_pct == null ? "—" : `${s.progress_pct}%`}</div>
          <div className="bar"><div style={{ width: `${Math.min(100, s.progress_pct ?? 0)}%` }} /></div></div>
        <div className="card"><div className="muted">Etiquetas sin EAN</div><div className="big">{s.unknown_epcs}</div></div>
      </div>

      <div className="panel row">
        {live(s) && (
          <>
            {DEMO && <button onClick={() => act(() => post(`/sessions/${id}/simulate`), (r) => `Simulación: ${r.new_unique} etiquetas nuevas (total ${r.total_unique})`)}>📡 Simular lectura del TC22</button>}
            <label className="button secondary">Importar esperado (CSV)
              <input type="file" accept=".csv" hidden onChange={(e) => e.target.files?.[0] && act(() => upload(`/sessions/${id}/expected/import`, e.target.files![0]), (r) => `Cargadas ${r.lines} líneas, ${r.unmatched_count} artículo(s) sin coincidencia`)} />
            </label>
            {s.site_system !== "csv" && <button className="secondary" onClick={() => act(() => post(`/sessions/${id}/expected/pull`), (r) => `Traídas ${r.lines} líneas de ${SYSTEM[s.site_system]}`)}>Traer esperado de {SYSTEM[s.site_system] ?? s.site_system}</button>}
            <button onClick={() => ask("¿Cerrar la sesión y conciliar?") && act(() => post(`/sessions/${id}/close`), (r) => `Conciliado: exactitud ${r.accuracy_pct ?? "—"}%, sobrantes ${r.over}, faltantes ${r.under}`)}>Cerrar y conciliar</button>
          </>
        )}
        {s.status === "closed" && (
          <>
            <button className="secondary" onClick={() => act(() => post(`/sessions/${id}/reopen`), () => "Reabierta para recontar")}>Reabrir para recontar</button>
            <button onClick={() => ask("¿Aprobar todas las diferencias?") && act(() => post(`/sessions/${id}/approve`, { user: "web" }), () => "Aprobada")}>Aprobar</button>
          </>
        )}
        {s.status === "approved" && <button onClick={() => act(() => post(`/sessions/${id}/post`), (r) => r.message ?? r.filename ?? `Enviado (${r.status_code ?? "ok"})`)}>Enviar a {SYSTEM[s.site_system] ?? s.site_system}</button>}
        {showResults && <button className="secondary" onClick={() => {
          if (window.self !== window.top) setMsg("En esta vista previa no se pueden descargar archivos; en GitHub Pages o en el servidor sí.");
          else downloadResults(id);
        }}>Exportar CSV</button>}
      </div>
      {msg && <div className="ok">{msg}</div>}
      <Err msg={err} />

      {showResults && (
        <>
          <div className="row">
            <h2>Resultados</h2>
            <label><input type="checkbox" checked={onlyVar} onChange={(e) => setOnlyVar(e.target.checked)} /> solo diferencias</label>
            <input placeholder="Filtrar SKU / GTIN / zona" value={filter} onChange={(e) => setFilter(e.target.value)} />
            <span className="muted">esperado {totals.e} · contado {totals.c} · <span className="pos">+{totals.o}</span> · <span className="neg">−{totals.u}</span></span>
          </div>
          <table>
            <thead><tr><th>Zona</th><th>SKU</th><th>Descripción</th><th>Color</th><th>Talla</th><th>EAN</th><th className="num">Esperado</th><th className="num">Contado</th><th className="num">Diferencia</th></tr></thead>
            <tbody>
              {rows.map((r) => (
                <tr key={r.id}>
                  <td>{r.zone ?? ""}</td><td>{r.sku ?? "?"}</td><td>{r.description}</td><td>{r.color}</td><td>{r.size}</td>
                  <td className="mono">{r.gtin.startsWith("0") ? r.gtin.slice(1) : r.gtin}</td>
                  <td className="num">{r.expected}</td><td className="num">{r.counted}</td>
                  <td className={`num ${r.variance > 0 ? "pos" : r.variance < 0 ? "neg" : ""}`}>{r.variance > 0 ? `+${r.variance}` : r.variance}</td>
                </tr>
              ))}
              {rows.length === 0 && <tr><td colSpan={9} className="muted">Sin diferencias 🎉</td></tr>}
            </tbody>
          </table>
        </>
      )}
    </>
  );
}

function Sites() {
  const sites = useLoad<Site[]>("/sites");
  const [f, setF] = useState({ code: "", name: "", type: "store", system: "csv", external_id: "" });
  const [zone, setZone] = useState<Record<number, { code: string; name: string }>>({});
  const [err, setErr] = useState<string | null>(null);
  const run = async (fn: () => Promise<unknown>) => { setErr(null); try { await fn(); sites.reload(); } catch (e) { setErr(String((e as Error).message)); } };
  return (
    <>
      <h1>Sitios y zonas</h1>
      <div className="panel row">
        <input placeholder="Código" value={f.code} onChange={(e) => setF({ ...f, code: e.target.value })} />
        <input placeholder="Nombre" value={f.name} onChange={(e) => setF({ ...f, name: e.target.value })} />
        <select value={f.type} onChange={(e) => setF({ ...f, type: e.target.value })}><option value="store">Tienda</option><option value="warehouse">Bodega</option></select>
        <select value={f.system} onChange={(e) => setF({ ...f, system: e.target.value })}>
          <option value="csv">CSV (manual)</option><option value="oracle_wms">Oracle WMS</option><option value="retail_pro">Retail Pro</option>
        </select>
        <input placeholder="Código de bodega / nº de tienda" value={f.external_id} onChange={(e) => setF({ ...f, external_id: e.target.value })} />
        <button disabled={!f.code || !f.name} onClick={() => run(() => post("/sites", { ...f, external_id: f.external_id || null }))}>Agregar sitio</button>
      </div>
      <Err msg={err ?? sites.error} />
      {sites.data?.map((s) => (
        <div className="panel" key={s.id}>
          <h3>{s.code} — {s.name} <span className="muted">({TYPE[s.type] ?? s.type}, {SYSTEM[s.system] ?? s.system}{s.external_id ? `, ${s.external_id}` : ""})</span></h3>
          <div className="chips">{s.zones.map((z) => <span className="chip" key={z.id} title={z.name}>{z.code}</span>)}</div>
          <div className="row">
            <input placeholder="Código de zona / ubicación" value={zone[s.id]?.code ?? ""} onChange={(e) => setZone({ ...zone, [s.id]: { ...zone[s.id], code: e.target.value } })} />
            <input placeholder="Nombre de la zona" value={zone[s.id]?.name ?? ""} onChange={(e) => setZone({ ...zone, [s.id]: { ...zone[s.id], name: e.target.value } })} />
            <button className="secondary" disabled={!zone[s.id]?.code} onClick={() => run(() => post(`/sites/${s.id}/zones`, { code: zone[s.id].code, name: zone[s.id].name || zone[s.id].code }))}>Agregar zona</button>
          </div>
        </div>
      ))}
    </>
  );
}

function Products() {
  const [q, setQ] = useState("");
  const list = useLoad<Product[]>(`/products?q=${encodeURIComponent(q)}`, []);
  const [msg, setMsg] = useState<string | null>(null);
  const [epc, setEpc] = useState("");
  const [decoded, setDecoded] = useState<unknown>(null);
  return (
    <>
      <h1>Productos y etiquetas</h1>
      <div className="panel row">
        <label className="button">Importar maestro de productos (CSV)
          <input type="file" accept=".csv" hidden onChange={async (e) => {
            const f = e.target.files?.[0]; if (!f) return;
            const r = await upload<{ imported: number; errors: string[] }>("/products/import", f);
            setMsg(`Importados ${r.imported}. ${r.errors.length ? "Errores: " + r.errors.join("; ") : ""}`); list.reload();
          }} />
        </label>
        <span className="muted">columnas: gtin, sku, style, color, size, description, oracle_item, retailpro_upc</span>
      </div>
      {msg && <div className="ok">{msg}</div>}
      <div className="panel row">
        <input className="mono wide" placeholder="Decodificar un EPC (hex, 24 caracteres)" value={epc} onChange={(e) => setEpc(e.target.value)} />
        <button className="secondary" onClick={() => get(`/epc/${epc.trim()}`).then(setDecoded).catch((e) => setDecoded(String(e)))}>Decodificar</button>
        {decoded != null && <pre>{JSON.stringify(decoded, null, 2)}</pre>}
      </div>
      <input placeholder="Buscar SKU / EAN / descripción" value={q} onChange={(e) => setQ(e.target.value)} />
      <table>
        <thead><tr><th>SKU</th><th>Estilo</th><th>Color</th><th>Talla</th><th>Descripción</th><th>EAN</th><th>Item Oracle</th><th>UPC Retail Pro</th></tr></thead>
        <tbody>{list.data?.map((p) => <tr key={p.gtin}><td>{p.sku}</td><td>{p.style}</td><td>{p.color}</td><td>{p.size}</td><td>{p.description}</td><td className="mono">{p.gtin.startsWith("0") ? p.gtin.slice(1) : p.gtin}</td><td>{p.oracle_item}</td><td>{p.retailpro_upc}</td></tr>)}</tbody>
      </table>
    </>
  );
}

export default function App() {
  const route = useRoute();
  const [page, id] = route;
  const nav = [["", "Panel"], ["sessions", "Sesiones"], ["sites", "Sitios"], ["products", "Productos"], ["app", "📱 Descargar app"]];
  return (
    <div className="layout">
      <nav>
        <div className="brand"><Logo size={36} /><span>ASW-RFID</span></div>
        {nav.map(([p, label]) => <a key={p} href={`#/${p}`} className={(page ?? "") === p ? "active" : ""}>{label}</a>)}
        {DEMO && (
          <div className="demo-box">
            <b>Modo demo</b>
            <span>Datos de ejemplo guardados solo en este navegador. No se conecta a los TC22 ni a Oracle / Retail Pro.</span>
            <button className="secondary" onClick={async () => {
              if (!ask("¿Borrar todo y volver a los datos de ejemplo?")) return;
              const { resetDemo } = await import("./demo"); resetDemo(); location.hash = "#/"; location.reload();
            }}>Reiniciar demo</button>
          </div>
        )}
      </nav>
      <main>
        {page === "sessions" && id ? <SessionDetail id={Number(id)} />
          : page === "sessions" ? <Sessions />
          : page === "sites" ? <Sites />
          : page === "products" ? <Products />
          : page === "app" ? <DownloadApp />
          : <Dashboard />}
      </main>
    </div>
  );
}
