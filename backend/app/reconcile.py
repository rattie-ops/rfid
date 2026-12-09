from collections import Counter, defaultdict

from sqlalchemy import delete, select
from sqlalchemy.orm import Session

from .models import CountRead, CountResult, CountSession, ExpectedStock


def reconcile(db: Session, session: CountSession) -> dict:
    """Compare unique EPCs read against expected stock, one result row per (zone?, GTIN).

    If every expected row has a zone, the comparison is per zone (warehouse locations).
    Otherwise it is per site (typical for store systems that only know on-hand by store).
    """
    expected_rows = db.scalars(select(ExpectedStock).where(ExpectedStock.session_id == session.id)).all()
    reads = db.scalars(select(CountRead).where(CountRead.session_id == session.id)).all()

    by_zone = bool(expected_rows) and all(r.zone_id is not None for r in expected_rows)

    expected: dict[tuple, int] = defaultdict(int)
    for r in expected_rows:
        expected[(r.zone_id if by_zone else None, r.gtin)] += r.qty

    counted: Counter = Counter()
    unknown = 0
    for r in reads:
        if r.gtin is None:
            unknown += 1
            continue
        counted[(r.zone_id if by_zone else None, r.gtin)] += 1

    db.execute(delete(CountResult).where(CountResult.session_id == session.id))
    totals = {"expected": 0, "counted": 0, "over": 0, "under": 0, "matched_lines": 0, "lines": 0}
    for key in sorted(set(expected) | set(counted), key=lambda k: (k[0] or 0, k[1])):
        zone_id, gtin = key
        e, c = expected.get(key, 0), counted.get(key, 0)
        db.add(CountResult(session_id=session.id, zone_id=zone_id, gtin=gtin, expected=e, counted=c, variance=c - e))
        totals["expected"] += e
        totals["counted"] += c
        totals["lines"] += 1
        if c > e:
            totals["over"] += c - e
        elif c < e:
            totals["under"] += e - c
        else:
            totals["matched_lines"] += 1
    totals["unknown_epcs"] = unknown
    totals["by_zone"] = by_zone
    # Unit accuracy: share of expected units that were found, without counting overs as hits.
    found = sum(min(expected.get(k, 0), counted.get(k, 0)) for k in expected)
    totals["accuracy_pct"] = round(100 * found / totals["expected"], 2) if totals["expected"] else None
    return totals
