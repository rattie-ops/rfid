import { useEffect, useMemo, useRef, useState } from "react";
import { CountSession, DEMO, DashRow, HistoryRow, LabelTemplate, LabelTemplateRow, Product, Result, Site, download, get, patch, post, upload } from "./api";
import { AUTO_FIELDS, FIELDS, SAMPLES, designWarnings, drawZpl, fieldValues, fillTemplate } from "./zplPreview";
import Logo from "./Logo";
import DownloadApp from "./DownloadApp";
import { StoreReport, WeeklyReport } from "./Reports";

// ------------------------------------------------------------------ tiny hash router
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
const STATUS: Record<string, string> = { open: "abierto", counting: "contando", closed: "cerrado", approved: "aprobado", posted: "enviado" };
const TYPE: Record<string, string> = { store: "tienda", warehouse: "bodega" };
const SYSTEM: Record<string, string> = { csv: "CSV", oracle_wms: "Oracle WMS", retail_pro: "Retail Pro" };
const ean = (g: string) => (g.startsWith("0") ? g.slice(1) : g);
/** Downloads; in the embedded preview downloads are blocked, so it just explains. */
const save = (p: string, name: string, onErr: (m: string) => void) =>
  window.self !== window.top ? onErr("En esta vista previa no se pueden descargar archivos; en GitHub Pages o en el servidor sí.")
    : download(p, name).catch((e) => onErr(String(e.message)));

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
            <div>{r.open_sessions} conteo(s) abierto(s)</div>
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
      location.hash = `#/conteos/${id}`;
    } catch (e) { setErr(String((e as Error).message)); }
  };

  return (
    <>
      <h1>Conteos</h1>
      <div className="panel row">
        <select value={siteId} onChange={(e) => { setSiteId(Number(e.target.value) || ""); setZones([]); }}>
          <option value="">Tienda / bodega…</option>
          {sites.data?.map((s) => <option key={s.id} value={s.id}>{s.code} — {s.name}</option>)}
        </select>
        <input placeholder="Nombre del conteo" value={name} onChange={(e) => setName(e.target.value)} />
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
        <button disabled={!siteId} onClick={create}>Nuevo conteo</button>
      </div>
      <Err msg={err ?? sessions.error} />
      <table>
        <thead><tr><th>#</th><th>Nombre</th><th>Sitio</th><th>Estado</th><th className="num">EPC únicos</th><th className="num">Esperado</th><th className="num">Avance</th><th>Creado</th></tr></thead>
        <tbody>
          {sessions.data?.map((s) => (
            <tr key={s.id} className="link" onClick={() => (location.hash = `#/conteos/${s.id}`)}>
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
      <a href="#/conteos">← Conteos</a>
      <h1>{s.name} <Status s={s.status} /></h1>
      <div className="muted">{s.site} · origen: {SYSTEM[s.site_system] ?? s.site_system} · creado {fmt(s.created_at)} · cerrado {fmt(s.closed_at)}</div>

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
            <button onClick={() => ask("¿Cerrar el conteo y conciliar?") && act(() => post(`/sessions/${id}/close`), (r) => `Conciliado: exactitud ${r.accuracy_pct ?? "—"}%, sobrantes ${r.over}, faltantes ${r.under}`)}>Cerrar y conciliar</button>
          </>
        )}
        {s.status === "closed" && (
          <>
            <button className="secondary" onClick={() => act(() => post(`/sessions/${id}/reopen`), () => "Reabierto para recontar")}>Reabrir para recontar</button>
            <button onClick={() => ask("¿Aprobar todas las diferencias?") && act(() => post(`/sessions/${id}/approve`, { user: "web" }), () => "Aprobado")}>Aprobar</button>
          </>
        )}
        {s.status === "approved" && <button onClick={() => act(() => post(`/sessions/${id}/post`), (r) => r.message ?? r.filename ?? `Enviado (${r.status_code ?? "ok"})`)}>Enviar a {SYSTEM[s.site_system] ?? s.site_system}</button>}
        {showResults && <button className="secondary" onClick={() => save(`/sessions/${id}/results.csv`, `conteo_${id}.csv`, setErr)}>Exportar CSV</button>}
      </div>
      {msg && <div className="ok">{msg}</div>}
      <Err msg={err} />

      {showResults && (
        <>
          <div className="row">
            <h2>Resultados</h2>
            <label><input type="checkbox" checked={onlyVar} onChange={(e) => setOnlyVar(e.target.checked)} /> solo diferencias</label>
            <input placeholder="Filtrar SKU / EAN / zona" value={filter} onChange={(e) => setFilter(e.target.value)} />
            <span className="muted">esperado {totals.e} · contado {totals.c} · <span className="pos">+{totals.o}</span> · <span className="neg">−{totals.u}</span></span>
          </div>
          <table>
            <thead><tr><th>Zona</th><th>SKU</th><th>Descripción</th><th>Color</th><th>Talla</th><th>EAN</th><th className="num">Esperado</th><th className="num">Contado</th><th className="num">Diferencia</th></tr></thead>
            <tbody>
              {rows.map((r) => (
                <tr key={r.id}>
                  <td>{r.zone ?? ""}</td><td>{r.sku ?? "?"}</td><td>{r.description}</td><td>{r.color}</td><td>{r.size}</td><td className="mono">{ean(r.gtin)}</td>
                  <td className="num">{r.expected}</td><td className="num">{r.counted}</td>
                  <td className={`num ${r.variance > 0 ? "pos" : r.variance < 0 ? "neg" : ""}`}>{r.variance > 0 ? `+${r.variance}` : r.variance}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </>
      )}
    </>
  );
}

function Sites() {
  const sites = useLoad<Site[]>("/sites");
  const [f, setF] = useState({ code: "", name: "", type: "store", system: "csv", external_id: "", country: "", brand: "" });
  const [edit, setEdit] = useState<Record<number, { country: string; brand: string }>>({});
  const [msg, setMsg] = useState<string | null>(null);
  const [zone, setZone] = useState<Record<number, { code: string; name: string }>>({});
  const [err, setErr] = useState<string | null>(null);
  const run = async (fn: () => Promise<unknown>) => { setErr(null); try { await fn(); sites.reload(); } catch (e) { setErr(String((e as Error).message)); } };
  return (
    <>
      <h1>Tiendas, bodegas y zonas</h1>
      <div className="panel row">
        <input placeholder="Código" value={f.code} onChange={(e) => setF({ ...f, code: e.target.value })} />
        <input placeholder="Nombre" value={f.name} onChange={(e) => setF({ ...f, name: e.target.value })} />
        <select value={f.type} onChange={(e) => setF({ ...f, type: e.target.value })}><option value="store">Tienda</option><option value="warehouse">Bodega</option></select>
        <select value={f.system} onChange={(e) => setF({ ...f, system: e.target.value })}>
          <option value="csv">CSV (manual)</option><option value="oracle_wms">Oracle WMS</option><option value="retail_pro">Retail Pro</option>
        </select>
        <input placeholder="Código de bodega / nº de tienda" value={f.external_id} onChange={(e) => setF({ ...f, external_id: e.target.value })} />
        <input placeholder="País" value={f.country} onChange={(e) => setF({ ...f, country: e.target.value })} />
        <input placeholder="Marca" value={f.brand} onChange={(e) => setF({ ...f, brand: e.target.value })} />
        <button disabled={!f.code || !f.name} onClick={() => run(() => post("/sites", { ...f, external_id: f.external_id || null, country: f.country || null, brand: f.brand || null }))}>Agregar sitio</button>
      </div>
      {msg && <div className="ok">{msg}</div>}
      <Err msg={err ?? sites.error} />
      {sites.data?.map((s) => (
        <div className="panel" key={s.id}>
          <h3>{s.code} — {s.name} <span className="muted">({TYPE[s.type] ?? s.type}, {SYSTEM[s.system] ?? s.system}{s.external_id ? `, ${s.external_id}` : ""}{s.country ? ` · ${s.country}` : ""}{s.brand ? ` · ${s.brand}` : ""})</span></h3>
          <div className="row">
            <input placeholder="País" value={edit[s.id]?.country ?? s.country ?? ""} onChange={(e) => setEdit({ ...edit, [s.id]: { country: e.target.value, brand: edit[s.id]?.brand ?? s.brand ?? "" } })} />
            <input placeholder="Marca" value={edit[s.id]?.brand ?? s.brand ?? ""} onChange={(e) => setEdit({ ...edit, [s.id]: { country: edit[s.id]?.country ?? s.country ?? "", brand: e.target.value } })} />
            <button className="secondary" disabled={!edit[s.id]} onClick={() => run(async () => {
              await patch(`/sites/${s.id}`, { country: edit[s.id].country || null, brand: edit[s.id].brand || null });
              const { [s.id]: _done, ...rest } = edit; setEdit(rest);
            })}>Guardar país / marca</button>
            {s.system === "csv" && (
              <label className="button secondary" title="CSV: item, qty. Es el inventario esperado del Conteo Inventario de la app">Importar inventario de la tienda (CSV)
                <input type="file" accept=".csv" hidden onChange={(e) => {
                  const file = e.target.files?.[0]; if (!file) return;
                  run(async () => {
                    const r = await upload<{ lines: number; units: number; unmatched_count: number }>(`/sites/${s.id}/stock/import`, file);
                    setMsg(`${s.name}: ${r.units} piezas en ${r.lines} EAN cargadas${r.unmatched_count ? `, ${r.unmatched_count} artículo(s) no encontrados` : ""}`);
                  });
                  e.target.value = "";
                }} />
              </label>
            )}
          </div>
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
        <span className="muted">columnas: gtin, sku, style, color, size, description, oracle_item, retailpro_upc, category (categoría para el Conteo Inventario de la app)</span>
      </div>
      {msg && <div className="ok">{msg}</div>}
      <div className="panel row">
        <input className="mono wide" placeholder="Decodificar un EPC (hex, 24 caracteres)" value={epc} onChange={(e) => setEpc(e.target.value)} />
        <button className="secondary" onClick={() => get(`/epc/${epc.trim()}`).then(setDecoded).catch((e) => setDecoded(String(e)))}>Decodificar</button>
        {decoded != null && <pre>{JSON.stringify(decoded, null, 2)}</pre>}
      </div>
      <input placeholder="Buscar SKU / EAN / descripción" value={q} onChange={(e) => setQ(e.target.value)} />
      <table>
        <thead><tr><th>SKU</th><th>Estilo</th><th>Color</th><th>Talla</th><th>Descripción</th><th>Categoría</th><th>EAN</th><th>Item Oracle</th><th>UPC Retail Pro</th></tr></thead>
        <tbody>{list.data?.map((p) => <tr key={p.gtin}><td>{p.sku}</td><td>{p.style}</td><td>{p.color}</td><td>{p.size}</td><td>{p.description}</td><td>{p.category}</td><td className="mono">{ean(p.gtin)}</td><td>{p.oracle_item}</td><td>{p.retailpro_upc}</td></tr>)}</tbody>
      </table>
    </>
  );
}

function History() {
  const sites = useLoad<Site[]>("/sites");
  const [country, setCountry] = useState("");
  const [brand, setBrand] = useState("");
  const [latest, setLatest] = useState(true);
  const [err, setErr] = useState<string | null>(null);
  const qs = `country=${encodeURIComponent(country)}&brand=${encodeURIComponent(brand)}&latest_only=${latest}`;
  const rows = useLoad<HistoryRow[]>(`/reports/count-history?${qs}`, [], 60000);
  const countries = useMemo(() => [...new Set((sites.data ?? []).map((s) => s.country).filter(Boolean) as string[])].sort(), [sites.data]);
  const brands = useMemo(() => [...new Set((sites.data ?? []).filter((s) => !country || s.country === country)
    .map((s) => s.brand).filter(Boolean) as string[])].sort(), [sites.data, country]);
  const overdue = (rows.data ?? []).filter((r) => r.overdue).length;
  const day = (d: string | null) => (d ? new Date(d).toLocaleDateString("es") : "Sin conteos");
  const pct = (v: number | null) => (v == null ? "—" : `${v > 0 ? "+" : ""}${v.toFixed(1)}%`);

  return (
    <>
      <h1>Historial de conteos</h1>
      <div className="panel row">
        <label>País{" "}
          <select value={country} onChange={(e) => { setCountry(e.target.value); setBrand(""); }}>
            <option value="">Todos</option>
            {countries.map((c) => <option key={c}>{c}</option>)}
          </select>
        </label>
        <label>Marca{" "}
          <select value={brand} onChange={(e) => setBrand(e.target.value)}>
            <option value="">Todas</option>
            {brands.map((b) => <option key={b}>{b}</option>)}
          </select>
        </label>
        <label><input type="checkbox" checked={latest} onChange={(e) => setLatest(e.target.checked)} /> Solo últimos</label>
        <button onClick={() => save(`/reports/count-history.xlsx?${qs}`, "historial_conteos.xlsx", setErr)}>Exportar Excel</button>
        {overdue > 0 && <span className="neg">{overdue} tienda(s) con más de 7 días sin contar</span>}
      </div>
      <Err msg={err ?? rows.error} />
      <table>
        <thead><tr><th>País</th><th>Marca</th><th>Tienda</th><th>Fecha Conteo</th><th className="num">Piezas Esperadas</th><th className="num">Piezas Contadas</th><th className="num">% Variación</th><th className="num">Días desde último conteo</th></tr></thead>
        <tbody>
          {rows.data?.map((r, i) => (
            <tr key={`${r.site_id}-${r.count_id ?? "none"}-${i}`} className={r.count_id ? "link" : ""}
              onClick={() => r.count_id && (location.hash = `#/conteos/${r.count_id}`)}>
              <td>{r.country}</td><td>{r.brand}</td><td>{r.store}</td><td>{day(r.count_date)}</td>
              <td className="num">{r.expected ?? "—"}</td><td className="num">{r.counted ?? "—"}</td>
              <td className={`num ${(r.variance_pct ?? 0) > 0 ? "pos" : (r.variance_pct ?? 0) < 0 ? "neg" : ""}`}>{pct(r.variance_pct)}</td>
              <td className={`num ${r.overdue ? "overdue" : ""}`}>{r.days_since ?? (r.count_id ? "—" : "Nunca")}</td>
            </tr>
          ))}
          {rows.data?.length === 0 && <tr><td colSpan={8} className="muted">No hay tiendas con esos filtros.</td></tr>}
        </tbody>
      </table>
      <div className="muted">Días desde último conteo en rojo: la tienda lleva más de 7 días sin contar (o nunca se ha contado). Toque una fila para abrir el conteo.</div>
    </>
  );
}

// ------------------------------------------------------------------ Diseños de etiqueta
const TYPE_BADGE: Record<string, string> = { RFID: "b-rfid", Normal: "b-norm", "Normal doble": "b-dob" };

function Designs() {
  const list = useLoad<LabelTemplateRow[]>("/label-templates");
  const [lay, setLay] = useState(""); const [size, setSize] = useState(""); const [type, setType] = useState("");
  const rows = (list.data ?? []).filter((t) => (!lay || t.layout === lay) && (!size || t.size === size) && (!type || t.type === type));
  const opts = (k: keyof LabelTemplateRow) => [...new Set((list.data ?? []).map((t) => String(t[k])))];
  return (
    <>
      <h1>Diseños de etiqueta</h1>
      <div className="muted">Los diseños que usa “Imprimir Etiquetas” en los TC. Los TC los bajan al sincronizar; si un TC no tiene red usa los últimos que bajó, y si nunca bajó, los de fábrica.</div>
      <div className="panel row">
        <label>Diseño <select value={lay} onChange={(e) => setLay(e.target.value)}><option value="">Todos</option>{opts("layout").map((o) => <option key={o}>{o}</option>)}</select></label>
        <label>Tamaño <select value={size} onChange={(e) => setSize(e.target.value)}><option value="">Todos</option>{opts("size").map((o) => <option key={o}>{o}</option>)}</select></label>
        <label>Tipo <select value={type} onChange={(e) => setType(e.target.value)}><option value="">Todos</option>{opts("type").map((o) => <option key={o}>{o}</option>)}</select></label>
      </div>
      <Err msg={list.error} />
      <table>
        <thead><tr><th>Diseño</th><th>Tamaño</th><th>Tipo</th><th>Versión</th><th>Cambiado por</th><th>Fecha</th><th></th></tr></thead>
        <tbody>
          {rows.map((t) => (
            <tr key={t.id} className="link" onClick={() => (location.hash = `#/disenos/${t.id}`)}>
              <td>{t.layout}</td><td>{t.size}</td><td><span className={`badge ${TYPE_BADGE[t.type]}`}>{t.type}</span></td>
              <td>v{t.version}{t.edited && <span className="mod"> · editado</span>}</td><td>{t.by}</td><td>{t.at ? fmt(t.at) : "—"}</td><td><a>Editar</a></td>
            </tr>
          ))}
        </tbody>
      </table>
      <div className="muted">Los diseños son ZPL de Zebra a 300 DPI con campos entre llaves, por ejemplo {"{MARCA}"} o {"{EAN}"}. Se pueden hacer en ZebraDesigner o labelary.com e importar el .zpl.</div>
    </>
  );
}

function DesignEditor({ id }: { id: string }) {
  const tpl = useLoad<LabelTemplate>(`/label-templates/${id}`);
  const [zpl, setZpl] = useState<string | null>(null);
  const [sample, setSample] = useState(0);
  const [note, setNote] = useState("");
  const [msg, setMsg] = useState<string | null>(null);
  const [err, setErr] = useState<string | null>(null);
  const [warn, setWarn] = useState<string[]>([]);
  const area = useRef<HTMLTextAreaElement>(null);
  const canvas = useRef<HTMLCanvasElement>(null);
  const t = tpl.data;
  const text = zpl ?? t?.zpl ?? "";
  const dirty = t != null && zpl != null && zpl !== t.zpl;
  const isDouble = t?.type === "Normal doble";
  const fields = isDouble ? [...FIELDS.filter((f) => f !== "DATAMATRIX"), ...FIELDS.filter((f) => f !== "DATAMATRIX").map((f) => f + "_2")]
    : t?.type === "RFID" ? FIELDS : FIELDS.filter((f) => f !== "DATAMATRIX");

  useEffect(() => {
    if (!t || !canvas.current) return;
    const values = { ...fieldValues(SAMPLES[sample]), ...(isDouble ? fieldValues(SAMPLES[(sample + 1) % SAMPLES.length], "_2") : {}) };
    const filled = fillTemplate(text, values);
    try {
      const pv = drawZpl(canvas.current, filled.zpl);
      setWarn([...designWarnings(text, t.type, filled.unknown), ...pv.warnings]);
    } catch (e) { setWarn([`No se pudo dibujar: ${(e as Error).message}`]); }
  }, [text, sample, t, isDouble]);

  const insert = (f: string) => {
    const el = area.current; if (!el) return;
    el.focus(); el.setRangeText(`{${f}}`, el.selectionStart, el.selectionEnd, "end"); setZpl(el.value);
  };
  const saveVersion = async () => {
    setErr(null);
    try { await post(`/label-templates/${id}/versions`, { zpl: text, note }); setZpl(null); setNote(""); setMsg("Guardado. Los TC lo usarán desde su próxima sincronización."); tpl.reload(); }
    catch (e) { setErr(String((e as Error).message)); }
  };
  const restore = async (v: number) => {
    if (!ask(`¿Volver a la versión ${v}? Se guarda como una versión nueva.`)) return;
    try { await post(`/label-templates/${id}/restore`, { v }); setZpl(null); setMsg(`Se volvió a la versión ${v}.`); tpl.reload(); }
    catch (e) { setErr(String((e as Error).message)); }
  };
  const importFile = (f: File) => f.text().then((s) => { setZpl(s.replace(/^\ufeff/, "")); setMsg(`Importado ${f.name}. Revise la vista previa y guarde.`); });
  const downloadZpl = () => {
    if (window.self !== window.top) { setMsg("En esta vista previa no se pueden descargar archivos; en GitHub Pages o en el servidor sí."); return; }
    const a = document.createElement("a"); a.href = URL.createObjectURL(new Blob([text], { type: "text/plain" })); a.download = `${id}.zpl`; a.click();
  };

  if (!t) return <><a href="#/disenos">← Diseños</a><Err msg={tpl.error} /></>;
  return (
    <>
      <a href="#/disenos">← Diseños</a>
      <div className="row" style={{ marginTop: 6 }}>
        <h1 style={{ margin: 0 }}>{t.layout} · {t.size} · {t.type}</h1>
        <span className={`badge ${TYPE_BADGE[t.type]}`}>{t.type}</span>
        <span className="muted">v{t.version} activa · 300 DPI{dirty ? " · cambios sin guardar" : ""}</span>
        <span style={{ flex: 1 }} />
        <label className="button secondary">Importar .zpl<input type="file" accept=".zpl,.txt,.prn" hidden onChange={(e) => { const f = e.target.files?.[0]; if (f) importFile(f); e.target.value = ""; }} /></label>
        <button className="secondary" onClick={downloadZpl}>Descargar .zpl</button>
        <button className="secondary" onClick={() => setMsg(DEMO ? "En la demo no se imprime: el navegador no puede llegar a la impresora. En la web real lo manda el servidor a la IP que elija." : "Pronto.")}>Probar en impresora…</button>
        <button className="secondary" disabled={!dirty} onClick={() => setZpl(null)}>Descartar</button>
      </div>
      {msg && <div className="ok">{msg}</div>}
      <Err msg={err} />
      <div className="ed">
        <div>
          <div className="muted">Campos (clic para insertarlo donde está el cursor):</div>
          <div>{fields.map((f) => <span key={f} className="fchip" onClick={() => insert(f)}>{`{${f}}`}</span>)}</div>
          <textarea ref={area} className="zpl" spellCheck={false} value={text} onChange={(e) => setZpl(e.target.value)} />
          <div className="muted">
            Los pone la app con los ajustes de cada impresora y no se editan aquí: {AUTO_FIELDS.map((f) => <code key={f}>{`{${f}} `}</code>)}
            · Una línea cuyos campos vienen vacíos no se imprime (por ejemplo el 2º precio).
          </div>
          <div className="row" style={{ marginTop: 10 }}>
            <input className="grow" placeholder="Nota del cambio (qué cambió y por qué)" value={note} onChange={(e) => setNote(e.target.value)} />
            <button disabled={!dirty} onClick={saveVersion}>Guardar como v{t.version + 1}</button>
          </div>
        </div>
        <div>
          <div className="pv">
            <div className="row" style={{ marginBottom: 8 }}>
              <b>Vista previa</b><span className="muted">con datos de</span>
              <select value={sample} onChange={(e) => setSample(Number(e.target.value))}>{SAMPLES.map((s, i) => <option key={i} value={i}>{s.name}</option>)}</select>
            </div>
            <canvas ref={canvas} className="label" />
            <div className="muted">Aproximada: la letra de la Zebra es parecida, no igual. El recuadro es el borde de la etiqueta.</div>
            {warn.length > 0 && <div className="warn">{warn.map((w, i) => <div key={i}>⚠ {w}</div>)}</div>}
          </div>
          <div className="panel">
            <b>Versiones</b>
            {t.versions.map((v) => (
              <div key={v.v} className={`hv ${v.v === t.version ? "cur" : ""}`}>
                <b>v{v.v}{v.v === t.version ? " (activa)" : ""}</b> · {v.by} · {v.at ? fmt(v.at) : "—"}
                <div className="muted">{v.note}</div>
                {v.v !== t.version && <div><a onClick={() => { setZpl(v.zpl); setMsg(`Viendo la versión ${v.v} en el editor (sin guardar).`); }}>Ver</a> · <a onClick={() => restore(v.v)}>Volver a esta</a></div>}
              </div>
            ))}
          </div>
        </div>
      </div>
    </>
  );
}

export default function App() {
  const route = useRoute();
  const [page, id] = route;
  const nav = [["", "Panel"], ["reporte", "📊 Reporte semanal"], ["conteos", "Conteos"], ["historial", "Historial de conteos"], ["sites", "Tiendas y bodegas"], ["products", "Productos"], ["disenos", "🏷️ Diseños de etiqueta"], ["app", "📱 Descargar app"]];
  const isCounts = page === "conteos" || page === "sessions";   // old #/sessions links keep working
  return (
    <div className="layout">
      <nav>
        <div className="brand"><Logo size={36} /><span>ASW-RFID</span></div>
        {nav.map(([p, label]) => <a key={p} href={`#/${p}`} className={(isCounts ? "conteos" : page ?? "") === p ? "active" : ""}>{label}</a>)}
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
        {isCounts && id ? <SessionDetail id={Number(id)} />
          : isCounts ? <Sessions />
          : page === "reporte" && id === "tienda" ? <StoreReport id={Number(route[2])} />
          : page === "reporte" ? <WeeklyReport />
          : page === "historial" ? <History />
          : page === "sites" ? <Sites />
          : page === "products" ? <Products />
          : page === "disenos" && id ? <DesignEditor id={id} />
          : page === "disenos" ? <Designs />
          : page === "app" ? <DownloadApp />
          : <Dashboard />}
      </main>
    </div>
  );
}
