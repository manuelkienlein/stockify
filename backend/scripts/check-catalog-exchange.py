"""Round-trip a friend's ETF, a stock report and full quote history in the disposable CI database."""
import csv
import io
import json
import os
import uuid
import zipfile
from datetime import date, timedelta
from http.cookiejar import CookieJar
from urllib.error import HTTPError
from urllib.parse import urlsplit
from urllib.request import build_opener, HTTPCookieProcessor, Request

base = os.environ.get("STOCKIFY_API_URL", "http://127.0.0.1:8080").rstrip("/")
url = urlsplit(base)
if url.scheme != "http" or url.hostname not in ("127.0.0.1", "localhost", "::1") or url.username or url.password:
    raise ValueError("Use a local HTTP endpoint for the catalog test")
base += "/api/v1"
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
        assert set(archive.namelist()) == {"stockify-data/" + n + ".csv" for n in ("catalog", "prices", "reports", "valuations", "splits", "fx_rates")}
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
    archive.writestr("stockify-data/", b"")
    archive.writestr("__MACOSX/._stockify-data", b"Finder metadata")
    archive.writestr("stockify-data/catalog.csv", csv_file.encode())
    archive.writestr("__MACOSX/stockify-data/._catalog.csv", b"Finder metadata")
    archive.writestr("stockify-data/.DS_Store", b"Finder metadata")
    archive.writestr("stockify-data/._catalog.csv", b"AppleDouble sidecar")
assert upload(finder_zip.getvalue())["instruments"]["existing"] == 1
assert "Unbekannte Datei im Stockify-ZIP" in upload(pack({"stockify-data/unknown.csv": [["unknown"]]}), 400)["detail"]
tables = export_zip([local])
catalog = tables["stockify-data/catalog.csv"]
assert len(catalog) == 2 and catalog[1][catalog[0].index("name")] == "Welt; ETF"
catalog[1][catalog[0].index("id")] = remote
catalog[1][catalog[0].index("name")] = "Foreign display name"


def add(part, **data):
    rows = tables["stockify-data/" + part + ".csv"]
    assert set(data) <= set(rows[0])
    rows.append([data.get(key, "") for key in rows[0]])


add("catalog", id=stock, name="Test Stock", kind="STOCK", symbol="ST", currency="EUR", issuer=issuer, country="Deutschland", sector="TECHNOLOGY", industry="Halbleiter")
add("prices", instrument_id=remote, isin=isin, venue="XETRA", symbol="WET", currency="EUR", source="EODHD.WET.XETRA",
    quote_date="2024-12-30", open_price="18", high_price="21", low_price="17", close_price="20", volume="1234", adjusted_close="19.75")
add("reports", issuer=issuer, fiscal_year="2024", fiscal_period="FY", period_start="2024-01-01", period_end="2024-12-31", source="MANUAL", currency="EUR", revenue="1500")
add("valuations", instrument_id=stock, source="MANUAL", as_of_date="2024-12-30", pe_ttm="11.25")
add("splits", instrument_id=stock, ex_date="2025-01-03", new_units=2, old_units=1, source="MANUAL")
add("fx_rates", currency="USD", rate_date="2024-12-30", eur_per_unit="0.97", source="BATCH." + tag.upper())
preview = json.loads(post("/catalog/exchange/import/zip?preview=true", pack(tables), "application/octet-stream"))
post("/catalog/exchange/export/zip", {"ids": [stock]}, expected=400)
result = upload(pack(tables))
assert preview == result
assert result["instruments"] == {"added": 1, "existing": 1}
assert all(result[k]["added"] == 1 for k in ("prices", "reports", "valuations", "splits", "fxRates"))
assert all(v["added"] == 0 for v in upload(pack(tables)).values())
result_tables = export_zip([local, stock])
catalog_rows = result_tables["stockify-data/catalog.csv"]
stock_row = next(dict(zip(catalog_rows[0], row)) for row in catalog_rows[1:] if row[catalog_rows[0].index("id")] == stock)
assert (stock_row["country"], stock_row["sector"], stock_row["industry"]) == ("DE", "TECHNOLOGY", "SEMICONDUCTORS")
assert not any(stock_row[key] for key in ("country_name", "sector_name", "industry_name"))
# Exchange known classifications as codes and preserve uncoded labels separately.
consumer, custom = "consumer-" + tag, "custom-" + tag
samples = [
    ["id", "name", "kind", "symbol", "currency", "sector", "issuer", "industry"],
    [consumer, "Example", "STOCK", "CC", "EUR", "Zyklischer Konsum", "", ""],
    [custom, "Custom", "STOCK", "CS", "EUR", "Eigener Sektor", "Custom " + tag, "Eigene Branche"],
]
assert upload(pack({"catalog.csv": samples}))["instruments"]["added"] == 2
classifications = export_zip([consumer, custom])["stockify-data/catalog.csv"]
by_id = {row[0]: dict(zip(classifications[0], row)) for row in classifications[1:]}
assert by_id[consumer]["sector"] == "CONSUMER_DISCRETIONARY" and not by_id[consumer]["sector_name"]
assert not by_id[custom]["sector"] and by_id[custom]["sector_name"] == "Eigener Sektor"
assert not by_id[custom]["industry"] and by_id[custom]["industry_name"] == "Eigene Branche"
assert upload(pack({"catalog.csv": classifications}))["instruments"]["existing"] == 2
conflicting = [classifications[0], [by_id[custom][key] for key in classifications[0]]]
conflicting[1][conflicting[0].index("sector")] = "TECHNOLOGY"
upload(pack({"catalog.csv": conflicting}), 409)
quotes = result_tables["stockify-data/prices.csv"]
quote = dict(zip(quotes[0], quotes[1]))
assert quote["isin"] == isin
assert quote["instrument_id"] == local and quote["venue"] == "XETRA" and float(quote["adjusted_close"]) == 19.75
assert stock_row["issuer_uid"] == catalog[1][catalog[0].index("issuer_uid")]
assert "Welt; ETF" in str(result_tables["stockify-data/catalog.csv"])
assert issuer in str(result_tables["stockify-data/reports.csv"])
assert "2024-01-01" in str(result_tables["stockify-data/reports.csv"])
assert stock in str(result_tables["stockify-data/splits.csv"])
assert "BATCH." + tag.upper() in str(result_tables["stockify-data/fx_rates.csv"])
for table in result_tables.values():
    assert not set(table[0]).intersection({"recorded_by", "password_hash", "portfolio_id", "original_csv", "email"})
csv_export = post("/catalog/exchange/export/csv", {"ids": [local], "parts": ["PRICES"]})
standalone = list(csv.reader(io.StringIO(csv_export.decode())))
assert standalone == quotes
price_zip = post("/catalog/exchange/export/zip", {"ids": [local], "parts": ["PRICES"]})
with zipfile.ZipFile(io.BytesIO(price_zip)) as archive:
    assert archive.namelist() == ["stockify-data/prices.csv"]
    assert archive.read("stockify-data/prices.csv") == csv_export
standalone[1][standalone[0].index("instrument_id")] = remote
assert upload(pack({"prices.csv": standalone}))["prices"] == {"added": 0, "existing": 1}
standalone[1][standalone[0].index("instrument_id")] = stock
upload(pack({"prices.csv": standalone}), 409)
post("/catalog/exchange/export/csv", {"ids": [stock], "parts": ["PRICES", "REPORTS"]}, expected=400)
partial = post("/catalog/exchange/export/zip", {"ids": [stock], "parts": ["REPORTS"]})
with zipfile.ZipFile(io.BytesIO(partial)) as archive:
    assert archive.namelist() == ["stockify-data/reports.csv"]
assert upload(partial)["reports"]["existing"] == 1
# A V14 archive has no issuer_uid. The name fallback still resolves the same reports.
legacy_reports = [row[:-1] for row in result_tables["stockify-data/reports.csv"]]
assert upload(pack({"reports.csv": legacy_reports}))["reports"]["existing"] == 1
# The stable issuer UUID also wins when the incoming display label is stale.
renamed_reports = [row[:] for row in result_tables["stockify-data/reports.csv"]]
renamed_reports[1][renamed_reports[0].index("issuer")] = "Previous label " + tag
assert upload(pack({"reports.csv": renamed_reports}))["reports"]["existing"] == 1
# A new UUID alone must never merge two companies on the basis of their labels.
other_uid = str(uuid.uuid4())
foreign_reports = [row[:] for row in result_tables["stockify-data/reports.csv"]]
foreign_reports[1][-1] = other_uid
upload(pack({"reports.csv": foreign_reports}), 400)
# Once an independent registry key confirms the link, the foreign ID survives renames.
catalog_only = [row[:] for row in catalog_rows]
for row in catalog_only[1:]:
    row[catalog_only[0].index("sec_cik")] = "0000754321"
assert upload(pack({"catalog.csv": catalog_only}))["instruments"]["added"] == 0
for row in catalog_only[1:]:
    row[catalog_only[0].index("issuer_uid")] = other_uid
assert upload(pack({"catalog.csv": catalog_only}))["instruments"]["added"] == 0
foreign_reports[1][foreign_reports[0].index("issuer")] = "Renamed abroad " + tag
assert upload(pack({"reports.csv": foreign_reports}))["reports"]["existing"] == 1
second = list(quotes[1])
second[quotes[0].index("quote_date")] = "2024-12-31"
assert upload(pack({"prices.csv": quotes, "prices-0002.csv": [quotes[0], second]}))["prices"] == {"added": 1, "existing": 1}
# An invalid reference rolls back the preceding insertion of a new instrument.
extra = "rollback-" + tag
add("catalog", id=extra, name="Rollback", kind="STOCK", symbol="R", currency="EUR")
add("prices", instrument_id="unlisted-" + tag, currency="EUR", source="TEST", quote_date="2024-01-01", close_price=10)
upload(pack(tables), 409)
post("/catalog/exchange/export/zip", {"ids": [extra]}, expected=400)
# A standalone service batch can use just ISIN without a local ID. Recheck on final import.
batch = f'\ufeff"isin";"source";"currency";"quote_date";"close_price"\r\n{isin};BATCH;EUR;2024-12-25;10.123456789012345678\r\n'.encode()
for suffix, added in [("?preview=true", 1), ("", 1), ("", 0)]:
    result = json.loads(post("/catalog/exchange/import/csv" + suffix, batch, "text/csv"))
    assert result["prices"] == {"added": added, "existing": 1 - added}
for invalid in [b"invalid", b"NaN", b"Infinity", b"10.1234567890123456789"]:
    post("/catalog/exchange/import/csv", batch.replace(b"10.123456789012345678", invalid), "text/csv", 400)
post("/catalog/exchange/import/csv", b"email,password_hash\na@b.c,x", "text/csv", 400)
conflict = list(second)
conflict[quotes[0].index("close_price")] = "20.5"
upload(pack({"prices.csv": [quotes[0], second], "prices-0002.csv": [quotes[0], conflict]}), 409)
split = result_tables["stockify-data/splits.csv"]
split[1][split[0].index("new_units")] = "3"
upload(pack({"splits.csv": split}), 409)
# A bulk COPY export under 256 MiB stays in a single price file and replays unchanged.
many = "instrument_id,currency,source,quote_date,close_price\n" + "".join(
    f"{stock},USD,BULK,{date(1950, 1, 1) + timedelta(days=n)},21.34\n" for n in range(16000)
)
assert json.loads(post("/catalog/exchange/import/csv", many.encode(), "application/octet-stream"))["prices"]["added"] == 16000
raw = post("/catalog/exchange/export/zip", {"ids": [stock], "parts": ["PRICES"]})
with zipfile.ZipFile(io.BytesIO(raw)) as archive:
    assert archive.namelist() == ["stockify-data/prices.csv"]
    rows = csv.DictReader(io.StringIO(archive.read("stockify-data/prices.csv").decode()))
    assert rows.fieldnames == quotes[0]
    assert all(row["instrument_id"] == stock and row["isin"] == "" for row in rows)
assert upload(raw)["prices"] == {"added": 0, "existing": 16000}
print("Market ZIP and CSV, preview, bulk prices, identifier remapping, local precedence, replay and rollback passed.")
