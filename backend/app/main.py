"""RFID inventory backend (FastAPI).

Run:  uvicorn app.main:app --reload    (from the backend/ folder)
Docs: http://localhost:8000/docs
"""
from __future__ import annotations

import csv
import io
import os
from datetime import datetime, timezone
from pathlib import Path

from fastapi import Depends, FastAPI, File, Header, HTTPException, UploadFile
from fastapi.middleware.cors import CORSMiddleware
from fastapi.responses import FileResponse, StreamingResponse
from fastapi.staticfiles import StaticFiles
from pydantic import BaseModel, Field
from sqlalchemy import delete, func, select
from sqlalchemy.dialects.sqlite import insert as sqlite_insert
from sqlalchemy.orm import Session

from . import epc as epclib
from .db import Base, engine, get_db, migrate
from .integrations import adapter_for
from .models import (
    AuditLog, CountRead, CountResult, CountSession, EpcMap, ExpectedStock, Product, SerialCounter, Site, SiteStock, Zone,
)
from .reconcile import reconcile

API_KEY = os.getenv("API_KEY")  # set in production; Android + web send it as X-API-Key
COMPANY_PREFIX_LEN = int(os.getenv("COMPANY_PREFIX_LEN", "7"))  # length of your GS1 company prefix


def require_key(x_api_key: str | None = Header(default=None)):
    if API_KEY and x_api_key != API_KEY:
        raise HTTPException(401, "Invalid API key")


Base.metadata.create_all(engine)
migrate()
app = FastAPI(title="RFID Inventory API", version="0.1.0")
app.add_middleware(CORSMiddleware, allow_origins=["*"], allow_methods=["*"], allow_headers=["*"])
api = FastAPI(dependencies=[Depends(require_key)])  # mounted at /api


def audit(db: Session, action: str, entity: str, detail: dict | None = None, user: str | None = None):
    db.add(AuditLog(action=action, entity=entity, detail=detail, user=user))


def get_or_404(db: Session, model, key):
    obj = db.get(model, key)
    if obj is None:
        raise HTTPException(404, f"{model.__name__} {key} not found")
    return obj


def read_csv(upload: UploadFile) -> list[dict]:
    text = upload.file.read().decode("utf-8-sig")
    sample = text[:2048]
    delimiter = ";" if sample.count(";") > sample.count(",") else ","
    return [{(k or "").strip().lower(): (v or "").strip() for k, v in row.items()}
            for row in csv.DictReader(io.StringIO(text), delimiter=delimiter)]


def resolve_gtin(db: Session, code: str) -> str | None:
    """Match any item identifier (GTIN/UPC/EAN, SKU, Oracle item, Retail Pro UPC) to a GTIN-14."""
    code = code.strip()
    try:
        g = epclib.normalize_gtin(code)
        if db.get(Product, g):
            return g
    except epclib.EpcError:
        pass
    for col in (Product.sku, Product.oracle_item, Product.retailpro_upc):
        g = db.scalar(select(Product.gtin).where(col == code).limit(1))
        if g:
            return g
    return None


def gtin_for_epc(db: Session, epc: str) -> str | None:
    g = epclib.epc_to_gtin(epc)
    if g:
        return g
    m = db.get(EpcMap, epc.upper())
    return m.gtin if m else None


# ---------------------------------------------------------------- sites & zones
class SiteIn(BaseModel):
    code: str
    name: str
    type: str = Field(pattern="^(warehouse|store)$")
    system: str = Field(default="csv", pattern="^(csv|oracle_wms|retail_pro)$")
    external_id: str | None = None
    country: str | None = None
    brand: str | None = None


class SiteUpdate(BaseModel):
    name: str | None = None
    system: str | None = Field(default=None, pattern="^(csv|oracle_wms|retail_pro)$")
    external_id: str | None = None
    country: str | None = None
    brand: str | None = None


class ZoneIn(BaseModel):
    code: str
    name: str


@api.get("/sites")
def list_sites(db: Session = Depends(get_db)):
    sites = db.scalars(select(Site).order_by(Site.code)).all()
    return [site_dict(s) for s in sites]


def site_dict(s: Site) -> dict:
    return {"id": s.id, "code": s.code, "name": s.name, "type": s.type, "system": s.system,
            "external_id": s.external_id, "country": s.country, "brand": s.brand,
            "zones": [{"id": z.id, "code": z.code, "name": z.name} for z in s.zones]}


@api.post("/sites", status_code=201)
def create_site(body: SiteIn, db: Session = Depends(get_db)):
    s = Site(**body.model_dump())
    db.add(s)
    db.commit()
    return {"id": s.id}


@api.patch("/sites/{site_id}")
def update_site(site_id: int, body: SiteUpdate, db: Session = Depends(get_db)):
    s = get_or_404(db, Site, site_id)
    for k, v in body.model_dump(exclude_unset=True).items():
        setattr(s, k, (v.strip() or None) if isinstance(v, str) else v)
    db.commit()
    return site_dict(s)


@api.post("/sites/{site_id}/stock/import")
def import_site_stock(site_id: int, file: UploadFile = File(...), db: Session = Depends(get_db)):
    """Store on-hand (CSV item,qty). It becomes the expected stock of the store's counts when its system is CSV."""
    get_or_404(db, Site, site_id)
    totals: dict[str, int] = {}
    unmatched = []
    for r in read_csv(file):
        item = r.get("item") or r.get("gtin") or r.get("upc") or r.get("ean") or r.get("sku")
        if not item:
            continue
        gtin = resolve_gtin(db, item)
        if not gtin:
            unmatched.append(item)
            continue
        totals[gtin] = totals.get(gtin, 0) + int(float(r.get("qty") or r.get("cantidad") or 0))
    db.execute(delete(SiteStock).where(SiteStock.site_id == site_id))
    for gtin, qty in totals.items():
        db.add(SiteStock(site_id=site_id, gtin=gtin, qty=qty))
    audit(db, "stock_import", f"site:{site_id}", {"lines": len(totals)})
    db.commit()
    return {"lines": len(totals), "units": sum(totals.values()),
            "unmatched_items": sorted(set(unmatched))[:100], "unmatched_count": len(unmatched)}


@api.get("/sites/{site_id}/stock")
def site_stock_summary(site_id: int, db: Session = Depends(get_db)):
    get_or_404(db, Site, site_id)
    lines, units, updated = db.execute(select(func.count(), func.coalesce(func.sum(SiteStock.qty), 0), func.max(SiteStock.updated_at))
                                       .where(SiteStock.site_id == site_id)).one()
    return {"lines": lines, "units": units, "updated_at": updated}


@api.post("/sites/{site_id}/zones", status_code=201)
def create_zone(site_id: int, body: ZoneIn, db: Session = Depends(get_db)):
    get_or_404(db, Site, site_id)
    z = Zone(site_id=site_id, **body.model_dump())
    db.add(z)
    db.commit()
    return {"id": z.id}


# ---------------------------------------------------------------- products & tags
@api.post("/products/import")
def import_products(file: UploadFile = File(...), db: Session = Depends(get_db)):
    """CSV columns: gtin, sku, style, color, size, description, oracle_item, retailpro_upc, category."""
    ok, errors = 0, []
    for i, row in enumerate(read_csv(file), start=2):
        try:
            gtin = epclib.normalize_gtin(row.get("gtin", ""))
        except epclib.EpcError as e:
            errors.append(f"line {i}: {e}")
            continue
        db.merge(Product(gtin=gtin, sku=row.get("sku") or gtin, style=row.get("style"), color=row.get("color"),
                         size=row.get("size"), description=row.get("description"),
                         oracle_item=row.get("oracle_item") or None, retailpro_upc=row.get("retailpro_upc") or None,
                         category=row.get("category") or row.get("categoria") or row.get("categoría") or None))
        ok += 1
    db.commit()
    return {"imported": ok, "errors": errors[:50]}


@api.get("/products")
def list_products(q: str | None = None, limit: int = 200, db: Session = Depends(get_db)):
    stmt = select(Product).order_by(Product.sku).limit(limit)
    if q:
        like = f"%{q}%"
        stmt = stmt.where(Product.sku.ilike(like) | Product.gtin.like(like) | Product.description.ilike(like))
    cols = ("gtin", "sku", "style", "color", "size", "description", "oracle_item", "retailpro_upc", "category")
    return [{c: getattr(p, c) for c in cols} for p in db.scalars(stmt).all()]


@api.get("/epc/{epc}")
def decode_epc(epc: str, db: Session = Depends(get_db)):
    try:
        s = epclib.decode_sgtin96(epc)
        info = {"scheme": "sgtin-96", "uri": s.uri, "gtin": s.gtin14, "serial": s.serial, "filter": s.filter}
    except epclib.EpcError as e:
        m = db.get(EpcMap, epc.upper())
        info = {"scheme": "mapped" if m else "unknown", "gtin": m.gtin if m else None, "error": str(e)}
    p = db.get(Product, info["gtin"]) if info.get("gtin") else None
    info["product"] = {"sku": p.sku, "color": p.color, "size": p.size, "description": p.description} if p else None
    return info


class EncodeIn(BaseModel):
    gtin: str
    count: int = Field(default=1, ge=1, le=1000)


@api.post("/encode/next")
def next_epcs(body: EncodeIn, db: Session = Depends(get_db)):
    """Allocate the next serial(s) for a GTIN and return SGTIN-96 EPCs to write to blank tags."""
    try:
        gtin = epclib.normalize_gtin(body.gtin)
    except epclib.EpcError as e:
        raise HTTPException(400, str(e))
    counter = db.get(SerialCounter, gtin) or SerialCounter(gtin=gtin, next_serial=1)
    start = counter.next_serial
    counter.next_serial = start + body.count
    db.merge(counter)
    db.commit()
    return {"gtin": gtin, "epcs": [epclib.encode_sgtin96(gtin, COMPANY_PREFIX_LEN, s) for s in range(start, start + body.count)]}


# ---------------------------------------------------------------- count sessions
class SessionIn(BaseModel):
    site_id: int
    name: str
    zone_ids: list[int] = []
    created_by: str | None = None


def session_summary(db: Session, s: CountSession) -> dict:
    unique = db.scalar(select(func.count()).where(CountRead.session_id == s.id)) or 0
    unknown = db.scalar(select(func.count()).where(CountRead.session_id == s.id, CountRead.gtin.is_(None))) or 0
    expected = db.scalar(select(func.coalesce(func.sum(ExpectedStock.qty), 0)).where(ExpectedStock.session_id == s.id))
    return {"id": s.id, "name": s.name, "site_id": s.site_id, "site": s.site.name, "site_system": s.site.system,
            "zone_ids": s.zone_ids, "status": s.status, "created_by": s.created_by,
            "created_at": s.created_at, "closed_at": s.closed_at, "posted_at": s.posted_at,
            "unique_epcs": unique, "unknown_epcs": unknown, "expected_units": expected,
            "progress_pct": round(100 * (unique - unknown) / expected, 1) if expected else None}


@api.get("/sessions")
def list_sessions(status: str | None = None, site_id: int | None = None, db: Session = Depends(get_db)):
    stmt = select(CountSession).order_by(CountSession.id.desc())
    if status:
        stmt = stmt.where(CountSession.status.in_(status.split(",")))
    if site_id:
        stmt = stmt.where(CountSession.site_id == site_id)
    return [session_summary(db, s) for s in db.scalars(stmt).all()]


@api.post("/sessions", status_code=201)
def create_session(body: SessionIn, db: Session = Depends(get_db)):
    get_or_404(db, Site, body.site_id)
    s = CountSession(**body.model_dump())
    db.add(s)
    db.flush()
    audit(db, "create", f"session:{s.id}", body.model_dump(), body.created_by)
    db.commit()
    return {"id": s.id}


@api.get("/sessions/{sid}")
def get_session(sid: int, db: Session = Depends(get_db)):
    return session_summary(db, get_or_404(db, CountSession, sid))


def _replace_expected(db: Session, s: CountSession, rows: list[tuple[str | None, str, int]]) -> dict:
    zones = {z.code: z.id for z in s.site.zones}
    db.execute(delete(ExpectedStock).where(ExpectedStock.session_id == s.id))
    ok, unmatched = 0, []
    for zone_code, item_code, qty in rows:
        gtin = resolve_gtin(db, item_code)
        if not gtin:
            unmatched.append(item_code)
            continue
        zone_id = zones.get(zone_code) if zone_code else None
        if zone_code and zone_id is None:  # auto-create zones coming from WMS locations
            z = Zone(site_id=s.site_id, code=zone_code, name=zone_code)
            db.add(z)
            db.flush()
            zones[zone_code] = zone_id = z.id
        db.add(ExpectedStock(session_id=s.id, zone_id=zone_id, gtin=gtin, qty=qty))
        ok += 1
    return {"lines": ok, "unmatched_items": sorted(set(unmatched))[:100], "unmatched_count": len(unmatched)}


@api.post("/sessions/{sid}/expected/import")
def import_expected(sid: int, file: UploadFile = File(...), db: Session = Depends(get_db)):
    """CSV columns: item (GTIN/UPC/SKU/Oracle item), qty, zone (optional zone/location code)."""
    s = get_or_404(db, CountSession, sid)
    if s.status not in ("open", "counting"):
        raise HTTPException(409, "Session is closed")
    rows = []
    for r in read_csv(file):
        item = r.get("item") or r.get("gtin") or r.get("upc") or r.get("sku")
        if item:
            rows.append((r.get("zone") or None, item, int(float(r.get("qty") or 0))))
    result = _replace_expected(db, s, rows)
    audit(db, "expected_import", f"session:{sid}", {"lines": result["lines"]})
    db.commit()
    return result


@api.post("/sessions/{sid}/expected/pull")
def pull_expected(sid: int, db: Session = Depends(get_db)):
    s = get_or_404(db, CountSession, sid)
    zones = [z for z in s.site.zones if not s.zone_ids or z.id in s.zone_ids]
    try:
        rows = adapter_for(s.site.system).pull_expected(s.site, zones)
    except Exception as e:  # surface integration errors to the UI
        raise HTTPException(502, f"{s.site.system}: {e}")
    result = _replace_expected(db, s, rows)
    audit(db, "expected_pull", f"session:{sid}", {"system": s.site.system, "lines": result["lines"]})
    db.commit()
    return result


class TagRead(BaseModel):
    epc: str
    rssi: int | None = None


class ReadBatch(BaseModel):
    device_id: str
    zone_id: int | None = None
    reads: list[TagRead] = Field(max_length=5000)


@api.post("/sessions/{sid}/reads")
def upload_reads(sid: int, batch: ReadBatch, db: Session = Depends(get_db)):
    """Idempotent: re-sending the same EPCs never double counts (unique per session)."""
    s = get_or_404(db, CountSession, sid)
    if s.status not in ("open", "counting"):
        raise HTTPException(409, f"Session is {s.status}")
    before = db.scalar(select(func.count()).where(CountRead.session_id == sid)) or 0
    epcs = {r.epc.strip().upper(): r.rssi for r in batch.reads if r.epc.strip()}
    rows = [{"session_id": sid, "epc": e, "gtin": gtin_for_epc(db, e), "zone_id": batch.zone_id,
             "device_id": batch.device_id, "rssi": rssi, "first_seen": datetime.now(timezone.utc)}
            for e, rssi in epcs.items()]
    if rows:
        if engine.dialect.name == "postgresql":
            from sqlalchemy.dialects.postgresql import insert as pg_insert
            stmt = pg_insert(CountRead).values(rows).on_conflict_do_nothing(index_elements=["session_id", "epc"])
        else:
            stmt = sqlite_insert(CountRead).values(rows).on_conflict_do_nothing(index_elements=["session_id", "epc"])
        db.execute(stmt)
    if s.status == "open":
        s.status = "counting"
    db.commit()
    after = db.scalar(select(func.count()).where(CountRead.session_id == sid)) or 0
    return {"received": len(batch.reads), "new_unique": after - before, "total_unique": after}


@api.post("/sessions/{sid}/close")
def close_session(sid: int, db: Session = Depends(get_db)):
    s = get_or_404(db, CountSession, sid)
    if s.status in ("approved", "posted"):
        raise HTTPException(409, f"Session is {s.status}")
    totals = reconcile(db, s)
    s.status, s.closed_at = "closed", datetime.now(timezone.utc)
    audit(db, "close", f"session:{sid}", totals)
    db.commit()
    return totals


@api.post("/sessions/{sid}/reopen")
def reopen_session(sid: int, db: Session = Depends(get_db)):
    s = get_or_404(db, CountSession, sid)
    if s.status != "closed":
        raise HTTPException(409, "Only closed sessions can be reopened (e.g. to recount)")
    s.status = "counting"
    audit(db, "reopen", f"session:{sid}")
    db.commit()
    return {"status": s.status}


def _result_rows(db: Session, sid: int, only_variances: bool = False):
    stmt = (select(CountResult, Product, Zone).outerjoin(Product, Product.gtin == CountResult.gtin)
            .outerjoin(Zone, Zone.id == CountResult.zone_id).where(CountResult.session_id == sid)
            .order_by(CountResult.variance, Product.sku))
    if only_variances:
        stmt = stmt.where(CountResult.variance != 0)
    return db.execute(stmt).all()


@api.get("/sessions/{sid}/results")
def results(sid: int, only_variances: bool = False, db: Session = Depends(get_db)):
    get_or_404(db, CountSession, sid)
    return [{"id": r.id, "zone": z.code if z else None, "gtin": r.gtin, "sku": p.sku if p else None,
             "style": p.style if p else None, "color": p.color if p else None, "size": p.size if p else None,
             "description": p.description if p else "(not in product master)",
             "expected": r.expected, "counted": r.counted, "variance": r.variance, "approved": r.approved}
            for r, p, z in _result_rows(db, sid, only_variances)]


@api.get("/sessions/{sid}/results.csv")
def results_csv(sid: int, db: Session = Depends(get_db)):
    get_or_404(db, CountSession, sid)
    buf = io.StringIO()
    w = csv.writer(buf)
    w.writerow(["zone", "gtin", "sku", "style", "color", "size", "description", "expected", "counted", "variance"])
    for r, p, z in _result_rows(db, sid):
        w.writerow([z.code if z else "", r.gtin, p.sku if p else "", p.style if p else "", p.color if p else "",
                    p.size if p else "", p.description if p else "", r.expected, r.counted, r.variance])
    return StreamingResponse(iter([buf.getvalue()]), media_type="text/csv",
                             headers={"Content-Disposition": f'attachment; filename="count_{sid}_results.csv"'})


class ApproveIn(BaseModel):
    user: str | None = None


@api.post("/sessions/{sid}/approve")
def approve(sid: int, body: ApproveIn, db: Session = Depends(get_db)):
    s = get_or_404(db, CountSession, sid)
    if s.status != "closed":
        raise HTTPException(409, "Close the session before approving")
    for r in db.scalars(select(CountResult).where(CountResult.session_id == sid)):
        r.approved = True
    s.status = "approved"
    audit(db, "approve", f"session:{sid}", None, body.user)
    db.commit()
    return {"status": s.status}


@api.post("/sessions/{sid}/post")
def post_results(sid: int, db: Session = Depends(get_db)):
    """Send approved counts to the system of record (Oracle WMS / Retail Pro / CSV)."""
    s = get_or_404(db, CountSession, sid)
    if s.status != "approved":
        raise HTTPException(409, "Approve the session before posting")
    code_col = {"oracle_wms": "oracle_item", "retail_pro": "retailpro_upc"}.get(s.site.system, "sku")
    rows = []
    for r, p, z in _result_rows(db, sid):
        item_code = (getattr(p, code_col) if p else None) or r.gtin
        rows.append((z.code if z else None, item_code, r.counted))
    try:
        response = adapter_for(s.site.system).push_results(s.site, s, rows)
    except Exception as e:
        raise HTTPException(502, f"{s.site.system}: {e}")
    s.status, s.posted_at, s.post_response = "posted", datetime.now(timezone.utc), response
    audit(db, "post", f"session:{sid}", {"system": s.site.system, "lines": len(rows)})
    db.commit()
    return response


@api.get("/dashboard")
def dashboard(db: Session = Depends(get_db)):
    out = []
    for site in db.scalars(select(Site).order_by(Site.code)):
        last = db.scalar(select(CountSession).where(CountSession.site_id == site.id,
                                                    CountSession.status.in_(["closed", "approved", "posted"]))
                         .order_by(CountSession.closed_at.desc()).limit(1))
        acc = None
        if last:
            res = db.scalars(select(CountResult).where(CountResult.session_id == last.id)).all()
            exp = sum(r.expected for r in res)
            acc = round(100 * sum(min(r.expected, r.counted) for r in res) / exp, 1) if exp else None
        open_n = db.scalar(select(func.count()).where(CountSession.site_id == site.id,
                                                       CountSession.status.in_(["open", "counting"])))
        out.append({"site_id": site.id, "site": site.name, "type": site.type, "system": site.system,
                    "open_sessions": open_n, "last_count": last.closed_at if last else None,
                    "last_accuracy_pct": acc})
    return out


# ---------------------------------------------------------------- Conteo Inventario (Android app)
class CountSyncIn(BaseModel):
    device_id: str = "app"


NO_CATEGORY = "Sin categoría"


@api.post("/sites/{site_id}/count/sync")
def sync_store_count(site_id: int, body: CountSyncIn, db: Session = Depends(get_db)):
    """"Sync inventory" button of the app's Conteo Inventario.

    Reuses the store's open count (or creates one), refreshes its expected stock from the store's system
    (Retail Pro / Oracle WMS) or from the stock CSV loaded on the web, and returns the expected units per
    EAN with their category so the app can show progress by category while reading.
    """
    site = get_or_404(db, Site, site_id)
    s = db.scalar(select(CountSession).where(CountSession.site_id == site_id, CountSession.status.in_(["open", "counting"]))
                  .order_by(CountSession.id.desc()).limit(1))
    if s is None:
        stamp = datetime.now(timezone.utc).strftime("%d/%m/%Y")
        s = CountSession(site_id=site_id, name=f"Conteo {site.name} {stamp}", created_by=body.device_id)
        db.add(s)
        db.flush()
        audit(db, "create", f"session:{s.id}", {"from": "app", "device": body.device_id}, body.device_id)

    if site.system != "csv":
        zones = [z for z in site.zones if not s.zone_ids or z.id in s.zone_ids]
        try:
            rows = adapter_for(site.system).pull_expected(site, zones)
        except Exception as e:
            db.rollback()
            raise HTTPException(502, f"{site.system}: {e}")
        _replace_expected(db, s, rows)
        source = site.system
    else:
        stock = db.scalars(select(SiteStock).where(SiteStock.site_id == site_id)).all()
        if stock:
            db.execute(delete(ExpectedStock).where(ExpectedStock.session_id == s.id))
            for r in stock:
                db.add(ExpectedStock(session_id=s.id, gtin=r.gtin, qty=r.qty))
            source = "stock"
        else:
            source = "count"  # keep the expected stock already loaded on this count (web CSV import)
    db.commit()

    rows = db.execute(select(ExpectedStock.gtin, func.sum(ExpectedStock.qty), Product.category, Product.description)
                      .outerjoin(Product, Product.gtin == ExpectedStock.gtin)
                      .where(ExpectedStock.session_id == s.id)
                      .group_by(ExpectedStock.gtin, Product.category, Product.description)).all()
    items = [{"gtin": g, "qty": int(q or 0), "category": (c or NO_CATEGORY), "description": d} for g, q, c, d in rows]
    return {"session": session_summary(db, s), "source": source, "items": items}


# ---------------------------------------------------------------- Historial de conteos (report)
DONE = ("closed", "approved", "posted")


def count_history(db: Session, country: str | None = None, brand: str | None = None, latest_only: bool = False) -> list[dict]:
    """One row per finished count: País, Marca, Tienda, Fecha, Esperadas, Contadas, % Variación, días desde el conteo.

    days_since = whole days from that count to today. A store's latest count more than 7 days old
    (or a store never counted) is flagged overdue. With latest_only, one row per store (never-counted included).
    """
    today = datetime.now(timezone.utc)
    sites = db.scalars(select(Site).order_by(Site.country, Site.brand, Site.name)).all()
    if country:
        sites = [x for x in sites if (x.country or "") == country]
    if brand:
        sites = [x for x in sites if (x.brand or "") == brand]
    if not sites:
        return []
    ids = [x.id for x in sites]
    sessions = db.scalars(select(CountSession).where(CountSession.site_id.in_(ids), CountSession.status.in_(DONE),
                                                     CountSession.closed_at.is_not(None))
                          .order_by(CountSession.closed_at.desc())).all()
    sums = dict(((sid, (e, c)) for sid, e, c in db.execute(
        select(CountResult.session_id, func.sum(CountResult.expected), func.sum(CountResult.counted))
        .where(CountResult.session_id.in_([x.id for x in sessions] or [-1])).group_by(CountResult.session_id))))
    by_site: dict[int, list[CountSession]] = {}
    for x in sessions:
        by_site.setdefault(x.site_id, []).append(x)

    out = []
    for site in sites:
        counts = by_site.get(site.id, [])
        base = {"site_id": site.id, "country": site.country or "", "brand": site.brand or "", "store": site.name,
                "store_code": site.code}
        if not counts:  # never counted: always listed, in red
            out.append({**base, "count_id": None, "count_name": None, "count_date": None, "expected": None,
                        "counted": None, "variance_pct": None, "days_since": None, "is_latest": True, "overdue": True})
            continue
        for i, x in enumerate(counts[:1] if latest_only else counts):
            e, c = sums.get(x.id, (0, 0))
            e, c = int(e or 0), int(c or 0)
            closed = x.closed_at if x.closed_at.tzinfo else x.closed_at.replace(tzinfo=timezone.utc)
            days = (today - closed).days
            out.append({**base, "count_id": x.id, "count_name": x.name, "count_date": closed,
                        "expected": e, "counted": c,
                        "variance_pct": round(100 * (c - e) / e, 1) if e else None,
                        "days_since": days, "is_latest": i == 0, "overdue": i == 0 and days > 7})
    out.sort(key=lambda r: (r["country"], r["brand"], r["store"], -(r["count_date"].timestamp() if r["count_date"] else 0)))
    return out


@api.get("/reports/count-history")
def report_count_history(country: str | None = None, brand: str | None = None, latest_only: bool = False,
                         db: Session = Depends(get_db)):
    return count_history(db, country or None, brand or None, latest_only)


@api.get("/reports/count-history.xlsx")
def report_count_history_xlsx(country: str | None = None, brand: str | None = None, latest_only: bool = False,
                              db: Session = Depends(get_db)):
    from openpyxl import Workbook
    from openpyxl.styles import Font, PatternFill

    rows = count_history(db, country or None, brand or None, latest_only)
    wb = Workbook()
    ws = wb.active
    ws.title = "Historial de conteos"
    head = ["País", "Marca", "Tienda", "Fecha Conteo", "Piezas Esperadas", "Piezas Contadas", "% Variación",
            "Días desde último conteo"]
    ws.append(head)
    for cell in ws[1]:
        cell.font = Font(bold=True, color="FFFFFF")
        cell.fill = PatternFill("solid", fgColor="1F3864")
    red = Font(bold=True, color="CF222E")
    for r in rows:
        ws.append([r["country"], r["brand"], r["store"],
                   r["count_date"].astimezone(timezone.utc).replace(tzinfo=None) if r["count_date"] else "Sin conteos",
                   r["expected"], r["counted"],
                   (r["variance_pct"] / 100) if r["variance_pct"] is not None else None,
                   r["days_since"] if r["days_since"] is not None else "Nunca"])
        n = ws.max_row
        ws.cell(n, 4).number_format = "dd/mm/yyyy"
        ws.cell(n, 7).number_format = "0.0%"
        if r["overdue"]:
            ws.cell(n, 8).font = red
    for col, w in zip("ABCDEFGH", (14, 18, 30, 14, 17, 16, 13, 24)):
        ws.column_dimensions[col].width = w
    ws.freeze_panes = "A2"
    ws.auto_filter.ref = f"A1:H{ws.max_row}"
    buf = io.BytesIO()
    wb.save(buf)
    stamp = datetime.now(timezone.utc).strftime("%Y%m%d")
    return StreamingResponse(iter([buf.getvalue()]),
                             media_type="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                             headers={"Content-Disposition": f'attachment; filename="historial_conteos_{stamp}.xlsx"'})


@api.get("/audit")
def audit_log(limit: int = 100, db: Session = Depends(get_db)):
    rows = db.scalars(select(AuditLog).order_by(AuditLog.id.desc()).limit(limit)).all()
    return [{"at": a.at, "user": a.user, "action": a.action, "entity": a.entity, "detail": a.detail} for a in rows]


app.mount("/api", api)


@app.get("/health")
def health():
    return {"ok": True}


# Serve the built web app (web/dist) from the same server in production.
WEB_DIST = Path(__file__).resolve().parents[2] / "web" / "dist"
if WEB_DIST.exists():
    app.mount("/assets", StaticFiles(directory=WEB_DIST / "assets"), name="assets")

    @app.get("/{path:path}", include_in_schema=False)
    def spa(path: str):
        f = WEB_DIST / path
        return FileResponse(f if path and f.is_file() else WEB_DIST / "index.html")
