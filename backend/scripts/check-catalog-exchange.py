"""Round-trip a friend's ETF, a stock report and full quote history in the disposable CI database."""
import csv
import io
import json
import os
import uuid
import zipfile
from http.cookiejar import CookieJar
from urllib.error import HTTPError
from urllib.request import build_opener, HTTPCookieProcessor, Request

base = "http://127.0.0.1:8080/api/v1"
client = build_opener(HTTPCookieProcessor(CookieJar()))


def post(path, body, content_type="application/json", expected=200):
    if content_type == "application/json":
        body = json.dumps(body).encode()
    request = Request(base + path, data=body, headers={"Content-Type": content_type, "X-Stockify-Request": "1"})
    try:
        response = client.open(request, timeout=30)
    except HTTPError as error:
        response = error
    with response:
        payload = response.read()
        assert response.status == expected, (path, response.status, payload[:500])
        return payload


def upload(data, expected=200):
    return json.loads(post("/catalog/exchange/import/zip", data, "application/octet-stream", expected))


def export_zip(ids):
    raw = post("/catalog/exchange/export/zip", {"ids": ids})
    with zipfile.ZipFile(io.BytesIO(raw)) as archive:
        assert set(archive.namelist()) == {"stockify-v1/" + n + ".csv" for n in ("catalog", "prices", "reports", "valuations")}
        return {name: list(csv.reader(io.StringIO(archive.read(name).decode()))) for name in archive.namelist()}


def pack(tables):
    out = io.BytesIO()
    with zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED) as archive:
        for name, rows in tables.items():
            text = io.StringIO(newline="")
            csv.writer(text).writerows(rows)
            archive.writestr(name, text.getvalue())
    return out.getvalue()


post("/auth/login", {"email": os.environ["STOCKIFY_SMOKE_EMAIL"], "password": os.environ["STOCKIFY_SMOKE_PASSWORD"]})
tag = uuid.uuid4().hex[:12]
local, remote, stock = [prefix + tag for prefix in ("local-", "friend-", "stock-")]
isin = "DE" + str(uuid.uuid4().int % 10**10).zfill(10)
issuer = "Example " + tag
csv_file = f'\ufeffid;name;kind;symbol;currency;isin;issuer;benchmark\r\n{local};"Welt; ETF";ETF;WET;EUR;{isin};{issuer};Testindex\r\n'
seed = io.BytesIO()
with zipfile.ZipFile(seed, "w") as archive:
    archive.writestr("catalog.csv", csv_file.encode())
assert upload(seed.getvalue())["instruments"]["added"] == 1
finder_zip = io.BytesIO()
with zipfile.ZipFile(finder_zip, "w") as archive:
    archive.writestr("stockify-v1/", b"")
    archive.writestr("__MACOSX/._stockify-v1", b"Finder metadata")
    archive.writestr("stockify-v1/catalog.csv", csv_file.encode())
    archive.writestr("__MACOSX/stockify-v1/._catalog.csv", b"Finder metadata")
    archive.writestr("stockify-v1/.DS_Store", b"Finder metadata")
    archive.writestr("stockify-v1/._catalog.csv", b"AppleDouble sidecar")
assert upload(finder_zip.getvalue())["instruments"]["existing"] == 1
assert "Unbekannte Datei im Stockify-ZIP" in upload(pack({"stockify-v1/unknown.csv": [["unknown"]]}), 400)["detail"]
tables = export_zip([local])
catalog = tables["stockify-v1/catalog.csv"]
assert len(catalog) == 2 and catalog[1][catalog[0].index("name")] == "Welt; ETF"
catalog[1][catalog[0].index("id")] = remote
catalog[1][catalog[0].index("name")] = "Foreign display name"


def add(part, **data):
    rows = tables["stockify-v1/" + part + ".csv"]
    assert set(data) <= set(rows[0])
    rows.append([data.get(key, "") for key in rows[0]])


add("catalog", id=stock, name="Test Stock", kind="STOCK", symbol="ST", currency="EUR", issuer=issuer)
add("prices", instrument_id=remote, venue="XETRA", symbol="WET", currency="EUR", source="EODHD.WET.XETRA",
    quote_date="2024-12-30", open_price="18", high_price="21", low_price="17", close_price="20", volume="1234", adjusted_close="19.75")
add("reports", issuer=issuer, fiscal_year="2024", fiscal_period="FY", period_end="2024-12-31", source="MANUAL", currency="EUR", revenue="1500")
add("valuations", instrument_id=stock, source="MANUAL", as_of_date="2024-12-30", pe_ttm="11.25")
result = upload(pack(tables))
assert result["instruments"] == {"added": 1, "existing": 1}
assert all(result[k]["added"] == 1 for k in ("prices", "reports", "valuations"))
assert all(v["added"] == 0 for v in upload(pack(tables)).values())
result_tables = export_zip([local, stock])
quotes = result_tables["stockify-v1/prices.csv"]
quote = dict(zip(quotes[0], quotes[1]))
assert quote["instrument_id"] == local and quote["venue"] == "XETRA" and float(quote["adjusted_close"]) == 19.75
assert "Welt; ETF" in str(result_tables["stockify-v1/catalog.csv"])
assert issuer in str(result_tables["stockify-v1/reports.csv"])
partial = post("/catalog/exchange/export/zip", {"ids": [stock], "parts": ["REPORTS"]})
with zipfile.ZipFile(io.BytesIO(partial)) as archive:
    assert archive.namelist() == ["stockify-v1/reports.csv"]
assert upload(partial)["reports"]["existing"] == 1
second = list(quotes[1])
second[quotes[0].index("quote_date")] = "2024-12-31"
assert upload(pack({"prices.csv": quotes, "prices-0002.csv": [quotes[0], second]}))["prices"] == {"added": 1, "existing": 1}
# An invalid reference rolls back the preceding insertion of a new instrument.
extra = "rollback-" + tag
add("catalog", id=extra, name="Rollback", kind="STOCK", symbol="R", currency="EUR")
add("prices", instrument_id="unlisted-" + tag)
upload(pack(tables), 409)
post("/catalog/exchange/export/zip", {"ids": [extra]}, expected=400)
print("ZIP catalogue exchange, identifier remapping, local precedence, replay and rollback passed.")
