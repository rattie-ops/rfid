import io
import os

os.environ["DATABASE_URL"] = "sqlite:///./test_rfid.db"
if os.path.exists("test_rfid.db"):
    os.remove("test_rfid.db")

from fastapi.testclient import TestClient  # noqa: E402

from app import epc as epclib  # noqa: E402
from app.main import app  # noqa: E402

client = TestClient(app)

# GS1 published example: urn:epc:id:sgtin:0614141.812345.6789 <-> 3074257BF7194E4000001A85
GS1_EPC = "3074257BF7194E4000001A85"


def test_decode_gs1_example():
    s = epclib.decode_sgtin96(GS1_EPC)
    assert s.uri == "urn:epc:id:sgtin:0614141.812345.6789"
    assert s.gtin14 == "80614141123458"


def test_encode_roundtrip():
    assert epclib.encode_sgtin96("80614141123458", 7, 6789, filter_value=3) == GS1_EPC
    epc = epclib.encode_sgtin96("7501234001014", 7, 42)
    assert epclib.decode_sgtin96(epc).gtin14 == "07501234001014"
    assert epclib.decode_sgtin96(epc).serial == 42


def test_bad_gtin():
    try:
        epclib.normalize_gtin("7501234001015")
        assert False
    except epclib.EpcError:
        pass


def csv_file(text):
    return {"file": ("f.csv", io.BytesIO(text.encode()), "text/csv")}


def test_full_count_flow():
    site = client.post("/api/sites", json={"code": "S1", "name": "Store 1", "type": "store"}).json()["id"]
    g1, g2, g3 = "07501234001014", "07501234001021", "07501234001038"
    for g in (g1, g2, g3):
        epclib.normalize_gtin(g)
    r = client.post("/api/products/import", files=csv_file(
        f"gtin,sku,style,color,size\n{g1},TEE-S,TEE,White,S\n{g2},TEE-M,TEE,White,M\n{g3},TEE-L,TEE,White,L\n"))
    assert r.json()["imported"] == 3
    sid = client.post("/api/sessions", json={"site_id": site, "name": "t"}).json()["id"]
    r = client.post(f"/api/sessions/{sid}/expected/import", files=csv_file(f"item,qty\n{g1},3\nTEE-M,2\nNOPE,5\n"))
    assert r.json()["lines"] == 2 and r.json()["unmatched_count"] == 1

    reads = [epclib.encode_sgtin96(g1, 7, i) for i in (1, 2, 3)]          # all 3 of g1
    reads += [epclib.encode_sgtin96(g2, 7, 1)]                            # 1 of 2 g2
    reads += [epclib.encode_sgtin96(g3, 7, 1)]                            # 1 unexpected g3
    reads += ["E2801170000002AAAAAAAAAA"]                                 # unknown tag
    body = {"device_id": "T", "reads": [{"epc": e} for e in reads + reads]}  # duplicates
    r = client.post(f"/api/sessions/{sid}/reads", json=body).json()
    assert r["total_unique"] == 6
    r = client.post(f"/api/sessions/{sid}/reads", json=body).json()
    assert r["new_unique"] == 0

    totals = client.post(f"/api/sessions/{sid}/close").json()
    assert totals["expected"] == 5 and totals["counted"] == 5
    assert totals["over"] == 1 and totals["under"] == 1 and totals["unknown_epcs"] == 1
    assert totals["accuracy_pct"] == 80.0

    res = {x["sku"]: x for x in client.get(f"/api/sessions/{sid}/results").json()}
    assert res["TEE-M"]["variance"] == -1 and res["TEE-L"]["variance"] == 1 and res["TEE-S"]["variance"] == 0
    assert client.post(f"/api/sessions/{sid}/reads", json=body).status_code == 409
    assert client.post(f"/api/sessions/{sid}/post").status_code == 409
    assert client.post(f"/api/sessions/{sid}/approve", json={"user": "sup"}).json()["status"] == "approved"
    assert client.post(f"/api/sessions/{sid}/post").json()["mode"] == "csv"
    assert "TEE-M" in client.get(f"/api/sessions/{sid}/results.csv").text


def test_encode_next_allocates_serials():
    a = client.post("/api/encode/next", json={"gtin": "07501234001014", "count": 2}).json()["epcs"]
    b = client.post("/api/encode/next", json={"gtin": "07501234001014", "count": 1}).json()["epcs"]
    serials = [epclib.decode_sgtin96(e).serial for e in a + b]
    assert serials == [1, 2, 3]
    info = client.get(f"/api/epc/{b[0]}").json()
    assert info["gtin"] == "07501234001014" and info["product"]["sku"] == "TEE-S"


def test_sites_country_brand_and_stock_sync_for_app():
    g1, g2 = "07501234001014", "07501234001021"
    client.post("/api/products/import", files=csv_file(
        f"gtin,sku,category\n{g1},TEE-S,Camisetas\n{g2},TEE-M,\n"))
    sid = client.post("/api/sites", json={"code": "PA-TH-01", "name": "TH Albrook", "type": "store",
                                          "country": "Panamá", "brand": "Tommy Hilfiger"}).json()["id"]
    site = next(x for x in client.get("/api/sites").json() if x["id"] == sid)
    assert site["country"] == "Panamá" and site["brand"] == "Tommy Hilfiger"
    assert client.patch(f"/api/sites/{sid}", json={"brand": "Calvin Klein"}).json()["brand"] == "Calvin Klein"

    r = client.post(f"/api/sites/{sid}/stock/import", files=csv_file(f"item,qty\n{g1},4\n{g2},2\nNOPE,1\n")).json()
    assert r["lines"] == 2 and r["units"] == 6 and r["unmatched_count"] == 1

    a = client.post(f"/api/sites/{sid}/count/sync", json={"device_id": "TC22-1"}).json()
    assert a["source"] == "stock"
    items = {x["gtin"]: x for x in a["items"]}
    assert items[g1]["qty"] == 4 and items[g1]["category"] == "Camisetas"
    assert items[g2]["category"] == "Sin categoría"
    # pressing sync again reuses the same open count
    b = client.post(f"/api/sites/{sid}/count/sync", json={"device_id": "TC22-1"}).json()
    assert b["session"]["id"] == a["session"]["id"]


def test_count_history_report():
    from datetime import timedelta
    from app.db import SessionLocal
    from app.models import CountSession as CS

    g1 = "07501234001014"
    s_old = client.post("/api/sites", json={"code": "PA-CK-02", "name": "CK Multiplaza", "type": "store",
                                            "country": "Panamá", "brand": "Calvin Klein"}).json()["id"]
    s_new = client.post("/api/sites", json={"code": "CR-TH-01", "name": "TH Escazú", "type": "store",
                                            "country": "Costa Rica", "brand": "Tommy Hilfiger"}).json()["id"]
    s_never = client.post("/api/sites", json={"code": "CR-TH-02", "name": "TH Lincoln", "type": "store",
                                              "country": "Costa Rica", "brand": "Tommy Hilfiger"}).json()["id"]

    def count(site, expected, read, days_ago):
        cid = client.post("/api/sessions", json={"site_id": site, "name": "c"}).json()["id"]
        client.post(f"/api/sessions/{cid}/expected/import", files=csv_file(f"item,qty\n{g1},{expected}\n"))
        reads = [{"epc": epclib.encode_sgtin96(g1, 7, 1000 + i)} for i in range(read)]
        client.post(f"/api/sessions/{cid}/reads", json={"device_id": "T", "reads": reads})
        client.post(f"/api/sessions/{cid}/close")
        with SessionLocal() as db:  # backdate the count
            x = db.get(CS, cid)
            x.closed_at = x.closed_at - timedelta(days=days_ago)
            db.commit()
        return cid

    count(s_old, 10, 8, days_ago=20)
    count(s_old, 10, 9, days_ago=10)
    count(s_new, 20, 21, days_ago=2)

    rows = client.get("/api/reports/count-history").json()
    mine = [r for r in rows if r["site_id"] in (s_old, s_new, s_never)]
    assert len(mine) == 4                                   # 2 + 1 + never counted
    ck = [r for r in mine if r["site_id"] == s_old]
    assert [r["days_since"] for r in ck] == [10, 20]        # newest first
    assert ck[0]["variance_pct"] == -10.0 and ck[0]["overdue"] and not ck[1]["overdue"]
    th = next(r for r in mine if r["site_id"] == s_new)
    assert th["variance_pct"] == 5.0 and not th["overdue"] and th["expected"] == 20 and th["counted"] == 21
    never = next(r for r in mine if r["site_id"] == s_never)
    assert never["count_date"] is None and never["overdue"]

    latest = client.get("/api/reports/count-history?latest_only=true&country=Costa Rica").json()
    assert {r["store"] for r in latest} == {"TH Escazú", "TH Lincoln"}
    assert len(client.get("/api/reports/count-history?brand=Calvin Klein&latest_only=true").json()) == 2  # incl. TH Albrook renamed to CK

    x = client.get("/api/reports/count-history.xlsx?latest_only=true")
    assert x.status_code == 200 and x.content[:2] == b"PK"
    from openpyxl import load_workbook
    ws = load_workbook(io.BytesIO(x.content)).active
    assert ws["A1"].value == "País" and ws["H1"].value == "Días desde último conteo"


def test_migration_adds_new_columns(tmp_path):
    import sqlite3
    from sqlalchemy import create_engine, inspect
    import app.db as dbmod
    path = tmp_path / "old.db"
    con = sqlite3.connect(path)
    con.execute("CREATE TABLE site (id INTEGER PRIMARY KEY, code VARCHAR(32), name VARCHAR(128), type VARCHAR(16), system VARCHAR(16), external_id VARCHAR(64))")
    con.execute("CREATE TABLE product (gtin VARCHAR(14) PRIMARY KEY, sku VARCHAR(64))")
    con.commit(); con.close()
    old = dbmod.engine
    dbmod.engine = create_engine(f"sqlite:///{path}")
    try:
        dbmod.migrate()
        dbmod.migrate()  # idempotent
        insp = inspect(dbmod.engine)
        assert {"country", "brand"} <= {c["name"] for c in insp.get_columns("site")}
        assert "category" in {c["name"] for c in insp.get_columns("product")}
    finally:
        dbmod.engine = old
