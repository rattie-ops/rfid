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


def test_missing_leading_zeros_are_added():
    assert epclib.normalize_gtin("12345678905") == "00012345678905"
    assert epclib.normalize_gtin("012345678905") == "00012345678905"
    assert epclib.encode_sgtin96("12345678905", 6, 5) == epclib.encode_sgtin96("012345678905", 6, 5)
