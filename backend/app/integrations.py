"""Adapters to the systems of record.

Each adapter does two things:
  pull_expected(site, zones) -> list of (zone_code | None, item_code, qty)
  push_results(site, session, rows) -> dict (response stored on the session)

`item_code` is matched to the product master by GTIN, SKU, Oracle item or Retail Pro UPC.

IMPORTANT: the Oracle WMS and Retail Pro calls below follow the public docs but field names and
filters vary by version. Validate them against your Oracle WMS REST API Guide and your Prism
API Explorer (http://<prism-server>/api-explorer) before enabling them in production.
"""
from __future__ import annotations

import csv
import io
import os
from datetime import datetime, timezone

import httpx


class Adapter:
    name = "base"

    def pull_expected(self, site, zones) -> list[tuple[str | None, str, int]]:
        raise NotImplementedError

    def push_results(self, site, session, rows) -> dict:
        raise NotImplementedError


class CsvAdapter(Adapter):
    """Phase 1: expected stock comes from an uploaded CSV, results go out as a CSV download."""
    name = "csv"

    def pull_expected(self, site, zones):
        raise ValueError("CSV sites have no live source: upload the expected-stock CSV instead.")

    def push_results(self, site, session, rows):
        return {"mode": "csv", "message": "Download results.csv and load it into the system of record."}


class OracleWmsAdapter(Adapter):
    """Oracle WMS Cloud (lgfapi v10). Env: ORACLE_WMS_BASE_URL (…/<env>), ORACLE_WMS_USER, ORACLE_WMS_PASSWORD."""
    name = "oracle_wms"

    def __init__(self):
        self.base = os.environ.get("ORACLE_WMS_BASE_URL", "").rstrip("/")
        self.auth = (os.environ.get("ORACLE_WMS_USER", ""), os.environ.get("ORACLE_WMS_PASSWORD", ""))

    def _client(self):
        if not self.base:
            raise ValueError("ORACLE_WMS_BASE_URL is not configured")
        return httpx.Client(base_url=self.base, auth=self.auth, timeout=60)

    def pull_expected(self, site, zones):
        # Inventory entity, filtered by facility (and location when zones are given). Paginated via "next_page".
        out = []
        zone_codes = {z.code for z in zones}
        with self._client() as c:
            url = "/wms/lgfapi/v10/entity/inventory/"
            params = {"facility_id__code": site.external_id, "fields": "location_id__barcode,item_id__code,curr_qty"}
            while url:
                r = c.get(url, params=params)
                r.raise_for_status()
                data = r.json()
                for row in data.get("results", []):
                    loc = row.get("location_id__barcode")
                    if zone_codes and loc not in zone_codes:
                        continue
                    out.append((loc, row["item_id__code"], int(float(row.get("curr_qty", 0)))))
                url, params = data.get("next_page"), None
        return out

    def push_results(self, site, session, rows):
        # Cycle Count List API: one entry per location with the counted items.
        # WMS applies INVN_ADJ_APPROVAL_REQUIRED to decide if adjustments need approval in WMS.
        by_loc: dict[str, list] = {}
        for zone_code, item_code, counted in rows:
            by_loc.setdefault(zone_code, []).append({"item_code": item_code, "qty": counted})
        ts = datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%S")
        payload = {
            "facility_code": site.external_id,
            "mhe_system": "RFID",
            "cycle_count_list": [
                {"location_barcode": loc, "count_ts": ts, "inventory": items} for loc, items in by_loc.items()
            ],
        }
        with self._client() as c:
            r = c.post("/wms/lgfapi/v10/cycle_count_info/cycle_count_list/", json=payload)
            return {"status_code": r.status_code, "body": r.text[:4000]}


class RetailProAdapter(Adapter):
    """Retail Pro Prism. Env: PRISM_BASE_URL, PRISM_USER, PRISM_PASSWORD, PRISM_WORKSTATION.

    Push builds a Physical Inventory count file (UPC,qty) that Prism's PI area imports, which keeps
    Retail Pro's own variance and adjustment memo. Switch to the PISheetUpdate endpoint once tested.
    """
    name = "retail_pro"

    def __init__(self):
        self.base = os.environ.get("PRISM_BASE_URL", "").rstrip("/")

    def _login(self, c: httpx.Client) -> None:
        # Prism nonce handshake: GET /v1/rest/auth -> Auth-Nonce; respond and log in -> Auth-Session.
        r = c.get("/v1/rest/auth")
        nonce = int(r.headers["Auth-Nonce"])
        resp = (nonce // 13) % 99999 * 17
        r = c.get(
            "/v1/rest/auth",
            params={"usr": os.environ.get("PRISM_USER", ""), "pwd": os.environ.get("PRISM_PASSWORD", "")},
            headers={"Auth-Nonce": str(nonce), "Auth-Nonce-Response": str(resp)},
        )
        r.raise_for_status()
        c.headers["Auth-Session"] = r.headers["Auth-Session"]
        c.get("/v1/rest/sit", params={"ws": os.environ.get("PRISM_WORKSTATION", "RFID")})

    def pull_expected(self, site, zones):
        if not self.base:
            raise ValueError("PRISM_BASE_URL is not configured")
        out = []
        with httpx.Client(base_url=self.base, timeout=60) as c:
            self._login(c)
            # Store on-hand per item. Columns/filters must be confirmed in API Explorer for your version.
            r = c.get(
                "/api/backoffice/inventory",
                params={"cols": "upc,quantity", "filter": f"(storeno,eq,{site.external_id})", "page_size": 5000},
            )
            r.raise_for_status()
            for row in r.json().get("data", []):
                if row.get("upc") and int(float(row.get("quantity") or 0)) > 0:
                    out.append((None, str(row["upc"]), int(float(row["quantity"]))))
        return out

    def push_results(self, site, session, rows):
        buf = io.StringIO()
        w = csv.writer(buf)
        w.writerow(["UPC", "QTY"])
        for _zone, item_code, counted in rows:
            if counted:
                w.writerow([item_code, counted])
        return {"mode": "pi_file", "filename": f"PI_{site.code}_{session.id}.csv", "content": buf.getvalue()}


ADAPTERS = {"csv": CsvAdapter, "oracle_wms": OracleWmsAdapter, "retail_pro": RetailProAdapter}


def adapter_for(system: str) -> Adapter:
    return ADAPTERS.get(system, CsvAdapter)()
