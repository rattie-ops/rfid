import { useEffect, useMemo, useState } from "react";
import { CountSession, DashRow, Product, Result, Site, fileUrl, get, post, upload } from "./api";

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

const fmt = (d: string | null) => (d ? new Date(d).toLocaleString() : "—");

function Status({ s }: { s: string }) {
  return <span className={`badge st-${s}`}>{s}</span>;
}

function Err({ msg }: { msg: string | null }) {
  return msg ? <div className="error">{msg}</div> : null;
}

// ------------------------------------------------------------------ pages
function Dashboard() {
  const { data, error } = useLoad<DashRow[]>("/dashboard", [], 15000);
  return (
    <>
      <h1>Dashboard</h1>
      <Err msg={error} />
      <div className="cards">
        {data?.map((r) => (
          <div className="card" key={r.site_id}>
            <div className="muted">{r.type} · {r.system}</div>
            <h3>{r.site}</h3>
            <div className="big">{r.last_accuracy_pct == null ? "—" : `${r.last_accuracy_pct}%`}</div>
            <div className="muted">accuracy, last count {fmt(r.last_count)}</div>
            <div>{r.open_sessions} open session(s)</div>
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
      const { id } = await post<{ id: number }>("/sessions", { site_id: siteId, name: name || `Count ${new Date().toLocaleDateString()}`, zone_ids: zones });
      location.hash = `#/sessions/${id}`;
    } catch (e) { setErr(String((e as Error).message)); }
  };

  return (
    <>
      <h1>Count sessions</h1>
      <div className="panel row">
        <select value={siteId} onChange={(e) => { setSiteId(Number(e.target.value) || ""); setZones([]); }}>
          <option value="">Site…</option>
          {sites.data?.map((s) => <option key={s.id} value={s.id}>{s.code} — {s.name}</option>)}
        </select>
        <input placeholder="Session name" value={name} onChange={(e) => setName(e.target.value)} />
        {site && site.zones.length > 0 && (
          <span className="zones">
            {site.zones.map((z) => (
              <label key={z.id}>
                <input type="checkbox" checked={zones.includes(z.id)}
                  onChange={(e) => setZones(e.target.checked ? [...zones, z.id] : zones.filter((x) => x !== z.id))} />
                {z.code}
              </label>
            ))}
            <span className="muted">(none = whole site)</span>
          </span>
        )}
        <button disabled={!siteId} onClick={create}>New session</button>
      </div>
      <Err msg={err ?? sessions.error} />
      <table>
        <thead><tr><th>#</th><th>Name</th><th>Site</th><th>Status</th><th className="num">Unique EPCs</th><th className="num">Expected</th><th className="num">Progress</th><th>Created</th></tr></thead>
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
      <a href="#/sessions">← Sessions</a>
      <h1>{s.name} <Status s={s.status} /></h1>
      <div className="muted">{s.site} · source: {s.site_system} · created {fmt(s.created_at)} · closed {fmt(s.closed_at)}</div>

      <div className="cards">
        <div className="card"><div className="muted">Unique EPCs read</div><div className="big">{s.unique_epcs}</div></div>
        <div className="card"><div className="muted">Expected units</div><div className="big">{s.expected_units}</div></div>
        <div className="card"><div className="muted">Read vs expected</div><div className="big">{s.progress_pct == null ? "—" : `${s.progress_pct}%`}</div>
          <div className="bar"><div style={{ width: `${Math.min(100, s.progress_pct ?? 0)}%` }} /></div></div>
        <div className="card"><div className="muted">Unknown tags</div><div className="big">{s.unknown_epcs}</div></div>
      </div>

      <div className="panel row">
        {live(s) && (
          <>
            <label className="button secondary">Import expected CSV
              <input type="file" accept=".csv" hidden onChange={(e) => e.target.files?.[0] && act(() => upload(`/sessions/${id}/expected/import`, e.target.files![0]), (r) => `Loaded ${r.lines} lines, ${r.unmatched_count} unmatched item(s)`)} />
            </label>
            {s.site_system !== "csv" && <button className="secondary" onClick={() => act(() => post(`/sessions/${id}/expected/pull`), (r) => `Pulled ${r.lines} lines from ${s.site_system}`)}>Pull expected from {s.site_system}</button>}
            <button onClick={() => confirm("Close the session and reconcile?") && act(() => post(`/sessions/${id}/close`), (r) => `Reconciled: accuracy ${r.accuracy_pct ?? "—"}%, over ${r.over}, under ${r.under}`)}>Close & reconcile</button>
          </>
        )}
        {s.status === "closed" && (
          <>
            <button className="secondary" onClick={() => act(() => post(`/sessions/${id}/reopen`), () => "Reopened for recount")}>Reopen to recount</button>
            <button onClick={() => confirm("Approve all variances?") && act(() => post(`/sessions/${id}/approve`, { user: "web" }), () => "Approved")}>Approve</button>
          </>
        )}
        {s.status === "approved" && <button onClick={() => act(() => post(`/sessions/${id}/post`), (r) => r.message ?? r.filename ?? `Posted (${r.status_code ?? "ok"})`)}>Post to {s.site_system}</button>}
        {showResults && <a className="button secondary" href={fileUrl(`/sessions/${id}/results.csv`)}>Export CSV</a>}
      </div>
      {msg && <div className="ok">{msg}</div>}
      <Err msg={err} />

      {showResults && (
        <>
          <div className="row">
            <h2>Results</h2>
            <label><input type="checkbox" checked={onlyVar} onChange={(e) => setOnlyVar(e.target.checked)} /> only variances</label>
            <input placeholder="Filter SKU / GTIN / zone" value={filter} onChange={(e) => setFilter(e.target.value)} />
            <span className="muted">expected {totals.e} · counted {totals.c} · <span className="pos">+{totals.o}</span> · <span className="neg">−{totals.u}</span></span>
          </div>
          <table>
            <thead><tr><th>Zone</th><th>SKU</th><th>Description</th><th>Color</th><th>Size</th><th>GTIN</th><th className="num">Expected</th><th className="num">Counted</th><th className="num">Variance</th></tr></thead>
            <tbody>
              {rows.map((r) => (
                <tr key={r.id}>
                  <td>{r.zone ?? ""}</td><td>{r.sku ?? "?"}</td><td>{r.description}</td><td>{r.color}</td><td>{r.size}</td><td className="mono">{r.gtin}</td>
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
  const [f, setF] = useState({ code: "", name: "", type: "store", system: "csv", external_id: "" });
  const [zone, setZone] = useState<Record<number, { code: string; name: string }>>({});
  const [err, setErr] = useState<string | null>(null);
  const run = async (fn: () => Promise<unknown>) => { setErr(null); try { await fn(); sites.reload(); } catch (e) { setErr(String((e as Error).message)); } };
  return (
    <>
      <h1>Sites & zones</h1>
      <div className="panel row">
        <input placeholder="Code" value={f.code} onChange={(e) => setF({ ...f, code: e.target.value })} />
        <input placeholder="Name" value={f.name} onChange={(e) => setF({ ...f, name: e.target.value })} />
        <select value={f.type} onChange={(e) => setF({ ...f, type: e.target.value })}><option>store</option><option>warehouse</option></select>
        <select value={f.system} onChange={(e) => setF({ ...f, system: e.target.value })}>
          <option value="csv">CSV (manual)</option><option value="oracle_wms">Oracle WMS</option><option value="retail_pro">Retail Pro</option>
        </select>
        <input placeholder="Facility code / store no." value={f.external_id} onChange={(e) => setF({ ...f, external_id: e.target.value })} />
        <button disabled={!f.code || !f.name} onClick={() => run(() => post("/sites", { ...f, external_id: f.external_id || null }))}>Add site</button>
      </div>
      <Err msg={err ?? sites.error} />
      {sites.data?.map((s) => (
        <div className="panel" key={s.id}>
          <h3>{s.code} — {s.name} <span className="muted">({s.type}, {s.system}{s.external_id ? `, ${s.external_id}` : ""})</span></h3>
          <div className="chips">{s.zones.map((z) => <span className="chip" key={z.id} title={z.name}>{z.code}</span>)}</div>
          <div className="row">
            <input placeholder="Zone / location code" value={zone[s.id]?.code ?? ""} onChange={(e) => setZone({ ...zone, [s.id]: { ...zone[s.id], code: e.target.value } })} />
            <input placeholder="Zone name" value={zone[s.id]?.name ?? ""} onChange={(e) => setZone({ ...zone, [s.id]: { ...zone[s.id], name: e.target.value } })} />
            <button className="secondary" disabled={!zone[s.id]?.code} onClick={() => run(() => post(`/sites/${s.id}/zones`, { code: zone[s.id].code, name: zone[s.id].name || zone[s.id].code }))}>Add zone</button>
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
      <h1>Products & tags</h1>
      <div className="panel row">
        <label className="button">Import product master CSV
          <input type="file" accept=".csv" hidden onChange={async (e) => {
            const f = e.target.files?.[0]; if (!f) return;
            const r = await upload<{ imported: number; errors: string[] }>("/products/import", f);
            setMsg(`Imported ${r.imported}. ${r.errors.length ? "Errors: " + r.errors.join("; ") : ""}`); list.reload();
          }} />
        </label>
        <span className="muted">columns: gtin, sku, style, color, size, description, oracle_item, retailpro_upc</span>
      </div>
      {msg && <div className="ok">{msg}</div>}
      <div className="panel row">
        <input className="mono wide" placeholder="Decode an EPC (hex)" value={epc} onChange={(e) => setEpc(e.target.value)} />
        <button className="secondary" onClick={() => get(`/epc/${epc.trim()}`).then(setDecoded).catch((e) => setDecoded(String(e)))}>Decode</button>
        {decoded != null && <pre>{JSON.stringify(decoded, null, 2)}</pre>}
      </div>
      <input placeholder="Search SKU / GTIN / description" value={q} onChange={(e) => setQ(e.target.value)} />
      <table>
        <thead><tr><th>SKU</th><th>Style</th><th>Color</th><th>Size</th><th>Description</th><th>GTIN</th><th>Oracle item</th><th>Retail Pro UPC</th></tr></thead>
        <tbody>{list.data?.map((p) => <tr key={p.gtin}><td>{p.sku}</td><td>{p.style}</td><td>{p.color}</td><td>{p.size}</td><td>{p.description}</td><td className="mono">{p.gtin}</td><td>{p.oracle_item}</td><td>{p.retailpro_upc}</td></tr>)}</tbody>
      </table>
    </>
  );
}

export default function App() {
  const route = useRoute();
  const [page, id] = route;
  const nav = [["", "Dashboard"], ["sessions", "Sessions"], ["sites", "Sites"], ["products", "Products"]];
  return (
    <div className="layout">
      <nav>
        <div className="brand">RFID Inventory</div>
        {nav.map(([p, label]) => <a key={p} href={`#/${p}`} className={(page ?? "") === p ? "active" : ""}>{label}</a>)}
      </nav>
      <main>
        {page === "sessions" && id ? <SessionDetail id={Number(id)} />
          : page === "sessions" ? <Sessions />
          : page === "sites" ? <Sites />
          : page === "products" ? <Products />
          : <Dashboard />}
      </main>
    </div>
  );
}
