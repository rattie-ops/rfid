"""Create demo data: 2 sites, 19 apparel/footwear SKU-sizes, one count session with expected stock.

Usage (from backend/):  python seed_demo.py
Then simulate a count:   python simulate_count.py <session_id>
"""
import random

from app import epc as epclib
from app.db import Base, SessionLocal, engine
from app.models import CountSession, ExpectedStock, Product, Site, Zone

PREFIX = "7501234"  # demo GS1 company prefix (7 digits) -> COMPANY_PREFIX_LEN=7


def gtin(item_ref: int) -> str:
    body = "0" + PREFIX + f"{item_ref:05d}"
    return body + str(epclib.gs1_check_digit(body))


def main():
    Base.metadata.create_all(engine)
    db = SessionLocal()
    if db.query(Site).count():
        print("Database already has data; delete rfid.db to reseed.")
        return
    store = Site(code="ST001", name="Store 001 - Mall", type="store", system="csv", external_id="1",
                 country="Panamá", brand="Demo")
    wh = Site(code="WH01", name="Main warehouse", type="warehouse", system="csv", external_id="WH01",
              country="Panamá", brand="Demo")
    db.add_all([store, wh])
    db.flush()
    db.add_all([Zone(site_id=store.id, code="FLOOR", name="Sales floor"),
                Zone(site_id=store.id, code="BACK", name="Backroom"),
                Zone(site_id=wh.id, code="A-01-01", name="Aisle A rack 01 level 01"),
                Zone(site_id=wh.id, code="A-01-02", name="Aisle A rack 01 level 02")])
    ref = 100
    styles = [("TSH-100", "Basic tee", ["White", "Black"], ["S", "M", "L"], "Camisetas"),
              ("JNS-200", "Slim jeans", ["Indigo"], ["28", "30", "32", "34"], "Jeans"),
              ("SNK-300", "Runner sneaker", ["Grey"], ["39", "40", "41", "42", "43"], "Calzado"),
              ("HOD-400", "Hoodie", ["Navy"], ["S", "M", "L", "XL"], "Sudaderas")]
    products = []
    for style, desc, colors, sizes, category in styles:
        for color in colors:
            for size in sizes:
                ref += 1
                g = gtin(ref)
                p = Product(gtin=g, sku=f"{style}-{color[:3].upper()}-{size}", style=style, color=color, size=size,
                            description=desc, category=category, oracle_item=f"{style}{color[:3].upper()}{size}", retailpro_upc=g[1:])
                products.append(p)
    db.add_all(products)
    s = CountSession(site_id=store.id, name="Store 001 full count (demo)", created_by="demo")
    db.add(s)
    db.flush()
    random.seed(7)
    for p in products:
        db.add(ExpectedStock(session_id=s.id, gtin=p.gtin, qty=random.randint(3, 15)))
    db.commit()
    print(f"Seeded {len(products)} products, 2 sites, session id={s.id}")


if __name__ == "__main__":
    main()
