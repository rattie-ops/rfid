// GS1 SGTIN-96 encode/decode (same rules as backend/app/epc.py and the Android app).
const PART: number[][] = [
  [40, 12, 4, 1], [37, 11, 7, 2], [34, 10, 10, 3], [30, 9, 14, 4], [27, 8, 17, 5], [24, 7, 20, 6], [20, 6, 24, 7],
];

export function checkDigit(body: string): number {
  let sum = 0;
  for (let i = 0; i < body.length; i++) {
    const d = body.charCodeAt(body.length - 1 - i) - 48;
    sum += i % 2 === 0 ? d * 3 : d;
  }
  return (10 - (sum % 10)) % 10;
}

/** GTIN-14 for any code of 8-14 digits (adds missing leading zeros), or null if invalid. */
export function normalizeGtin(code: string): string | null {
  const d = code.trim();
  if (!/^\d{8,14}$/.test(d)) return null;
  const g = d.padStart(14, "0");
  return checkDigit(g.slice(0, 13)) === Number(g[13]) ? g : null;
}

export function encodeSgtin96(gtin: string, prefixLen: number, serial: number, filter = 1): string {
  const g = normalizeGtin(gtin);
  if (!g) throw new Error("GTIN inválido: " + gtin);
  const partition = 12 - prefixLen;
  const [cpBits, , irBits] = PART[partition];
  const cp = BigInt(g.slice(1, 1 + prefixLen));
  const ir = BigInt(g[0] + g.slice(1 + prefixLen, 13));
  let v = 0x30n;
  v = (v << 3n) | BigInt(filter);
  v = (v << 3n) | BigInt(partition);
  v = (v << BigInt(cpBits)) | cp;
  v = (v << BigInt(irBits)) | ir;
  v = (v << 38n) | BigInt(serial);
  return v.toString(16).toUpperCase().padStart(24, "0");
}

export function decodeSgtin96(epc: string): { gtin14: string; serial: number; uri: string } | null {
  const h = epc.trim().toUpperCase();
  if (!/^[0-9A-F]{24}/.test(h)) return null;
  const v = BigInt("0x" + h.slice(0, 24));
  if (Number(v >> 88n) !== 0x30) return null;
  const partition = Number((v >> 82n) & 7n);
  if (partition > 6) return null;
  const [cpBits, cpDigits, irBits, irDigits] = PART[partition];
  const mask = (b: number) => (1n << BigInt(b)) - 1n;
  const cp = ((v >> BigInt(38 + irBits)) & mask(cpBits)).toString().padStart(cpDigits, "0");
  const ir = ((v >> 38n) & mask(irBits)).toString().padStart(irDigits, "0");
  const body = ir[0] + cp + ir.slice(1);
  const serial = Number(v & mask(38));
  return { gtin14: body + checkDigit(body), serial, uri: `urn:epc:id:sgtin:${cp}.${ir}.${serial}` };
}
