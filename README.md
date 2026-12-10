# RFID Inventory — Phase 1 prototype

Item-level RFID counts (apparel/footwear by SKU + size) for warehouses on **Oracle WMS** and stores on
**Retail Pro**, using **Zebra RFD40 / RFD90** sleds on Android.

```
backend/   FastAPI + SQLAlchemy: EPC decoding, count sessions, reconciliation, Oracle WMS / Retail Pro adapters
web/       React + Vite management app: dashboard, sites & zones, products, sessions, results, approve, post
android/   Kotlin + Compose app: Zebra RFID SDK reader, simulated reader, offline queue (Room), batch sync
```

## Run it locally (5 minutes)

```bash
# 1. Backend
cd backend
pip install -r requirements.txt
python seed_demo.py                 # demo sites, 19 SKU-sizes, session #1 with expected stock
uvicorn app.main:app --reload       # http://localhost:8000/docs

# 2. Web app (second terminal)
cd web
npm install
npm run dev                         # http://localhost:5173  (proxies /api to :8000)

# 3. Simulate a handheld count without hardware (third terminal)
cd backend
python simulate_count.py 1          # uploads ~170 reads with duplicates, then closes and reconciles
```

Open session #1 in the web app to see variances by SKU-size, export CSV, approve and post.

Tests: `cd backend && python -m pytest -q` (includes the GS1 SGTIN-96 reference vector).

## Count flow

1. **Web**: create a site (type + source system), zones, import the product master CSV.
2. **Web**: create a count session; import expected stock CSV, or *Pull expected* from Oracle WMS / Retail Pro.
3. **Android**: open the session, pick a zone, hold the sled trigger. Reads are de-duplicated on the device,
   stored in Room and uploaded in batches of 500 (works offline; the API upsert is idempotent).
4. **Web**: *Close & reconcile* → results per SKU-size (per zone when expected stock has zones).
   Reopen to recount, then *Approve* and *Post*.

## CSV formats

| File | Columns |
| --- | --- |
| Product master | `gtin, sku, style, color, size, description, oracle_item, retailpro_upc` |
| Expected stock | `item, qty[, zone]` — `item` may be GTIN/UPC, SKU, Oracle item or Retail Pro UPC |

Examples in `backend/sample_data/`.

## Android app

* Open `android/` in Android Studio (Ladybug or newer), JDK 17.
* Download the **Zebra RFID SDK for Android** and copy its `.aar` files into `android/app/libs/` (see the README there).
* Settings → server URL (`http://10.0.2.2:8000` from the emulator, or your PC's LAN IP from a phone) and API key.
* *Use simulated reader* lets you test everything on any phone/emulator without a sled.
* `ZebraRfidReader.kt` follows Zebra's Hello-RFID sample (API3). Method names can shift between SDK
  releases — compile against the SDK you download and adjust if needed. Not compiled in this environment.

## Integrations (Phase 2)

`backend/app/integrations.py`:

* **Oracle WMS Cloud** — pulls the inventory entity by facility/location; posts counts to
  `lgfapi/v10/cycle_count_info/cycle_count_list/` (WMS applies its own adjustment-approval parameter).
* **Retail Pro Prism** — Prism auth handshake, store on-hand pull; posting produces a Physical Inventory
  count file (UPC, QTY) for Prism's PI import, keeping Retail Pro's own variance/adjustment memo.

Field names and filters vary by version: validate against your Oracle WMS REST API Guide and the Prism
API Explorer, then set the env vars in `docker-compose.yml`.

## Configuration

| Env var | Default | Meaning |
| --- | --- | --- |
| `DATABASE_URL` | `sqlite:///./rfid.db` | Use PostgreSQL in production |
| `API_KEY` | (none) | If set, clients must send `X-API-Key` |
| `COMPANY_PREFIX_LEN` | `7` | Length of your GS1 company prefix, used when encoding new tags |
| `ORACLE_WMS_*`, `PRISM_*` | — | Integration credentials |

Production: `cd web && npm run build`, then `docker compose up` (API + web on :8000, PostgreSQL).

## Next steps

Users & roles (SSO), tag encoding screen on Android (API `/api/encode/next` is ready), find-item mode
(Zebra tag locate), sales-during-count handling, accuracy history.

## Conteos e historial (dic 2026)

* La web llama **Conteos** a lo que antes eran *sessions* (la API sigue en `/api/sessions`; los enlaces viejos `#/sessions` siguen funcionando).
* **Sites**: cada tienda tiene **País** y **Marca** (se pueden editar). Las tiendas con sistema CSV pueden cargar su
  **inventario** (CSV `item,qty`), que es el esperado del Conteo Inventario de la app.
* **Products**: columna nueva `category` (o `categoria`) en el CSV del maestro de productos; la app agrupa el conteo por esa categoría.
* **Historial de conteos** (`#/historial`): País, Marca, Tienda, Fecha Conteo, Piezas Esperadas, Piezas Contadas, % Variación y
  Días desde último conteo (en rojo si la tienda lleva más de 7 días sin contar o nunca se contó). Filtros País, Marca,
  Solo últimos y **Exportar Excel** (`/api/reports/count-history.xlsx`).
* App: `POST /api/sites/{id}/count/sync` reusa el conteo abierto de la tienda (o crea uno), refresca el esperado
  (Retail Pro / Oracle WMS / CSV de la tienda) y devuelve las piezas esperadas por EAN con su categoría.
* Al arrancar, el servidor agrega solo las columnas nuevas a una base de datos existente (`db.migrate()`).
* Nueva dependencia: `openpyxl` (`pip install -r requirements.txt`).
