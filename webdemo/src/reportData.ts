// Demo data for "Reporte semanal": invented stores and counts (the demo is public, so no real figures).
// Dates are relative to today, so the demo always looks current. The real server returns the same shape.

export type RStore = { id: number; pais: string; marca: string; tienda: string; code: string };
export type RCount = { id: number; store_id: number; fecha: string; esperado: number; contado: number; equipo: string };
export type RData = { stores: RStore[]; counts: RCount[] };
export type RDetail = {
  categories: { name: string; faltan: number; sobran: number }[];
  faltantes: { ean: string; articulo: string; categoria: string; esperado: number; contado: number }[];
  sobrantes: { ean: string; articulo: string; categoria: string; sobran: number }[];
};

function rng(seed: number) {
  let a = seed;
  return () => { a |= 0; a = (a + 0x6d2b79f5) | 0; let t = Math.imul(a ^ (a >>> 15), 1 | a); t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t; return ((t ^ (t >>> 14)) >>> 0) / 4294967296; };
}

const COUNTRIES: [string, string[], number][] = [
  // país, centros comerciales, exactitud base (las de bodegas externas cuentan peor)
  ["Panamá", ["Albrook", "Multiplaza", "Metro Mall", "Altaplaza", "Westland"], 99.2],
  ["Colombia", ["Andino", "Santafé", "Unicentro", "Fontanar", "Las Américas"], 98.4],
  ["Dominicana", ["Ágora", "Blue Mall", "Sambil", "Galería 360"], 98.2],
  ["El Salvador", ["Multiplaza", "Galerías", "La Gran Vía"], 97.8],
  ["Guatemala", ["Oakland", "Miraflores", "Portales", "Cayalá"], 91.0],
  ["Honduras", ["Multiplaza SPS", "City Mall", "Mall Premier"], 84.0],
  ["Costa Rica", ["Lincoln Plaza", "Avenida Escazú", "Multiplaza Este"], 98.0],
  ["Aruba", ["Renaissance", "Paseo Herencia"], 96.0],
  ["Curazao", ["Sambil", "Punda"], 97.0],
  ["Uruguay", ["Punta del Este", "Montevideo Shopping"], 97.2],
];
const BRANDS: [string, string][] = [["Tommy Hilfiger", "TH"], ["Calvin Klein", "CK"], ["Karl Lagerfeld", "KL"]];
const DEVICES = ["TC22-01", "TC22-03", "TC22-07", "TC21-02"];

let cache: RData | null = null;

export function reportData(): RData {
  if (cache) return cache;
  const r = rng(2026);
  const stores: RStore[] = [];
  const counts: RCount[] = [];
  const today = new Date(); today.setHours(20, 0, 0, 0);
  let id = 0;
  const never = new Set<number>();
  for (const [pais, malls, base] of COUNTRIES) {
    for (const mall of malls) {
      for (const [marca, pre] of BRANDS) {
        if (marca === "Karl Lagerfeld" && r() < 0.6) continue;
        if (marca === "Calvin Klein" && r() < 0.15) continue;
        const s: RStore = { id: ++id, pais, marca, tienda: `${pre} ${mall}`, code: `${pais.slice(0, 2).toUpperCase()}-${pre}-${String(id).padStart(3, "0")}` };
        stores.push(s);
        if (r() < 0.025) { never.add(s.id); continue; }   // tiendas nuevas sin ningún conteo
        const acc = Math.min(99.95, base + (r() - 0.5) * 3 - (r() < 0.06 ? 8 + r() * 10 : 0));
        const size = 4000 + Math.floor(r() * 18000);
        const every = r() < 0.75 ? 7 : 14;
        const stopped = r() < 0.12 ? 16 + Math.floor(r() * 30) : 0;   // tiendas que dejaron de contar (vencidas)
        for (let d = 63 - Math.floor(r() * every); d >= stopped; d -= every + Math.floor(r() * 3) - 1) {
          const f = new Date(today.getTime() - d * 86400000); f.setHours(9 + Math.floor(r() * 9), Math.floor(r() * 60), 0, 0);
          const esperado = Math.round(size * (0.9 + r() * 0.2));
          let contado: number;
          if (r() < 0.03) contado = Math.round(esperado * (0.05 + r() * 0.4));   // conteo interrumpido
          else {
            const err = (100 - (acc + (r() - 0.5) * 2)) / 100;
            contado = Math.round(esperado * (1 - Math.max(0, err) * (r() < 0.8 ? 1 : -1)));
          }
          counts.push({ id: counts.length + 1, store_id: s.id, fecha: f.toISOString(), esperado, contado, equipo: DEVICES[Math.floor(r() * DEVICES.length)] });
        }
      }
    }
  }
  cache = { stores, counts };
  return cache;
}

const ITEMS: [string, string[]][] = [
  ["Jeans", ["Jean 90s straight · 30", "Jean 90s straight · 32", "Jean slim · 34", "Jean skinny · 28"]],
  ["Camisas", ["Camisa oxford · Azul · L", "Camisa lino · Blanca · M", "Camisa slim · Celeste · S"]],
  ["Polos", ["Polo slim fit · Blanco · M", "Polo slim fit · Blanco · L", "Polo flag · Navy · M"]],
  ["Accesorios", ["Gorra logo flag · Navy", "Cinturón reversible · 95", "Billetera cuero · Negra"]],
  ["Chaquetas", ["Chaqueta denim · M", "Rompevientos · L"]],
  ["Calzado", ["Tenis Bleecker · 41", "Tenis Court · 40"]],
  ["Ropa interior", ["Bóxer pack x3 · M", "Medias pack x3"]],
];

/** Faltantes y sobrantes of one count, by category and EAN (demo: invented, consistent with the count's difference). */
export function countDetail(countId: number): RDetail {
  const c = reportData().counts.find((x) => x.id === countId);
  const r = rng(countId * 7919);
  const missing = c ? Math.max(0, c.esperado - c.contado) : 300;
  const shares = ITEMS.map(() => 0.3 + r());
  const tot = shares.reduce((a, b) => a + b, 0);
  const categories = ITEMS.map(([name], i) => ({ name, faltan: Math.round((missing * shares[i]) / tot), sobran: Math.round(r() * 30) }))
    .sort((a, b) => b.faltan - a.faltan);
  const ean = (i: number) => { const b = "872011" + String(7100000 + Math.floor(r() * 899999) + i).slice(0, 6); let s = 0; for (let k = 0; k < 12; k++) s += Number(b[11 - k]) * (k % 2 === 0 ? 3 : 1); return b + ((10 - (s % 10)) % 10); };
  const faltantes = Array.from({ length: 6 }, (_, i) => {
    const [cat, arts] = ITEMS[Math.floor(r() * 4)];
    const esperado = 6 + Math.floor(r() * 12);
    return { ean: ean(i), articulo: arts[Math.floor(r() * arts.length)], categoria: cat, esperado, contado: Math.floor(r() * esperado * 0.4) };
  }).sort((a, b) => (b.esperado - b.contado) - (a.esperado - a.contado));
  const sobrantes = Array.from({ length: 3 }, (_, i) => {
    const [cat, arts] = ITEMS[3 + Math.floor(r() * 4)];
    return { ean: ean(i + 10), articulo: arts[Math.floor(r() * arts.length)], categoria: cat, sobran: 2 + Math.floor(r() * 6) };
  }).sort((a, b) => b.sobran - a.sobran);
  return { categories, faltantes, sobrantes };
}
