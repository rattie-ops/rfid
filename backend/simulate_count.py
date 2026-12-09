"""Simulate a handheld count against a running backend (no reader needed).

Reads ~95% of expected units, plus a few extra units and one unknown tag, in batches of 500
- the same calls the Android app makes.

Usage: python simulate_count.py <session_id> [--url http://localhost:8000]
"""
import argparse
import random

import httpx

from app import epc as epclib


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("session_id", type=int)
    ap.add_argument("--url", default="http://localhost:8000")
    ap.add_argument("--prefix-len", type=int, default=7)
    a = ap.parse_args()
    api = httpx.Client(base_url=a.url + "/api", timeout=30)

    # Pull expected stock back via the results of a dry run is not possible before close,
    # so read the product master and the demo expectations from the DB directly.
    from app.db import SessionLocal
    from app.models import ExpectedStock
    db = SessionLocal()
    expected = db.query(ExpectedStock).filter_by(session_id=a.session_id).all()
    random.seed(1)
    epcs = []
    for e in expected:
        found = e.qty - (1 if random.random() < 0.3 else 0)   # some units missing
        found += 1 if random.random() < 0.1 else 0            # some unexpected extras
        epcs += [epclib.encode_sgtin96(e.gtin, a.prefix_len, serial) for serial in range(1, found + 1)]
    epcs.append("E28011700000020A1B2C3D4E")  # a tag that is not SGTIN-96 and not mapped
    random.shuffle(epcs)
    reads = epcs + random.sample(epcs, k=len(epcs) // 3)  # duplicates, like a real sweep
    for i in range(0, len(reads), 500):
        r = api.post(f"/sessions/{a.session_id}/reads",
                     json={"device_id": "SIM-RFD40", "reads": [{"epc": x, "rssi": -55} for x in reads[i:i + 500]]})
        r.raise_for_status()
        print(r.json())
    print("close ->", api.post(f"/sessions/{a.session_id}/close").json())


if __name__ == "__main__":
    main()
