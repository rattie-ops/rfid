// Label designs: fills a ZPL template with the data of one LPN article and draws an approximate preview.
// Only the ZPL commands the ASW-RFID labels use are drawn (^FO ^A ^FB ^FD ^BY ^BC ^BX ^GB ^PW ^LL);
// the Zebra font is replaced by a condensed sans font, so text widths are close but not exact.
import { code128, datamatrix } from "bwip-js/browser";

/** One LPN article, with the same fields SAP CPI returns (<PRICE>). */
export type SampleItem = {
  name: string; brand: string; desc: string; code: string; color: string; size: string; colorText: string;
  symbol: string; price1: string; currency2: string; price2: string; ean: string; fecha: string;
};

export const SAMPLES: SampleItem[] = [
  { name: "Tommy Hilfiger · tenis", brand: "TOMMY HILFIGER", desc: "WCC BLEECKER ESSENTI DESERT SK", code: "MW0MW23485DW5", color: "DW5", size: "36 32",
    colorText: "DESERT SKY", symbol: "$", price1: "69.990", currency2: "", price2: "", ean: "8720117139326", fecha: "2026-07-01" },
  { name: "Calvin Klein · jean (2 precios)", brand: "CALVIN KLEIN", desc: "JEAN 90S STRAIGHT", code: "J30J325880", color: "1BJ", size: "30",
    colorText: "DENIM MEDIUM", symbol: "B/.", price1: "59.99", currency2: "USD", price2: "59.99", ean: "8720108765412", fecha: "2026-08-01" },
  { name: "Descripción larga", brand: "TOMMY HILFIGER", desc: "POLO SLIM FIT CORE ORGANIC COTTON PIQUE SHORT SLEEVE", code: "MW0MW17770", color: "YBR", size: "XXL",
    colorText: "BRIGHT WHITE", symbol: "$", price1: "129.990", currency2: "", price2: "", ean: "8720645221187", fecha: "2026-09-01" },
];

/** Fields an editor can use. _2 = second label of a "Normal doble" row. */
export const FIELDS = ["MARCA", "PRECIO1", "MONEDA2", "PRECIO2", "DESCRIPCION", "CODIGO", "COLOR", "TALLA", "COLOR_TEXTO", "EAN", "FECHA", "DATAMATRIX"];
/** Filled by the app from the printer settings of each TC (not editable in the design). */
export const AUTO_FIELDS = ["BLOQUE_RFID", "VELOCIDAD", "OSCURIDAD"];

const trim = (s: string, n: number) => (s.length > n ? s.slice(0, n) : s);
const asciiHex12 = (ean: string) => {
  const d = ean.replace(/\D/g, ""); const t = d.length >= 12 ? d.slice(0, 12) : d.padStart(12, "0");
  return [...t].map((c) => c.charCodeAt(0).toString(16).toUpperCase().padStart(2, "0")).join("");
};
const mmyy = (f: string) => { const m = /(\d{4})-(\d{2})/.exec(f); return m ? m[2] + m[1].slice(2) : ""; };

/** Same rules as ZplGenerator.prepareLabel in the app. */
export function fieldValues(it: SampleItem, suffix = ""): Record<string, string> {
  const v: Record<string, string> = {
    MARCA: trim(it.brand.toUpperCase(), 22),
    PRECIO1: it.price1 ? `${it.symbol || "$"} ${it.price1}` : "",
    MONEDA2: it.price2 ? (it.currency2 || "$").toUpperCase() : "",
    PRECIO2: it.price2,
    DESCRIPCION: trim(it.desc.split(/\s{2,}/)[0].split(",")[0].trim(), 46),
    CODIGO: trim(it.code.toUpperCase(), 24),
    COLOR: trim(it.color.toUpperCase(), 12),
    TALLA: trim(it.size, 10),
    COLOR_TEXTO: trim(it.colorText.toUpperCase(), 24),
    EAN: it.ean,
    FECHA: mmyy(it.fecha),
    DATAMATRIX: asciiHex12(it.ean),
  };
  return Object.fromEntries(Object.entries(v).map(([k, x]) => [k + suffix, x]));
}

const SAMPLE_RFID = "^RS8,,,3,N\n^RB96,8,3,3,24,20,38^FS\n^RFW,E^FD48,1,5,8720117,013932,123456789^FS";

/**
 * Puts the values in the template. A line whose fields are all empty is left out (for example the second
 * price when SAP sends only one), so one design works for every article.
 */
export function fillTemplate(zpl: string, values: Record<string, string>): { zpl: string; unknown: string[] } {
  const all: Record<string, string> = { ...values, BLOQUE_RFID: SAMPLE_RFID, VELOCIDAD: "^PR2,2,2", OSCURIDAD: "^MD10" };
  const unknown = new Set<string>();
  const lines = zpl.split(/\r?\n/).flatMap((line) => {
    const names = [...line.matchAll(/\{([A-Z0-9_]+)\}/g)].map((m) => m[1]);
    names.filter((n) => !(n in all)).forEach((n) => unknown.add(n));
    if (names.length && /\^FD/.test(line) && names.every((n) => !all[n])) return [];
    return [line.replace(/\{([A-Z0-9_]+)\}/g, (_, n: string) => all[n] ?? "")];
  });
  return { zpl: lines.join("\n"), unknown: [...unknown] };
}

export type Preview = { width: number; height: number; warnings: string[] };
const mm = (dots: number) => `≈${Math.max(1, Math.round((dots / 300) * 25.4))} mm`;

/** Draws a filled ZPL label (300 DPI dots, one pixel per dot) and lists what falls outside the label. */
export function drawZpl(canvas: HTMLCanvasElement, zpl: string): Preview {
  const pw = Number(/\^PW(\d+)/.exec(zpl)?.[1] ?? 650);
  const ll = Number(/\^LL(\d+)/.exec(zpl)?.[1] ?? 413);
  canvas.width = pw; canvas.height = ll;
  const ctx = canvas.getContext("2d")!;
  ctx.fillStyle = "#fff"; ctx.fillRect(0, 0, pw, ll); ctx.fillStyle = "#000"; ctx.strokeStyle = "#000";
  const warnings: string[] = [];
  const check = (what: string, x: number, y: number, w: number, h: number) => {
    const out = [x < 0 && `${-x} puntos por la izquierda`, x + w > pw && `${x + w - pw} puntos por la derecha (${mm(x + w - pw)})`,
      y + h > ll && `${y + h - ll} puntos por abajo`].filter(Boolean);
    if (out.length) warnings.push(`${what} se sale de la etiqueta: ${out.join(", ")}.`);
  };

  let x = 0, y = 0, lhx = 0, lhy = 0;
  let font: [number, number] | null = null, fb: [number, string] | null = null;
  let by: [number, number, number] = [2, 3, 10];
  let bc: [number, boolean] | null = null, bx: number | null = null, gb: number[] | null = null, rfidData = false;
  for (const raw of zpl.split(/(?=[\^~])/)) {
    const c = raw.trim(); if (c.length < 3) continue;
    const k = c.slice(1, 3).toUpperCase(), a = c.slice(3);
    if (k === "LH") { const p = a.split(","); lhx = Number(p[0]) || 0; lhy = Number(p[1]) || 0; }
    else if (k === "FO") { const p = a.split(","); x = (Number(p[0]) || 0) + lhx; y = (Number(p[1]) || 0) + lhy; font = null; fb = null; bc = null; bx = null; gb = null; }
    else if (k[0] === "A" && /^[A0-9]$/.test(k[1] ?? "")) { const p = a.split(","); const h = Number(p[1]) || 20; font = [h, Number(p[2]) || h]; }
    else if (k === "FB") { const p = a.split(","); fb = [Number(p[0]) || 0, (p[3] || "L").toUpperCase()]; }
    else if (k === "BY") { const p = a.split(","); by = [Number(p[0]) || 2, Number(p[1]) || 3, Number(p[2]) || by[2]]; }
    else if (k === "BC") { const p = a.split(","); bc = [Number(p[1]) || by[2], (p[2] || "Y").toUpperCase() === "Y"]; }
    else if (k === "BX") { const p = a.split(","); bx = Number(p[1]) || 4; }
    else if (k === "RF") rfidData = true;   // ^RFW: the next ^FD is the EPC written to the tag, not printed
    else if (k === "GB") {
      const p = a.split(",").map(Number); gb = p;
      const [w = 1, h = 1, t = 1] = p; ctx.lineWidth = t; ctx.strokeRect(x + t / 2, y + t / 2, Math.max(w - t, 0), Math.max(h - t, 0));
      check("Un recuadro (^GB)", x, y, w, h);
    }
    else if (k === "FD") {
      const text = a;
      if (rfidData) { rfidData = false; continue; }
      if (bc) {
        try {
          const off = document.createElement("canvas");
          code128(off, { bcid: "code128", text, scale: by[0], height: 10, includetext: false });
          ctx.drawImage(off, x, y, off.width, bc[0]);
          if (bc[1]) { ctx.font = `bold ${Math.round(by[0] * 7)}px "Arial Narrow","Roboto Condensed",Arial,sans-serif`; ctx.textBaseline = "top"; ctx.textAlign = "center"; ctx.fillText(text, x + off.width / 2, y + bc[0] + 4); ctx.textAlign = "left"; }
          check(`El código de barras (${text})`, x, y, off.width, bc[0]);
        } catch (e) { warnings.push(`Código de barras no válido "${text}": ${(e as Error).message}`); }
        bc = null;
      } else if (bx) {
        try {
          const off = document.createElement("canvas");
          datamatrix(off, { bcid: "datamatrix", text, scale: 1 });   // bwip-js: 2 px per module at scale 1
          const w2 = (off.width / 2) * bx, h2 = (off.height / 2) * bx;
          ctx.imageSmoothingEnabled = false; ctx.drawImage(off, x, y, w2, h2);
          check("El código 2D (DataMatrix)", x, y, w2, h2);
        } catch (e) { warnings.push(`DataMatrix no válido: ${(e as Error).message}`); }
        bx = null;
      } else {
        const [h, w] = font ?? [20, 20];
        ctx.font = `bold ${h}px "Arial Narrow","Roboto Condensed","Liberation Sans Narrow",Arial,sans-serif`;
        ctx.textBaseline = "top";
        const natural = Math.max(ctx.measureText(text).width, 1);
        const width = Math.max(1, text.length * 0.5 * w);   // Zebra font 0: about half the width parameter per character
        let tx = x;
        if (fb) {
          if (fb[1] === "R") tx = x + fb[0] - width; else if (fb[1] === "C") tx = x + (fb[0] - width) / 2;
          // The preview font is only close to the Zebra one: warn only when it clearly does not fit.
          if (width > fb[0] * 1.2) warnings.push(`"${text}" puede no caber en su cuadro de ${fb[0]} puntos (^FB): se cortaría el final.`);
        }
        ctx.save(); ctx.translate(tx, y); ctx.scale(width / natural, 1); ctx.fillText(text, 0, 0); ctx.restore();
        check(`El texto "${text}"`, Math.round(tx), y, Math.round(width), h);
      }
    }
  }
  void gb;
  return { width: pw, height: ll, warnings: [...new Set(warnings)] };
}

/** Checks that do not depend on the article: the RFID block must be in the RFID designs only. */
export function designWarnings(zpl: string, type: string, unknown: string[]): string[] {
  const w: string[] = [];
  const hasRfid = zpl.includes("{BLOQUE_RFID}");
  if (type === "RFID" && !hasRfid) w.push("Falta {BLOQUE_RFID}: con este diseño la impresora no grabaría el tag RFID.");
  if (type !== "RFID" && hasRfid) w.push("{BLOQUE_RFID} solo va en los diseños RFID; en la impresora normal daría error.");
  if (!/\^XA/.test(zpl) || !/\^XZ/.test(zpl)) w.push("El diseño debe empezar con ^XA y terminar con ^XZ.");
  unknown.forEach((n) => w.push(`Campo desconocido {${n}}: se imprimiría vacío.`));
  return w;
}
