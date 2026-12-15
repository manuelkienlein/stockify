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
from urllib.parse import urlencode, urlsplit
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


prefix = "stockify-data/"
types = {"countries", "currencies", "sectors", "industries", "organizations", "instruments", "providers",
         "exchanges", "prices", "valuations", "reports", "splits", "fx_rates"}


def upload(data, expected=200, fmt="zip", **params):
    path = "/catalog/exchange/import/" + fmt + "?" + urlencode(params)
    return json.loads(post(path, data, "application/octet-stream", expected))


def counts(response, dataset):
    return next(row for row in response if row["dataset"] == dataset.upper())


def export(ids, parts=None, dependencies=True):
    selection = {"ids": ids, "includeDependencies": dependencies}
    if parts:
        selection["parts"] = [part.upper() for part in parts]
    raw = post("/catalog/exchange/export/zip", selection)
    with zipfile.ZipFile(io.BytesIO(raw)) as archive:
        assert all(name.startswith(prefix) for name in archive.namelist())
        return {name[len(prefix):-4]: archive.read(name) for name in archive.namelist()}


def rows(files, part):
    return list(csv.DictReader(io.StringIO(files[part].decode("utf-8-sig"))))


def csv_bytes(*records):
    body = io.StringIO(newline="")
    writer = csv.DictWriter(body, fieldnames=list(dict.fromkeys(k for row in records for k in row)))
    writer.writeheader()
    writer.writerows(records)
    return body.getvalue().encode()


def pack(files, finder=False):
    out = io.BytesIO()
    with zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED) as archive:
        if finder:
            archive.writestr(prefix, b"")
            archive.writestr("__MACOSX/._stockify-data", b"metadata")
            archive.writestr(prefix + ".DS_Store", b"metadata")
            archive.writestr(prefix + "._instruments.csv", b"metadata")
        for key, body in files.items():
            archive.writestr(prefix + key + ".csv", body)
    return out.getvalue()


post("/sessions", {"email": os.environ["STOCKIFY_SMOKE_EMAIL"], "password": os.environ["STOCKIFY_SMOKE_PASSWORD"]}, expected=201)
tag = uuid.uuid4().hex[:12]
local = "local-" + tag
isin = "DE" + str(uuid.uuid4().int % 10**10).zfill(10)
issuer = "Example " + tag
ticker = "ST" + tag.upper()
sector, industry, provider, venue = [p + tag.upper() for p in ("SECTOR_", "BRANCH_", "BATCH_", "EX_")]


def lookup(symbol):
    with client.open(base + "/instruments?" + urlencode({"q": symbol})) as response:
        return [r for r in json.load(response)["items"] if r["symbol"] == symbol]


# This local primary key must never be needed by a sender, or returned in a file.
post("/catalog/instruments", {"instrument": dict(id=local, symbol="WET", name="Welt; ETF", kind="ETF", currency="EUR", isin=isin)}, expected=201)
assert "Unbekannte Datei" in upload(pack({"unknown": b"test"}), 400)["detail"]
upload(b"instrument_id,quote_date,currency,close_price\nprivate,2024-12-30,EUR,10\n", 400, fmt="csv")
upload(b"email,password_hash\na@b.c,x", 400, fmt="csv")

# Reverse dependency order. A company with per-share data must export as one useful report row.
quote = dict(isin=isin, venue=venue, listing_symbol="WET.DE", currency="EUR", source=provider + ".WET",
             quote_date="2024-12-30", open_price="18", high_price="21", low_price="17", close_price="20",
             volume="1234", adjusted_close="19.75")
asset = dict(name="Test Stock", kind="STOCK", symbol=ticker, currency="EUR", organization_name=issuer,
             sector_code="CONSUMER_DISCRETIONARY", country_code="DE", sec_cik="754321")
company = dict(organization_name=issuer, country_code="ZZ", industry_code=industry, sec_cik="754321")
report = dict(symbol=ticker, fiscal_year="2024", fiscal_period="FY", period_start="2024-01-01",
              period_end="2024-12-31", source="MANUAL", currency="EUR", revenue="1500", eps="3.75")
files = {
    "prices": csv_bytes(quote),
    "reports": csv_bytes(report),
    "valuations": csv_bytes(dict(symbol=ticker, as_of_date="2024-12-30", source="MANUAL", pe_ttm="11.25")),
    "splits": csv_bytes(dict(symbol=ticker, ex_date="2025-01-03", new_units=2, old_units=1, source="MANUAL")),
    "fx_rates": csv_bytes(dict(base_currency="ZZZ", quote_currency="EUR", rate_date="2024-12-30", rate="0.97", source=provider)),
    "instruments": csv_bytes(dict(name="Welt; ETF", kind="ETF", symbol="WET", currency="EUR", isin=isin,
                                  benchmark="Testindex"), asset),
    "organizations": csv_bytes(company),
    "industries": csv_bytes(dict(industry_code=industry, industry_name="Branch " + tag, sector_code=sector)),
    "sectors": csv_bytes(dict(sector_code=sector, sector_name="Sector " + tag)),
    "exchanges": csv_bytes(dict(venue=venue, venue_name="Venue " + tag, mic="")),
    "providers": csv_bytes(dict(provider_code=provider, provider_name="Provider " + tag)),
    "countries": csv_bytes(dict(country_code="ZZ", country_name="Test country")),
    "currencies": csv_bytes(dict(currency_code="ZZZ", currency_name="Test currency", symbol="Z")),
}
assert set(files) == types
# A pair must be explicit, with both currencies registered.
upload(csv_bytes(dict(currency="USD", rate_date="2024-12-30", eur_per_unit="0.97")), 400, fmt="csv")
pair = dict(base_currency="ZZZ", quote_currency="EUR", rate_date="2024-12-30", rate="0.97", source=provider)
for data in (files["fx_rates"], csv_bytes(dict(pair, base_currency="EUR", quote_currency="ZZZ"))):
    detail = upload(data, 400, fmt="csv")["detail"]
    assert "ZZZ" in detail and "currencies.csv" in detail, detail
for field in ("base_currency", "quote_currency"):
    missing = dict(pair, base_currency="USD")
    missing[field] = ""
    assert "currencies.csv" in upload(csv_bytes(missing), 400, fmt="csv")["detail"]
upload(files["organizations"], 400, fmt="csv")
body = pack(files, finder=True)
preview = upload(body, preview="true")
assert counts(preview, "instruments")["updated"] == 1 and counts(preview, "instruments")["added"] == 1, preview
assert not lookup(ticker)
assert upload(body) == preview
reverse = dict(pair, base_currency="EUR", quote_currency="ZZZ", rate="1.05")
upload(csv_bytes(reverse), 409, fmt="csv")
upload(csv_bytes(dict(pair, rate_date="2024-12-31"), dict(reverse, rate_date="2024-12-31")), 409, fmt="csv")
assert all(not r["added"] and not r["updated"] for r in upload(body))
assert counts(upload(csv_bytes(pair), fmt="csv"), "fx_rates")["skipped"] == 1
upload(csv_bytes(pair, dict(pair, rate="0.98")), 409, fmt="csv")
stock = lookup(ticker)[0]["id"]
result = export([local, stock])
assert set(result) == types
assert all(not r["added"] and not r["updated"] for r in upload(pack(result)))
by_symbol = {r["symbol"]: r for r in rows(result, "instruments")}
assert by_symbol["WET"]["name"] == "Welt; ETF" and by_symbol["WET"]["benchmark"] == "Testindex"
assert by_symbol[ticker]["sector_code"] == "CONSUMER_DISCRETIONARY"
assert rows(result, "industries") == [dict(industry_code=industry, industry_name="Branch " + tag,
                                           sector_code=sector, sector_name="Sector " + tag)]
assert {r["country_code"] for r in rows(result, "countries")} == {"ZZ", "DE"}
assert {r["sector_code"] for r in rows(result, "sectors")} == {sector, "CONSUMER_DISCRETIONARY"}
merged, = rows(result, "reports")
assert merged["period_start"] == "2024-01-01" and merged["symbol"] == ticker
assert float(merged["eps"]) == 3.75 and float(merged["revenue"]) == 1500
for r in (merged, by_symbol[ticker], rows(result, "organizations")[0]):
    assert r["organization_name"] == issuer and r["sec_cik"] == "0000754321"
exported_quote, = rows(result, "prices")
assert exported_quote["symbol"] == "WET" and exported_quote["isin"] == isin
assert exported_quote["listing_symbol"] == "WET.DE" and float(exported_quote["adjusted_close"]) == 19.75
for part in types:
    standalone = post("/catalog/exchange/export/csv", {"ids": [local, stock], "parts": [part.upper()]})
    assert standalone.splitlines()[0] == result[part].splitlines()[0]
    assert local.encode() not in standalone and stock.encode() not in standalone
    assert not any(c.split("_")[-1] in {"id", "uid", "uuid"} for c in standalone.decode().splitlines()[0].split(","))
    assert not set(standalone.decode().splitlines()[0].split(",")).intersection(
        {"recorded_by", "password_hash", "original_csv", "email"})
    assert all(not r["added"] and not r["updated"] for r in upload(standalone, fmt="csv", preview="true"))

post("/catalog/exchange/export/csv", {"ids": [], "parts": ["PRICES", "REPORTS"]}, expected=400)
assert set(export([local], ["prices"])) == types - {"reports", "valuations", "splits", "fx_rates"}
assert set(export([stock], ["industries"])) == {"industries", "sectors"}
assert export([local], ["prices"], False) == {"prices": result["prices"]}

# Manual EODHD connections can be added without prices or a schedule. Keep local mappings.
mapping = dict(asset, eodhd_symbol=ticker + ".US", eodhd_currency="USD")
package = pack({"instruments": csv_bytes(mapping)})
assert counts(upload(package, preview="true"), "instruments")["updated"] == 1
assert counts(upload(package), "instruments")["updated"] == 1
assert counts(upload(package), "instruments")["skipped"] == 1
assert counts(upload(csv_bytes(dict(mapping, eodhd_symbol="OTHER.US")), fmt="csv"), "instruments")["skipped"] == 1
mapped = export([stock], ["instruments"])
mapped_stock, = rows(mapped, "instruments")
assert mapped_stock["eodhd_symbol"] == ticker + ".US" and mapped_stock["eodhd_currency"] == "USD"
assert {"EUR", "USD"} <= {r["currency_code"] for r in rows(mapped, "currencies")}
upload(csv_bytes(dict(mapping, eodhd_symbol="")), 400, fmt="csv")
upload(csv_bytes(dict(mapping, eodhd_symbol="INVALID")), 400, fmt="csv")

# A single industries.csv is readable and sufficient even without a separate sector file.
custom = dict(industry_name="New industry " + tag, sector_name="New sector " + tag)
named = dict(industry_name="Named " + tag, sector_name="Named sector " + tag,
             industry_code="IND_" + tag.upper(), sector_code="SEC_" + tag.upper())
for entry in (custom, named):
    data = csv_bytes(entry)
    assert counts(upload(data, fmt="csv"), "industries")["added"] == 1
    assert counts(upload(data, fmt="csv"), "industries")["skipped"] == 1
industry_rows = rows(export([], ["industries"], False), "industries")
assert dict(custom, industry_code="", sector_code="") in industry_rows
assert named in industry_rows
assert dict(industry_code="SEMICONDUCTORS", industry_name="Halbleiter",
            sector_code="TECHNOLOGY", sector_name="Technologie") in industry_rows
upload(csv_bytes(dict(custom, sector_name="Technologie")), 409, fmt="csv")
upload(csv_bytes(dict(industry_name="Unknown " + tag, sector_code="UNKNOWN_" + tag.upper())), 400, fmt="csv")

# Existing observations remain intact. Contradictions within a batch and unsafe splits fail atomically.
changed = csv_bytes(dict(quote, close_price="20.5"))
assert counts(upload(changed, fmt="csv"), "prices")["skipped"] == 1
assert export([local], ["prices"], False)["prices"] == result["prices"]
upload(pack({"prices": changed, "prices-0002": files["prices"]}), 409)
assert counts(upload(pack({"prices": changed, "prices-0002": csv_bytes(dict(quote, quote_date="2024-12-31"))})),
              "prices")["added"] == 1
split = dict(rows(result, "splits")[0], new_units="3")
upload(csv_bytes(split), 409, fmt="csv")
upload(csv_bytes(dict(company, sec_cik="111111")), 409, fmt="csv")
upload(csv_bytes(dict(report, organization_name="Other company")), 409, fmt="csv")

# Provider revisions correct only the same series. Test preview, duplicate
# import and reverse order for both daily prices and exchange rates.
first_revision = "2026-01-02T10:00:00.123456Z"
correction = "2026-01-02T10:00:00.123457Z"
versioned = dict(quote, source="EODHD.WET.DE", source_updated_at=first_revision)
rate = dict(base_currency="EUR", quote_currency="ZZZ", rate_date="2024-12-30", rate="1.21", source="ECB", source_updated_at=first_revision)
original = pack({"prices": csv_bytes(versioned), "fx_rates": csv_bytes(rate)})
revised = pack({"prices": csv_bytes(dict(versioned, close_price="20.5", volume="2345", source_updated_at=correction)),
                "fx_rates": csv_bytes(dict(rate, rate="1.22", source_updated_at=correction))})
for data, options, action in [(original, {}, "added"), (revised, {"preview": "true"}, "updated"),
                              (revised, {}, "updated"), (revised, {}, "skipped"), (original, {}, "skipped")]:
    response = upload(data, **options)
    for dataset in ("prices", "fx_rates"):
        assert counts(response, dataset)[action] == 1, response
assert counts(upload(csv_bytes(dict(versioned, source_updated_at="", close_price="18")), fmt="csv"), "prices")["skipped"] == 1
corrected = next(r for r in rows(export([local], ["prices"], False), "prices") if r["source"] == versioned["source"])
assert float(corrected["close_price"]) == 20.5 and float(corrected["volume"]) == 2345
corrected_fx = next(r for r in rows(export([], ["fx_rates"], False), "fx_rates")
                    if r["source"] == "ECB" and r["base_currency"] == "EUR" and r["quote_currency"] == "ZZZ" and r["rate_date"] == rate["rate_date"])
assert float(corrected_fx["rate"]) == 1.22
upload(csv_bytes(dict(versioned, source="MANUAL")), 409, fmt="csv")
upload(csv_bytes(dict(rate, source="MANUAL")), 409, fmt="csv")
legacy = dict(versioned, quote_date="2024-12-20", source_updated_at="")
assert counts(upload(csv_bytes(legacy), fmt="csv"), "prices")["added"] == 1
assert counts(upload(csv_bytes(dict(legacy, source_updated_at=correction, close_price="19")), fmt="csv"), "prices")["skipped"] == 1

# Roll back a new instrument on a later error. Do not silently fall back to a symbol when a supplied ISIN is unknown.
extra = "ROLLBACK" + tag
bad = {"instruments": csv_bytes(dict(asset, symbol=extra)),
       "prices": csv_bytes(dict(quote, symbol=ticker, isin="DE0000000000"))}
upload(pack(bad), 409)
assert not lookup(extra)

# A four-column third-party file, including exact precision, UTF-8 BOM and semicolons.
batch = f'\ufeff"isin";"currency";"quote_date";"close_price"\r\n{isin};EUR;2024-12-25;10.123456789012345678\r\n'.encode()
for preview, added in [("true", 1), ("false", 1), ("false", 0)]:
    assert counts(upload(batch, fmt="csv", preview=preview), "prices")["added"] == added
default_quote = next(r for r in rows(export([local], ["prices"], False), "prices") if r["source"] == "CSV")
assert not default_quote["venue"] and not default_quote["listing_symbol"]
assert default_quote["close_price"] == "10.123456789012345678"
assert counts(upload(csv_bytes(default_quote), fmt="csv"), "prices")["skipped"] == 1
for invalid in [b"invalid", b"NaN", b"Infinity", b"10.1234567890123456789"]:
    upload(batch.replace(b"10.123456789012345678", invalid), 400, fmt="csv")
many = "symbol,currency,source,quote_date,close_price\n" + "".join(
    f"{ticker},USD,BULK,{date(1950, 1, 1) + timedelta(days=n)},21.34\n" for n in range(16000)
)
assert counts(upload(many.encode(), fmt="csv"), "prices")["added"] == 16000
bulk = export([stock], ["prices"], False)
assert all(r["symbol"] == ticker and not r["isin"] for r in rows(bulk, "prices"))
assert counts(upload(pack(bulk)), "prices")["skipped"] == 16000

# Multiple share classes share company metrics but retain their own EPS. This also covers
# independent reports for an organization that has no active share class in the catalog.
other = ticker + "B"
orphan = "Independent " + tag
standalone_report = dict(organization_name=orphan, fiscal_year="2024", fiscal_period="FY",
                         period_end="2024-12-31", currency="EUR", revenue="2500")
second_class = dict(asset, symbol=other, name="Test Stock B")
new_report = dict(report, symbol=other, eps="0.75")
extra_files = {"instruments": csv_bytes(second_class),
               "organizations": csv_bytes(dict(organization_name=orphan)),
               "reports": csv_bytes(new_report, standalone_report)}
assert counts(upload(pack(extra_files)), "reports")["added"] == 2
shares = rows(export([stock, lookup(other)[0]["id"]], ["reports"]), "reports")
assert {r["symbol"]: float(r["eps"]) for r in shares} == {ticker: 3.75, other: 0.75}
assert all(float(r["revenue"]) == 1500 and r["organization_name"] == issuer for r in shares)
reports = rows(export([], ["reports"]), "reports")
assert any(r["organization_name"] == orphan and not r["symbol"] and float(r["revenue"]) == 2500 for r in reports)
upload(csv_bytes(report, dict(new_report, revenue="9999")), 409, fmt="csv")
upload(csv_bytes(asset, asset), 409, fmt="csv")
post("/catalog/instruments", {"instrument": dict(id="other-" + tag, symbol=ticker, name="Other stock", kind="STOCK", currency="EUR")}, expected=201)
upload(many.encode(), 409, fmt="csv")
print("Standalone CSVs, public keys, reports, references, replay, rollback, ambiguous symbols and bulk COPY passed.")
