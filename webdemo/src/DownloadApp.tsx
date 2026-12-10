import { useEffect, useState } from "react";
import QRCode from "qrcode";

type VersionInfo = { version: string; date: string; commit: string };

const APK = "asw-rfid.apk";

/** "Descargar app" page: QR + button for the Android APK published next to this site (GitHub Pages). */
export default function DownloadApp() {
  const url = new URL(APK, location.href.split("#")[0]).href;
  const [svg, setSvg] = useState("");
  const [info, setInfo] = useState<VersionInfo | null>(null);
  const [missing, setMissing] = useState(false);
  const [copied, setCopied] = useState(false);

  useEffect(() => {
    QRCode.toString(url, { type: "svg", margin: 1, errorCorrectionLevel: "M", color: { dark: "#0B1E3A", light: "#ffffff" } })
      .then(setSvg).catch(() => setSvg(""));
    fetch("version.json", { cache: "no-store" })
      .then((r) => (r.ok ? r.json() : Promise.reject()))
      .then(setInfo)
      .catch(() => setMissing(true));
  }, [url]);

  const copy = async () => {
    try { await navigator.clipboard.writeText(url); setCopied(true); setTimeout(() => setCopied(false), 1500); } catch { /* blocked */ }
  };

  return (
    <>
      <h1>Descargar app Android</h1>
      <div className="dl">
        <div className="dl-qr">
          {svg ? <div className="qr" dangerouslySetInnerHTML={{ __html: svg }} /> : <div className="qr muted">QR</div>}
          <div className="muted">Escanee con la cámara del TC22</div>
        </div>
        <div className="dl-info">
          <h2>ASW-RFID para Zebra TC22 + RFD40</h2>
          {info && <div className="muted">Versión {info.version} · publicada {new Date(info.date).toLocaleString("es-PA")} · {info.commit.slice(0, 7)}</div>}
          {missing && <div className="error">Todavía no hay un APK publicado en este sitio. Se publica solo cuando corre el workflow de GitHub Pages.</div>}
          <div className="row">
            <a className="button" href={url} download>Descargar APK</a>
            <button className="secondary" onClick={copy}>{copied ? "¡Copiado!" : "Copiar link"}</button>
          </div>
          <code className="mono">{url}</code>
          <h3>Cómo instalar</h3>
          <ol>
            <li>En el TC22 abra la <b>Cámara</b> (o un lector QR) y apunte al código. Toque el link que aparece.</li>
            <li>El navegador descarga <b>asw-rfid.apk</b>. Ábralo desde la notificación o desde <i>Archivos → Descargas</i>.</li>
            <li>Si Android lo pide, active <b>“Permitir de esta fuente”</b> para el navegador y vuelva atrás.</li>
            <li>Toque <b>Instalar</b> (o <b>Actualizar</b> si ya la tenía). Los conteos guardados se conservan.</li>
            <li>Abra <b>ASW-RFID</b> con el RFD40 acoplado y acepte los permisos de Bluetooth.</li>
          </ol>
          <p className="muted">Si aparece “App no instalada” o un conflicto de firma, desinstale una vez la versión anterior y vuelva a instalar.</p>
        </div>
      </div>
    </>
  );
}
