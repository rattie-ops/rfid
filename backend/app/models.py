from datetime import datetime, timezone

from sqlalchemy import JSON, Boolean, DateTime, ForeignKey, Integer, String, UniqueConstraint
from sqlalchemy.orm import Mapped, mapped_column, relationship

from .db import Base


def now() -> datetime:
    return datetime.now(timezone.utc)


class Site(Base):
    __tablename__ = "site"
    id: Mapped[int] = mapped_column(primary_key=True)
    code: Mapped[str] = mapped_column(String(32), unique=True)
    name: Mapped[str] = mapped_column(String(128))
    type: Mapped[str] = mapped_column(String(16))  # warehouse | store
    system: Mapped[str] = mapped_column(String(16), default="csv")  # oracle_wms | retail_pro | csv
    external_id: Mapped[str | None] = mapped_column(String(64))  # Oracle facility code / Prism store number
    country: Mapped[str | None] = mapped_column(String(64))      # País (count history report)
    brand: Mapped[str | None] = mapped_column(String(64))        # Marca (count history report)
    zones: Mapped[list["Zone"]] = relationship(back_populates="site", cascade="all, delete-orphan")


class Zone(Base):
    __tablename__ = "zone"
    __table_args__ = (UniqueConstraint("site_id", "code"),)
    id: Mapped[int] = mapped_column(primary_key=True)
    site_id: Mapped[int] = mapped_column(ForeignKey("site.id"))
    code: Mapped[str] = mapped_column(String(64))  # e.g. Oracle location barcode or "SALESFLOOR"
    name: Mapped[str] = mapped_column(String(128))
    site: Mapped[Site] = relationship(back_populates="zones")


class Product(Base):
    __tablename__ = "product"
    gtin: Mapped[str] = mapped_column(String(14), primary_key=True)  # GTIN-14
    sku: Mapped[str] = mapped_column(String(64), index=True)
    style: Mapped[str | None] = mapped_column(String(64))
    color: Mapped[str | None] = mapped_column(String(64))
    size: Mapped[str | None] = mapped_column(String(32))
    description: Mapped[str | None] = mapped_column(String(256))
    oracle_item: Mapped[str | None] = mapped_column(String(64), index=True)
    retailpro_upc: Mapped[str | None] = mapped_column(String(64), index=True)
    category: Mapped[str | None] = mapped_column(String(64))     # Categoría (Conteo Inventario on the app)


class EpcMap(Base):
    """Legacy / non-GS1 tags mapped explicitly to a GTIN."""
    __tablename__ = "epc_map"
    epc: Mapped[str] = mapped_column(String(64), primary_key=True)
    gtin: Mapped[str] = mapped_column(ForeignKey("product.gtin"))


class SerialCounter(Base):
    """Next serial to hand out per GTIN when encoding tags in-house."""
    __tablename__ = "serial_counter"
    gtin: Mapped[str] = mapped_column(String(14), primary_key=True)
    next_serial: Mapped[int] = mapped_column(Integer, default=1)


class SiteStock(Base):
    """On-hand per store, imported from a CSV. Used as expected stock when the site's system is 'csv'."""
    __tablename__ = "site_stock"
    __table_args__ = (UniqueConstraint("site_id", "gtin"),)
    id: Mapped[int] = mapped_column(primary_key=True)
    site_id: Mapped[int] = mapped_column(ForeignKey("site.id"), index=True)
    gtin: Mapped[str] = mapped_column(String(14))
    qty: Mapped[int] = mapped_column(Integer)
    updated_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), default=now)


class CountSession(Base):
    __tablename__ = "count_session"
    id: Mapped[int] = mapped_column(primary_key=True)
    site_id: Mapped[int] = mapped_column(ForeignKey("site.id"))
    name: Mapped[str] = mapped_column(String(128))
    zone_ids: Mapped[list] = mapped_column(JSON, default=list)  # empty = whole site
    status: Mapped[str] = mapped_column(String(16), default="open")
    # open -> counting -> closed -> approved -> posted
    created_by: Mapped[str | None] = mapped_column(String(64))
    created_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), default=now)
    closed_at: Mapped[datetime | None] = mapped_column(DateTime(timezone=True))
    posted_at: Mapped[datetime | None] = mapped_column(DateTime(timezone=True))
    post_response: Mapped[dict | None] = mapped_column(JSON)
    site: Mapped[Site] = relationship()


class ExpectedStock(Base):
    __tablename__ = "expected_stock"
    id: Mapped[int] = mapped_column(primary_key=True)
    session_id: Mapped[int] = mapped_column(ForeignKey("count_session.id"), index=True)
    zone_id: Mapped[int | None] = mapped_column(ForeignKey("zone.id"))
    gtin: Mapped[str] = mapped_column(String(14))
    qty: Mapped[int] = mapped_column(Integer)


class CountRead(Base):
    """One row per unique EPC per session (reads are de-duplicated on upsert)."""
    __tablename__ = "count_read"
    __table_args__ = (UniqueConstraint("session_id", "epc"),)
    id: Mapped[int] = mapped_column(primary_key=True)
    session_id: Mapped[int] = mapped_column(ForeignKey("count_session.id"), index=True)
    epc: Mapped[str] = mapped_column(String(64))
    gtin: Mapped[str | None] = mapped_column(String(14))  # None = unknown tag
    zone_id: Mapped[int | None] = mapped_column(ForeignKey("zone.id"))
    device_id: Mapped[str | None] = mapped_column(String(64))
    rssi: Mapped[int | None] = mapped_column(Integer)
    first_seen: Mapped[datetime] = mapped_column(DateTime(timezone=True), default=now)


class CountResult(Base):
    __tablename__ = "count_result"
    id: Mapped[int] = mapped_column(primary_key=True)
    session_id: Mapped[int] = mapped_column(ForeignKey("count_session.id"), index=True)
    zone_id: Mapped[int | None] = mapped_column(ForeignKey("zone.id"))
    gtin: Mapped[str] = mapped_column(String(14))
    expected: Mapped[int] = mapped_column(Integer, default=0)
    counted: Mapped[int] = mapped_column(Integer, default=0)
    variance: Mapped[int] = mapped_column(Integer, default=0)
    approved: Mapped[bool] = mapped_column(Boolean, default=False)


class AuditLog(Base):
    __tablename__ = "audit_log"
    id: Mapped[int] = mapped_column(primary_key=True)
    at: Mapped[datetime] = mapped_column(DateTime(timezone=True), default=now)
    user: Mapped[str | None] = mapped_column(String(64))
    action: Mapped[str] = mapped_column(String(64))
    entity: Mapped[str] = mapped_column(String(64))
    detail: Mapped[dict | None] = mapped_column(JSON)
