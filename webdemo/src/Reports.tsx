// "Reporte semanal" (live from the server) and "Detalle de tienda". Same rules as the weekly Excel report:
// exactitud = 1 − Σ|contado − esperado| ÷ Σ esperado (valid counts only), incompleto = contado < 50% del esperado.
import { useEffect, useMemo, useState } from "react";
import { get } from "./api";
import type { RCount, RData, RDetail, RStore } from "./reportData";

const DAY = 86400000;
const C = { green: "#1A8754", blue: "#1D4F8C", orange: "#E08A2E", red: "#CC3A2F", purple: "#6B3FA0", gold: "#E5A823", navy: "#13294B" };
const MES = ["ene", "feb", "mar", "abr", "may", "jun", "jul", "ago", "sep", "oct", "nov", "dic"];
const f0 = (n: number) => Math.round(n).toLocaleString("en-US");
const d1 = (d: Date) => `${d.getDate()} ${MES[d.getMonth()]}`;
const dmy = (d: Date) => `${d.getDate()} ${MES[d.getMonth()]} ${d.getFullYear()}`;
const p2 = (n: number) => String(n).padStart(2, "0");
/** yyyy-mm-dd in local time (toISOString would shift to UTC). */
const iso = (d: Date) => `${d.getFullYear()}-${p2(d.getMonth() + 1)}-${p2(d.getDate())}`;
/** dd/mm/aaaa hh:mm (day first, whatever the browser's locale). */
const dt = (s: string, withYear = true, withTime = true) => { const d = new Date(s);
  return `${p2(d.getDate())}/${p2(d.getMonth() + 1)}${withYear ? "/" + d.getFullYear() : ""}${withTime ? ` ${p2(d.getHours())}:${p2(d.getMinutes())}` : ""}`; };

type Settings = { meta: number; dias: number; comment: string };
const SKEY = "asw-report-settings";
function loadSettings(): Settings {
  try { return { meta: 98, dias: 14, comment: "Las tiendas de Honduras y Guatemala manejan mercancía en bodegas externas.", ...JSON.parse(localStorage.getItem(SKEY) ?? "{}") }; }
  catch { return { meta: 98, dias: 14, comment: "" }; }
}

const valid = (c: RCount) => c.esperado > 0 && c.contado >= 0.5 * c.esperado;
function accuracy(rows: RCount[]): number | null {
  const v = rows.filter(valid);
  const e = v.reduce((a, c) => a + c.esperado, 0);
  return e ? (1 - v.reduce((a, c) => a + Math.abs(c.contado - c.esperado), 0) / e) * 100 : null;
}
const accColor = (a: number | null, meta: number) => (a == null ? "#9aa3b2" : a >= meta ? C.green : a >= 95 ? C.orange : C.red);

function useReportData() {
  const [data, setData] = useState<RData | null>(null);
  const [error, setError] = useState<string | null>(null);
  useEffect(() => { get<RData>("/reports/weekly").then(setData).catch((e) => setError(String(e.message))); }, []);
  return { data, error };
}

/** ▲/▼ vs previous period. pts = difference in points (percentages); otherwise relative %. */
function Delta({ a, b, pts, goodUp = true }: { a: number | null; b: number | null; pts?: boolean; goodUp?: boolean }) {
  if (a == null || b == null || (!pts && b === 0)) return null;
  const dv = pts ? a - b : ((a - b) / b) * 100;
  const good = dv >= 0 === goodUp;
  return <span className={`rp-dl ${good ? "up" : "dn"}`}>{dv >= 0 ? "▲" : "▼"} {Math.abs(dv).toFixed(pts ? 1 : 0)}{pts ? " pts" : "%"}</span>;
}

function Kpi({ title, value, sub, color, valueColor, children }: { title: string; value: string; sub: string; color: string; valueColor?: string; children?: React.ReactNode }) {
  return (
    <div className="rp-k" style={{ borderTopColor: color }}>
      <h4>{title}</h4>
      <div className="rp-v" style={{ color: valueColor }}>{value}</div>
      <div className="rp-s">{sub}</div>
      {children && <div className="rp-dlrow">{children} <span className="rp-vs">vs período anterior</span></div>}
    </div>
  );
}

// ------------------------------------------------------------------ Reporte semanal
type Period = "semana" | "mes" | "4sem" | "custom";

export function WeeklyReport() {
  const { data, error } = useReportData();
  const [st, setSt] = useState<Settings>(loadSettings);
  const [showCfg, setShowCfg] = useState(false);
  const [period, setPeriod] = useState<Period>("semana");
  const today = useMemo(() => { const d = new Date(); d.setHours(23, 59, 59, 999); return d; }, []);
  const [from, setFrom] = useState(iso(new Date(today.getTime() - 6 * DAY)));
  const [to, setTo] = useState(iso(today));
  const [pais, setPais] = useState("");
  const [marca, setMarca] = useState("");
  const [allOverdue, setAllOverdue] = useState(false);
  useEffect(() => { try { localStorage.setItem(SKEY, JSON.stringify(st)); } catch { /* blocked */ } }, [st]);

  // Period [start, end) and the previous one of the same length.
  const [start, end] = useMemo(() => {
    if (period === "custom") { const s = new Date(from + "T00:00:00"); const e = new Date(to + "T00:00:00"); return [s, new Date(e.getTime() + DAY)]; }
    const len = period === "semana" ? 7 : period === "4sem" ? 28 : 30;
    const e = new Date(today); e.setHours(0, 0, 0, 0); const e2 = new Date(e.getTime() + DAY);
    return [new Date(e2.getTime() - len * DAY), e2];
  }, [period, from, to, today]);
  const len = end.getTime() - start.getTime();
  const pStart = new Date(start.getTime() - len);

  const R = useMemo(() => {
    if (!data) return null;
    const stores = data.stores.filter((s) => (!pais || s.pais === pais) && (!marca || s.marca === marca));
    const ids = new Set(stores.map((s) => s.id));
    const byId = new Map(data.stores.map((s) => [s.id, s]));
    const counts = data.counts.filter((c) => ids.has(c.store_id));
    const inRange = (a: Date, b: Date) => counts.filter((c) => { const t = new Date(c.fecha).getTime(); return t >= a.getTime() && t < b.getTime(); });
    const cur = inRange(start, end), prev = inRange(pStart, start);
    const lastBy = new Map<number, Date>();
    for (const c of counts) { const t = new Date(c.fecha); const l = lastBy.get(c.store_id); if (!l || t > l) lastBy.set(c.store_id, t); }
    const daysSince = (id: number) => { const l = lastBy.get(id); return l ? Math.floor((today.getTime() - l.getTime()) / DAY) : null; };
    const never = stores.filter((s) => !lastBy.has(s.id));
    const overdue = stores.filter((s) => (daysSince(s.id) ?? -1) > st.dias).sort((a, b) => (daysSince(b.id) ?? 0) - (daysSince(a.id) ?? 0));
    const upToDate = stores.length - overdue.length - never.length;
    const incomplete = (rows: RCount[]) => rows.filter((c) => !valid(c));
    // weekly series: 9 weeks ending at the end of the period
    const weeks = Array.from({ length: 9 }, (_, i) => {
      const we = new Date(end.getTime() - (8 - i) * 7 * DAY); const ws = new Date(we.getTime() - 7 * DAY);
      const rows = inRange(ws, we); return { label: d1(ws), n: rows.length, acc: accuracy(rows) };
    });
    const buckets = [
      { k: "0–7 días", c: C.green, n: stores.filter((s) => { const d = daysSince(s.id); return d != null && d <= 7; }).length },
      { k: `8–${st.dias} días`, c: C.blue, n: stores.filter((s) => { const d = daysSince(s.id); return d != null && d > 7 && d <= st.dias; }).length },
      { k: `${st.dias + 1}–30 días`, c: C.orange, n: stores.filter((s) => { const d = daysSince(s.id); return d != null && d > st.dias && d <= 30; }).length },
      { k: "Más de 30 días", c: C.red, n: stores.filter((s) => (daysSince(s.id) ?? -1) > 30).length },
      { k: "Nunca contadas", c: C.purple, n: never.length },
    ];
    const group = (rows: RCount[], key: (s: RStore) => string) => {
      const m = new Map<string, RCount[]>();
      for (const c of rows) { const k = key(byId.get(c.store_id)!); m.set(k, [...(m.get(k) ?? []), c]); }
      return m;
    };
    const pc = group(cur, (s) => s.pais), pp = group(prev, (s) => s.pais);
    const paises = [...pc.entries()].map(([k, v]) => ({ k, a: accuracy(v), b: pp.has(k) ? accuracy(pp.get(k)!) : null }))
      .filter((x) => x.a != null).sort((x, y) => (y.a ?? 0) - (x.a ?? 0));
    const mc = group(cur, (s) => s.marca), mp = group(prev, (s) => s.marca);
    const marcas = [...mc.entries()].map(([k, v]) => ({ k, a: accuracy(v), b: mp.has(k) ? accuracy(mp.get(k)!) : null }))
      .filter((x) => x.a != null).sort((x, y) => (y.a ?? 0) - (x.a ?? 0));
    const ps = group(cur, (s) => String(s.id));
    const worst = [...ps.entries()].map(([k, v]) => ({ s: byId.get(Number(k))!, a: accuracy(v) }))
      .filter((x) => x.a != null).sort((x, y) => (x.a ?? 0) - (y.a ?? 0)).slice(0, 10);
    const incs = incomplete(cur).sort((a, b) => b.fecha.localeCompare(a.fecha)).map((c) => ({
      c, s: byId.get(c.store_id)!,
      recontado: counts.some((x) => x.store_id === c.store_id && x.fecha > c.fecha && valid(x)),
    }));
    return { stores, never, overdue, upToDate, daysSince, lastBy, cur, prev, incomplete, weeks, buckets, paises, marcas, worst, incs };
  }, [data, pais, marca, start, end, st.dias, today]);  // eslint-disable-line react-hooks/exhaustive-deps

  const countries = useMemo(() => [...new Set((data?.stores ?? []).map((s) => s.pais))].sort(), [data]);
  const brands = useMemo(() => [...new Set((data?.stores ?? []).filter((s) => !pais || s.pais === pais).map((s) => s.marca))].sort(), [data, pais]);

  if (error) return <div className="error">{error}</div>;
  if (!data || !R) return <div className="muted">Cargando reporte…</div>;

  const units = (rows: RCount[]) => rows.reduce((a, c) => a + c.contado, 0);
  const ac = accuracy(R.cur), ap = accuracy(R.prev);
  const total = R.stores.length;
  const lastDay = new Date(end.getTime() - DAY);
  const openStore = (s: RStore) => { location.hash = `#/reporte/tienda/${s.id}`; };

  const exportCsv = () => {
    const head = ["País", "Marca", "Tienda", "Fecha", "Esperado", "Contado", "Diferencia", "Exactitud %", "Estado"];
    const byId = new Map(data.stores.map((s) => [s.id, s]));
    const lines = R.cur.map((c) => { const s = byId.get(c.store_id)!; return [s.pais, s.marca, s.tienda, c.fecha.slice(0, 16).replace("T", " "), c.esperado, c.contado, c.contado - c.esperado,
      valid(c) ? ((1 - Math.abs(c.contado - c.esperado) / c.esperado) * 100).toFixed(1) : "", valid(c) ? "Válido" : "Incompleto"]; });
    const csv = [head, ...lines].map((r) => r.map((v) => `"${String(v).replace(/"/g, '""')}"`).join(",")).join("\r\n");
    const a = document.createElement("a");
    a.href = URL.createObjectURL(new Blob(["\ufeff" + csv], { type: "text/csv" }));
    a.download = `reporte_conteos_${iso(start)}_${iso(lastDay)}.csv`;
    document.body.appendChild(a); a.click(); a.remove();
  };

  const overdueRows: [RStore, number | null][] = [...R.never.map((s) => [s, null] as [RStore, null]), ...R.overdue.map((s) => [s, R.daysSince(s.id)] as [RStore, number | null])];

  return (
    <div className="rp">
      <div className="rp-hero">
        <h1>Reporte de Conteos RFID ASW</h1>
        <p><b>{R.overdue.length}</b> de <b>{total}</b> tiendas llevan más de {st.dias} días sin conteo{R.never.length > 0 && <> y <b>{R.never.length}</b> nunca se han contado</>}. La exactitud del período es{" "}
          <b>{ac == null ? "—" : `${ac.toFixed(1)}%`}</b>{ac != null && ap != null && <> ({ac >= ap ? "▲" : "▼"} {Math.abs(ac - ap).toFixed(1)} pts vs el período anterior)</>} frente a una meta de {st.meta.toFixed(1)}%.</p>
        <small>Conteos del {dmy(start)} al {dmy(lastDay)} · días sin conteo calculados a hoy</small>
      </div>

      <div className="rp-bar no-print">
        <div><div className="rp-lab">Período</div>
          <div className="rp-seg">{([["semana", "Semana"], ["mes", "Mes"], ["4sem", "4 semanas"], ["custom", "Personalizado"]] as [Period, string][]).map(([k, l]) =>
            <button key={k} className={period === k ? "on" : ""} onClick={() => setPeriod(k)}>{l}</button>)}</div></div>
        {period === "custom" && <div><div className="rp-lab">Desde – hasta</div><input type="date" value={from} onChange={(e) => setFrom(e.target.value)} /> <input type="date" value={to} onChange={(e) => setTo(e.target.value)} /></div>}
        <div><div className="rp-lab">País</div><select value={pais} onChange={(e) => { setPais(e.target.value); setMarca(""); }}><option value="">Todos los países</option>{countries.map((c) => <option key={c}>{c}</option>)}</select></div>
        <div><div className="rp-lab">Marca</div><select value={marca} onChange={(e) => setMarca(e.target.value)}><option value="">Todas las marcas</option>{brands.map((b) => <option key={b}>{b}</option>)}</select></div>
        <button className="secondary" onClick={() => { setPais(""); setMarca(""); }}>Limpiar filtros</button>
        <span className="grow" />
        <button className="secondary" onClick={() => setShowCfg(!showCfg)}>⚙ Meta {st.meta}% · vencida {st.dias} días</button>
        <button onClick={exportCsv}>Exportar Excel</button>
        <button onClick={() => window.print()}>Exportar PDF</button>
        {showCfg && <div className="rp-cfg">
          <label>Meta de exactitud (%) <input type="number" step="0.1" min="50" max="100" value={st.meta} onChange={(e) => setSt({ ...st, meta: Number(e.target.value) || 98 })} /></label>
          <label>Tienda vencida después de (días) <input type="number" min="1" max="90" value={st.dias} onChange={(e) => setSt({ ...st, dias: Number(e.target.value) || 14 })} /></label>
        </div>}
      </div>

      <div className="rp-kpis">
        <Kpi title="CONTEOS REALIZADOS" value={f0(R.cur.length)} sub="En el período" color={C.blue}><Delta a={R.cur.length} b={R.prev.length} /></Kpi>
        <Kpi title="UNIDADES CONTADAS" value={f0(units(R.cur))} sub="Suma de unidades escaneadas" color="#2E86C1"><Delta a={units(R.cur)} b={units(R.prev)} /></Kpi>
        <Kpi title="EXACTITUD RFID" value={ac == null ? "—" : `${ac.toFixed(1)}%`} sub={`Meta ${st.meta.toFixed(1)}% · sin incompletos`} color={C.green} valueColor={accColor(ac, st.meta)}><Delta a={ac} b={ap} pts /></Kpi>
        <Kpi title="TIENDAS AL DÍA" value={total ? `${((R.upToDate / total) * 100).toFixed(1)}%` : "—"} sub={`Contadas en los últimos ${st.dias} días`} color="#17A2A2" valueColor={C.orange} />
        <Kpi title="TIENDAS VENCIDAS" value={String(R.overdue.length)} sub={`Último conteo hace más de ${st.dias} días`} color={C.red} valueColor={C.red} />
        <Kpi title="NUNCA CONTADAS" value={String(R.never.length)} sub="Tiendas activas sin ningún conteo" color={C.purple} valueColor={C.purple} />
        <Kpi title="CONTEOS INCOMPLETOS" value={String(R.incomplete(R.cur).length)} sub="Menos del 50% de lo esperado" color={C.orange} valueColor={C.orange}><Delta a={R.incomplete(R.cur).length} b={R.incomplete(R.prev).length} goodUp={false} /></Kpi>
      </div>

      <div className="rp-g3">
        <div className="rp-p"><h3>Conteos y exactitud por semana</h3><div className="rp-sub">Barras: conteos realizados · línea: exactitud RFID semanal · punteada: meta</div>
          <ComboChart weeks={R.weeks} meta={st.meta} /></div>
        <div className="rp-p"><h3>Antigüedad del último conteo</h3><div className="rp-sub">Todas las tiendas activas, también las que nunca se contaron</div>
          <div className="rp-bigline">{R.upToDate} / {total} <span>tiendas contadas en los últimos {st.dias} días</span></div>
          <div className="rp-stack">{R.buckets.filter((b) => b.n > 0).map((b) => <div key={b.k} style={{ flex: b.n, background: b.c }}>{b.n}</div>)}</div>
          {R.buckets.map((b) => <div key={b.k} className="rp-leg"><i style={{ background: b.c }} /><span className="grow">{b.k}</span><b>{b.n}</b><span className="rp-pct">{total ? ((b.n / total) * 100).toFixed(1) : 0}%</span></div>)}
        </div>
      </div>

      <div className="rp-p" style={{ marginTop: 16 }}>
        <h3>Tiendas vencidas y nunca contadas</h3>
        <div className="rp-sub">{overdueRows.length} tiendas · primero las nunca contadas, luego de mayor a menor atraso · toque una tienda para ver su detalle</div>
        <table className="rp-t"><thead><tr><th>País</th><th>Marca</th><th>Tienda</th><th>Último conteo</th><th className="num">Días sin conteo</th></tr></thead>
          <tbody>{(allOverdue ? overdueRows : overdueRows.slice(0, 12)).map(([s, d]) => (
            <tr key={s.id} className="link" onClick={() => openStore(s)}><td>{s.pais}</td><td>{s.marca}</td><td className="rp-lnk">{s.tienda}</td>
              <td>{d == null ? "Nunca" : dmy(R.lastBy.get(s.id)!)}</td>
              <td className="num"><span className="rp-pill" style={{ background: d == null ? C.purple : C.red }}>{d == null ? "Nunca" : d}</span></td></tr>))}
            {overdueRows.length === 0 && <tr><td colSpan={5} className="muted">Todas las tiendas están al día.</td></tr>}</tbody></table>
        {overdueRows.length > 12 && <button className="secondary no-print" style={{ marginTop: 8 }} onClick={() => setAllOverdue(!allOverdue)}>{allOverdue ? "Ver menos" : `Ver las ${overdueRows.length}`}</button>}
      </div>

      <div className="rp-g2">
        <div className="rp-p"><h3>Top 10 tiendas con peor exactitud</h3><div className="rp-sub">En el período · toque una tienda para ver su detalle</div>
          <textarea className="rp-comment" value={st.comment} placeholder="Comentario (opcional)" onChange={(e) => setSt({ ...st, comment: e.target.value })} />
          {R.worst.map(({ s, a }) => (
            <div key={s.id} className="rp-hb" onClick={() => openStore(s)}>
              <span className="rp-lnk">{s.tienda} · {s.pais}</span>
              <div className="rp-hbtrack"><div style={{ width: `${Math.max(2, (((a ?? 0) - 30) / 70) * 100)}%`, background: accColor(a, st.meta) }} /><i style={{ left: `${((st.meta - 30) / 70) * 100}%` }} /></div>
              <b>{a?.toFixed(1)}%</b>
            </div>))}
          {R.worst.length === 0 && <div className="muted">Sin conteos en el período.</div>}
        </div>
        <div className="rp-p"><h3>Exactitud por país · cambio vs período anterior</h3><div className="rp-sub">Punto de color: período · círculo gris: período anterior · toque un país para filtrar</div>
          <DotPlot rows={R.paises} meta={st.meta} onClick={(k) => { setPais(k); setMarca(""); }} /></div>
      </div>

      <div className="rp-g2">
        <div className="rp-p"><h3>Conteos incompletos a revisar</h3><div className="rp-sub">Menos del 50% de lo esperado · pasan a "Recontado" solos cuando la tienda vuelve a contar · no entran en la exactitud</div>
          <table className="rp-t"><thead><tr><th>Tienda</th><th>País</th><th>Fecha</th><th className="num">Esperado</th><th className="num">Contado</th><th>Estado</th></tr></thead>
            <tbody>{R.incs.map(({ c, s, recontado }) => (
              <tr key={c.id} className="link" onClick={() => openStore(s)}><td className="rp-lnk">{s.tienda}</td><td>{s.pais}</td><td>{dt(c.fecha, false)}</td>
                <td className="num">{f0(c.esperado)}</td><td className="num">{f0(c.contado)}</td>
                <td><span className="rp-pill" style={{ background: recontado ? C.green : C.orange }}>{recontado ? "Recontado ✓" : "Pendiente"}</span></td></tr>))}
              {R.incs.length === 0 && <tr><td colSpan={6} className="muted">No hay conteos incompletos en el período.</td></tr>}</tbody></table>
        </div>
        <div className="rp-p"><h3>Exactitud por marca</h3><div className="rp-sub">Con los filtros aplicados · cambio vs período anterior</div>
          <DotPlot rows={R.marcas} meta={st.meta} onClick={(k) => setMarca(k)} />
          <details className="rp-how"><summary>Cómo se calculan los indicadores</summary>
            <p><b>Exactitud RFID</b> = 1 − (suma de diferencias absolutas entre contado y esperado ÷ suma de lo esperado), solo con conteos válidos.</p>
            <p><b>Conteo incompleto</b>: contado menor al 50% de lo esperado. Se muestra aparte y no se usa en la exactitud.</p>
            <p><b>Tienda vencida</b>: su conteo más reciente es de hace más de {st.dias} días. <b>Nunca contada</b>: tienda activa sin ningún conteo.</p>
            <p><b>Período anterior</b>: el mismo número de días justo antes del período elegido.</p>
          </details>
        </div>
      </div>
    </div>
  );
}

function ComboChart({ weeks, meta }: { weeks: { label: string; n: number; acc: number | null }[]; meta: number }) {
  const W = 620, H = 250, L = 34, R = 44, T = 22, B = 34;
  const mx = Math.max(10, ...weeks.map((w) => w.n)) * 1.15;
  const bw = (W - L - R) / weeks.length;
  const accs = weeks.map((w) => w.acc).filter((a): a is number => a != null);
  const lo = Math.floor(Math.min(meta - 2, ...accs) / 5) * 5;
  const ay = (a: number) => T + (H - T - B) * (1 - (a - lo) / (100 - lo));
  const pts = weeks.map((w, i) => ({ x: L + i * bw + bw / 2, a: w.acc })).filter((p): p is { x: number; a: number } => p.a != null);
  return (
    <svg viewBox={`0 0 ${W} ${H}`} width="100%">
      {[0, 0.5, 1].map((f) => { const y = T + (H - T - B) * (1 - f); return <g key={f}><line x1={L} x2={W - R} y1={y} y2={y} stroke="#eef1f5" /><text x={L - 6} y={y + 4} fontSize="10" textAnchor="end" fill="#8a93a3">{Math.round(mx * f)}</text></g>; })}
      {weeks.map((w, i) => { const h = ((H - T - B) * w.n) / mx; const x = L + i * bw + bw * 0.2; const last = i === weeks.length - 1;
        return <g key={i}><rect x={x} y={H - B - h} width={bw * 0.6} height={h} rx="3" fill={last ? C.navy : "#BFCBDD"} />
          {w.n > 0 && <text x={x + bw * 0.3} y={H - B - 6} fontSize="10" fontWeight="700" textAnchor="middle" fill={last ? "#fff" : "#44506a"}>{w.n}</text>}
          <text x={x + bw * 0.3} y={H - B + 15} fontSize="10" textAnchor="middle" fill="#5b6577">{w.label}</text></g>; })}
      <line x1={L} x2={W - R} y1={ay(meta)} y2={ay(meta)} stroke={C.green} strokeDasharray="5 4" />
      <text x={L + 4} y={ay(meta) - 4} fontSize="10" fill={C.green}>Meta {meta}%</text>
      {[lo, (lo + 100) / 2, 100].map((v) => <text key={v} x={W - 6} y={ay(v) + 4} fontSize="10" textAnchor="end" fill="#c08a10">{v}%</text>)}
      <polyline fill="none" stroke={C.gold} strokeWidth="3" points={pts.map((p) => `${p.x},${ay(p.a)}`).join(" ")} />
      {pts.map((p) => <g key={p.x}><circle cx={p.x} cy={ay(p.a)} r="4.5" fill="#fff" stroke={C.gold} strokeWidth="2.5" />
        <text x={p.x} y={ay(p.a) - 9} fontSize="10" fontWeight="700" textAnchor="middle" fill="#9a6a00">{p.a.toFixed(1)}%</text></g>)}
    </svg>
  );
}

function DotPlot({ rows, meta, onClick }: { rows: { k: string; a: number | null; b: number | null }[]; meta: number; onClick: (k: string) => void }) {
  const W = 620, rowH = 28, L = 150, Rr = 110;
  const vals = rows.flatMap((r) => [r.a, r.b]).filter((v): v is number => v != null);
  const lo = Math.floor(Math.min(meta - 3, ...vals) / 5) * 5;
  const X = (a: number) => L + ((a - lo) / (100 - lo)) * (W - L - Rr);
  const H = 30 + rows.length * rowH;
  return (
    <svg viewBox={`0 0 ${W} ${H}`} width="100%">
      <line x1={X(meta)} x2={X(meta)} y1={16} y2={H - 4} stroke="#44506a" strokeDasharray="4 4" />
      <text x={X(meta)} y={11} fontSize="10" textAnchor="middle" fill="#5b6577">Meta {meta}%</text>
      {rows.map((r, i) => { const y = 30 + i * rowH; const a = r.a ?? 0; const c = accColor(a, meta);
        return <g key={r.k} style={{ cursor: "pointer" }} onClick={() => onClick(r.k)}>
          <text x={L - 10} y={y + 4} fontSize="11" textAnchor="end" fill="#1D5BA8">{r.k}</text>
          <line x1={L} x2={W - Rr} y1={y} y2={y} stroke="#eef1f5" />
          {r.b != null && <><line x1={X(r.b)} x2={X(a)} y1={y} y2={y} stroke={c} strokeWidth="2" opacity=".45" /><circle cx={X(r.b)} cy={y} r="5" fill="#fff" stroke="#9aa3b2" strokeWidth="1.5" /></>}
          <circle cx={X(a)} cy={y} r="7" fill={c} />
          <text x={Math.max(X(a), r.b != null ? X(r.b) : 0) + 12} y={y + 4} fontSize="11" fontWeight="700" fill="#1B2433">{a.toFixed(1)}%
            <tspan fontWeight="400" fill={r.b == null ? "#8a93a3" : a >= r.b ? C.green : C.red}> {r.b == null ? "sin dato anterior" : `${a >= r.b ? "▲" : "▼"}${Math.abs(a - r.b).toFixed(1)}`}</tspan></text>
        </g>; })}
    </svg>
  );
}

// ------------------------------------------------------------------ Detalle de tienda
export function StoreReport({ id }: { id: number }) {
  const { data, error } = useReportData();
  const st = loadSettings();
  const store = data?.stores.find((s) => s.id === id);
  const counts = useMemo(() => (data?.counts ?? []).filter((c) => c.store_id === id).sort((a, b) => a.fecha.localeCompare(b.fecha)), [data, id]);
  const last = counts[counts.length - 1];
  const [detail, setDetail] = useState<RDetail | null>(null);
  useEffect(() => { if (last) get<RDetail>(`/reports/count/${last.id}/detail`).then(setDetail).catch(() => setDetail(null)); }, [last]);

  if (error) return <div className="error">{error}</div>;
  if (!data) return <div className="muted">Cargando…</div>;
  if (!store) return <div className="error">Tienda no encontrada.</div>;

  const today = Date.now();
  const days = last ? Math.floor((today - new Date(last.fecha).getTime()) / DAY) : null;
  const la = last ? accuracy([last]) : null;
  const pa = accuracy(counts);
  // Position among all stores by accuracy (worst first).
  const ranking = data.stores.map((s) => ({ id: s.id, a: accuracy(data.counts.filter((c) => c.store_id === s.id)) })).filter((x) => x.a != null).sort((x, y) => (x.a ?? 0) - (y.a ?? 0));
  const pos = ranking.findIndex((x) => x.id === id) + 1;
  const diff = last ? last.contado - last.esperado : 0;
  const maxCat = Math.max(1, ...(detail?.categories ?? []).flatMap((c) => [c.faltan, c.sobran]));

  return (
    <div className="rp">
      <div className="rp-crumb"><a href="#/reporte">Reporte semanal</a> › <b>{store.tienda}</b></div>
      <div className="rp-hero"><h1>{store.tienda}</h1><p>{store.pais} · {store.marca} · sitio {store.code}</p>
        <small>{last ? `Último conteo hace ${days} días · ${counts.length} conteos en las últimas 9 semanas` : "Esta tienda nunca se ha contado"}</small></div>
      {!last ? <div className="rp-p" style={{ marginTop: 16 }}>No hay conteos de esta tienda.</div> : <>
        <div className="rp-kpis" style={{ gridTemplateColumns: "repeat(5, 1fr)" }}>
          <Kpi title="ÚLTIMO CONTEO" value={dt(last.fecha, true, false)} sub={`hace ${days} días`} color={C.blue} valueColor={days != null && days > st.dias ? C.red : undefined} />
          <Kpi title="EXACTITUD ÚLTIMO CONTEO" value={la == null ? "Incompleto" : `${la.toFixed(1)}%`} sub={`Meta ${st.meta.toFixed(1)}%`} color={accColor(la, st.meta)} valueColor={accColor(la, st.meta)} />
          <Kpi title="EXACTITUD DEL PERÍODO" value={pa == null ? "—" : `${pa.toFixed(1)}%`} sub="Todos sus conteos válidos" color={accColor(pa, st.meta)} valueColor={accColor(pa, st.meta)} />
          <Kpi title={diff <= 0 ? "FALTAN (ÚLTIMO)" : "SOBRAN (ÚLTIMO)"} value={f0(Math.abs(diff))} sub="unidades vs esperado" color={diff < 0 ? C.red : C.green} valueColor={diff < 0 ? C.red : C.green} />
          <Kpi title="POSICIÓN" value={pos ? `${pos} de ${ranking.length}` : "—"} sub="en exactitud (de peor a mejor)" color={C.purple} />
        </div>
        <div className="rp-g2">
          <div className="rp-p"><h3>Exactitud de cada conteo</h3><div className="rp-sub">Verde ≥ meta · naranja 95% a meta · rojo &lt; 95% · los incompletos no se muestran</div>
            <StoreLine counts={counts.filter(valid)} meta={st.meta} /></div>
          <div className="rp-p"><h3>Historial de conteos</h3><div className="rp-sub">Del más reciente al más antiguo</div>
            <table className="rp-t"><thead><tr><th>Fecha</th><th className="num">Esperado</th><th className="num">Contado</th><th className="num">Diferencia</th><th className="num">Exactitud</th><th>Equipo</th></tr></thead>
              <tbody>{[...counts].reverse().map((c) => { const a = accuracy([c]); return (
                <tr key={c.id}><td>{dt(c.fecha)}</td>
                  <td className="num">{f0(c.esperado)}</td><td className="num">{f0(c.contado)}</td>
                  <td className="num" style={{ color: c.contado < c.esperado ? C.red : C.green }}>{c.contado - c.esperado > 0 ? "+" : ""}{f0(c.contado - c.esperado)}</td>
                  <td className="num"><b style={{ color: accColor(a, st.meta) }}>{a == null ? "Incompleto" : `${a.toFixed(1)}%`}</b></td><td>{c.equipo}</td></tr>); })}</tbody></table></div>
        </div>
        {detail && <div className="rp-g2">
          <div className="rp-p"><h3>Faltantes y sobrantes por categoría · último conteo</h3><div className="rp-sub">Unidades{" "}{import.meta.env.VITE_DEMO === "true" ? "· demo: valores de ejemplo" : ""}</div>
            <div className="rp-div-head"><span>◀ Faltan</span><span>Sobran ▶</span></div>
            {detail.categories.map((c) => (
              <div key={c.name} className="rp-div">
                <span className="rp-div-name">{c.name}</span>
                <div className="rp-div-l"><b>−{f0(c.faltan)}</b><div style={{ width: `${(c.faltan / maxCat) * 100}%` }} /></div>
                <div className="rp-div-r"><div style={{ width: `${(c.sobran / maxCat) * 100}%` }} /><b>+{f0(c.sobran)}</b></div>
              </div>))}
          </div>
          <div className="rp-p"><h3>EAN con más faltantes · último conteo</h3><div className="rp-sub">Para buscarlos en la tienda con la TC (Búsqueda de Artículo)</div>
            <table className="rp-t"><thead><tr><th>EAN</th><th>Artículo</th><th>Categoría</th><th className="num">Esperado</th><th className="num">Contado</th><th className="num">Faltan</th></tr></thead>
              <tbody>{detail.faltantes.map((e) => <tr key={e.ean}><td className="mono">{e.ean}</td><td>{e.articulo}</td><td>{e.categoria}</td><td className="num">{e.esperado}</td><td className="num">{e.contado}</td><td className="num" style={{ color: C.red, fontWeight: 700 }}>−{e.esperado - e.contado}</td></tr>)}</tbody></table>
            <h3 style={{ marginTop: 18 }}>EAN que sobran</h3><div className="rp-sub">Posible mercancía no registrada en Retail Pro</div>
            <table className="rp-t"><thead><tr><th>EAN</th><th>Artículo</th><th>Categoría</th><th className="num">Sobran</th></tr></thead>
              <tbody>{detail.sobrantes.map((e) => <tr key={e.ean}><td className="mono">{e.ean}</td><td>{e.articulo}</td><td>{e.categoria}</td><td className="num" style={{ color: C.green, fontWeight: 700 }}>+{e.sobran}</td></tr>)}</tbody></table>
          </div>
        </div>}
      </>}
    </div>
  );
}

function StoreLine({ counts, meta }: { counts: RCount[]; meta: number }) {
  if (counts.length === 0) return <div className="muted">Sin conteos válidos.</div>;
  const W = 620, H = 230, L = 40, R = 20, T = 20, B = 36;
  const accs = counts.map((c) => accuracy([c]) ?? 0);
  const lo = Math.floor(Math.min(meta - 3, ...accs) / 5) * 5;
  const y = (a: number) => T + (H - T - B) * (1 - (a - lo) / (100 - lo));
  const x = (i: number) => (counts.length === 1 ? (L + W - R) / 2 : L + 20 + (i * (W - L - R - 40)) / (counts.length - 1));
  const ticks = Array.from({ length: (100 - lo) / 5 + 1 }, (_, i) => lo + i * 5);
  return (
    <svg viewBox={`0 0 ${W} ${H}`} width="100%">
      {ticks.map((v) => <g key={v}><line x1={L} x2={W - R} y1={y(v)} y2={y(v)} stroke="#eef1f5" /><text x={L - 6} y={y(v) + 4} fontSize="10" textAnchor="end" fill="#8a93a3">{v}%</text></g>)}
      <line x1={L} x2={W - R} y1={y(meta)} y2={y(meta)} stroke={C.green} strokeDasharray="5 4" />
      <text x={W - R} y={y(meta) - 5} fontSize="10" textAnchor="end" fill={C.green}>Meta {meta}%</text>
      <polyline fill="none" stroke={C.navy} strokeWidth="3" points={accs.map((a, i) => `${x(i)},${y(a)}`).join(" ")} />
      {accs.map((a, i) => { const d = new Date(counts[i].fecha); return <g key={i}>
        <circle cx={x(i)} cy={y(a)} r="6" fill={accColor(a, meta)} />
        <text x={x(i)} y={y(a) - 10} fontSize="10" fontWeight="700" textAnchor="middle">{a.toFixed(1)}%</text>
        <text x={x(i)} y={H - B + 16} fontSize="10" textAnchor="middle" fill="#5b6577">{d1(d)}</text></g>; })}
    </svg>
  );
}
