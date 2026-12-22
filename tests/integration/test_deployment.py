"""Black-box checks for the standalone service, development stack and release images."""
import csv
import io
import json
import os
import secrets
import shutil
import subprocess
import tempfile
import time
import unittest
import zipfile
from http.cookiejar import CookieJar
from pathlib import Path
from urllib.error import HTTPError
from urllib.request import HTTPCookieProcessor, Request, build_opener

ROOT = Path(__file__).resolve().parents[2]
MARKET = ROOT / "market-data"
MARKET_API = "/api"
CORE_API = "/api/v1"


class Compose:
    """Only stacks created by a test own their volumes and may remove them."""

    def __init__(self, directory, env, *options):
        self.directory = directory
        self.env = env
        self.options = options

    def run(self, *args, data=None, **env):
        return subprocess.run(
            ["docker", "compose", *self.options, *args], cwd=self.directory, env={**self.env, **env},
            input=data, stdout=subprocess.PIPE, check=True, timeout=300,
        ).stdout

    def url(self, service, port):
        address = self.run("port", service, str(port)).decode().strip()
        if not address.startswith("127.0.0.1:"):
            raise ValueError(f"{service} must be bound to loopback")
        return "http://" + address


def isolated_stack(case, directory, **settings):
    env = {k: v for k, v in os.environ.items()
           if not k.startswith(("COMPOSE_", "STOCKIFY_", "MARKET_DATA_", "AWS_", "EODHD_", "SEC_", "POSTGRES_"))}
    env.update(MARKET_DATA_API_KEY=secrets.token_hex(32), MARKET_DATA_ADMIN_KEY=secrets.token_hex(32),
               MARKET_DATA_PORT="0", MARKET_DATA_PROVIDERS_EODHD_ENABLED="false",
               MARKET_DATA_SYNC_PRICES_ENABLED="false", MARKET_DATA_SYNC_FUNDAMENTALS_ENABLED="false",
               MARKET_DATA_SYNC_METADATA_ENABLED="false", MARKET_DATA_SYNC_FX_ENABLED="false", **settings)
    stack = Compose(directory, env, "--env-file", os.devnull, "-p", "stockify-test-" + secrets.token_hex(8))
    case.addClassCleanup(stack.run, "down", "-v", "--rmi", "local", "--remove-orphans")
    return stack


class Client:
    def __init__(self, base):
        self.base = base
        self.session = build_opener(HTTPCookieProcessor(CookieJar()))

    def request(self, path, *, token=None, method="GET", body=None, status=200, media="application/json"):
        headers = {"Content-Type": media}
        if token:
            headers["Authorization"] = "Bearer " + token
        if method != "GET":
            headers["X-Stockify-Request"] = "1"
        if body is not None and not isinstance(body, bytes):
            body = json.dumps(body).encode()
        req = Request(self.base + path, data=body, headers=headers, method=method)
        try:
            response = self.session.open(req, timeout=30)
        except HTTPError as error:
            response = error
        with response:
            payload = response.read()
            if response.status != status:
                raise AssertionError(f"{method} {path}: expected {status}, got {response.status} {payload[:250]!r}")
            if payload and response.headers.get_content_type() in ("application/json", "application/problem+json"):
                return json.loads(payload)
            return payload


class MarketDataChecks:
    def setUp(self):
        self.market = Client(self.stack.url("market-data", 8080))

    def read(self, path, **kwargs):
        return self.market.request(MARKET_API + path, token=self.stack.env["MARKET_DATA_API_KEY"], **kwargs)

    def admin(self, method, path, body=None, status=204, **kwargs):
        return self.market.request(MARKET_API + path, token=self.stack.env["MARKET_DATA_ADMIN_KEY"],
                                   method=method, body=body, status=status, **kwargs)

    def cli(self, *args, data=None):
        return self.stack.run("exec", "-T", "market-data", "market-data", *args, data=data)

    def build_info(self, metrics):
        # Prometheus labels are unordered. Compare fields independently.
        lines = [line for line in metrics.decode().splitlines() if line.startswith("market_data_build_info{")]
        self.assertEqual(len(lines), 1)
        self.assertTrue(lines[0].endswith("} 1"))
        labels = dict(pair.split("=", 1) for pair in lines[0].split("{", 1)[1][:-3].split(","))
        return {key: json.loads(value) for key, value in labels.items()}

    def test_health_and_access(self):
        self.assertEqual(self.market.request("/health"), {"status": "ready"})
        error = self.market.request(MARKET_API + "/prices", status=401)
        self.assertEqual((error["status"], error["code"]), (401, "unauthorized"))
        self.read("/currencies/CHF", method="DELETE", status=403)
        self.assertEqual(self.read("/reports"), [])
        self.assertEqual(self.read("/prices"), [])
        self.assertEqual(self.read("/sync-jobs"), [])
        self.assertIn("asOf", self.read("/status"))
        metrics = self.read("/metrics")
        self.assertIn(b'market_data_sync_jobs{scope="prices",status="queued"} 0', metrics)
        build = self.build_info(metrics)
        for key in ("version", "revision", "go_version"):
            self.assertTrue(build[key])
        self.assertIn(b"market_data_http_requests_in_flight ", metrics)
        self.assertIn(b"go_goroutines ", metrics)
        admin = self.stack.env.get("MARKET_DATA_ADMIN_KEY")
        if admin:
            self.assertIn("asOf", self.market.request(MARKET_API + "/status", token=admin))
            self.assertIn(b"market_data_sync_jobs", self.market.request(MARKET_API + "/metrics", token=admin))

    def test_catalog_filters(self):
        coins = self.read("/instruments?kind=CRYPTO&enabled=true")
        self.assertEqual({coin["assetCode"] for coin in coins}, {"BTC", "ETH"})
        self.assertEqual(self.read("/instruments?kind=CRYPTO&limit=1&offset=1"), coins[1:])
        btc, = self.read("/listings?q=btc-usd.cc")
        self.assertEqual(btc["feeds"][0]["interval"], "DAILY")
        self.assertEqual(self.read("/listings?limit=0", status=400)["code"], "bad_request")

    def test_instrument_ids_and_split_providers(self):
        apple, = self.read("/instruments?wkn=865985")
        self.assertEqual(self.read("/instruments?ticker=AAPL"), [apple])
        self.assertEqual(apple["isin"], "US0378331005")
        path = f"/instruments/{apple['id']}"
        self.assertEqual(self.read(path), apple)
        self.read("/instruments/0", status=400)
        self.read("/instruments/9223372036854775807", status=404)
        for provider in ("EODHD", "MANUAL"):
            query = f"provider={provider}&limit=1"
            self.assertEqual(self.read("/splits?isin=US0378331005&" + query),
                             self.read(path + "/splits?" + query))
        self.read("/splits?provider=SEC", status=400)

    def test_seed_and_export(self):
        self.assertEqual(self.read("/listings?isin=US0231351067")[0]["feeds"][0]["providerSymbol"], "AMZN.US")
        for code in ("BTC", "ETH"):
            coin, = self.read("/instruments?assetCode=" + code)
            self.assertEqual((coin["kind"], coin["assetCode"]), ("CRYPTO", code))
            self.assertNotIn("isin", coin)
            listing, = self.read("/listings?assetCode=" + code)
            self.assertNotIn("isin", listing)
            self.assertEqual(self.read(f"/instruments/{coin['id']}/listings"), [listing])
            self.assertEqual(self.read(f"/listings/{listing['id']}/feeds"), listing["feeds"])
            self.assertEqual(listing["currency"], "USD")
            self.assertEqual(listing["feeds"][0]["providerSymbol"], code + "-USD.CC")
            self.assertTrue(listing["feeds"][0]["enabled"])
        organizations = self.read("/organizations?isin=US0231351067")
        self.assertEqual([o["secCik"] for o in organizations], ["0001018724"])
        self.assertEqual([c["code"] for c in self.read("/currencies") if c["fxEnabled"]], ["CHF", "GBP", "USD"])
        data = self.read("/exports/market-data.zip")
        self.cli("export", "--output", "/tmp/cli.zip")
        cli_zip = self.stack.run("exec", "-T", "market-data", "cat", "/tmp/cli.zip")
        self.assertTrue(data == cli_zip, "CLI and HTTP ZIP archives differ")
        with zipfile.ZipFile(io.BytesIO(data)) as archive:
            self.assertIsNone(archive.testzip())
            for name in ("currencies", "instruments", "organizations", "prices", "splits", "reports", "fx_rates"):
                self.assertIn(f"stockify-data/{name}.csv", archive.namelist())
            instruments = csv.DictReader(io.StringIO(archive.read("stockify-data/instruments.csv").decode()))
            self.assertEqual(instruments.fieldnames, [
                "isin", "symbol", "name", "kind", "currency", "organization_name", "sec_cik", "country_code",
                "sector_code", "description", "benchmark", "expense_ratio_pct", "distribution", "replication",
                "eodhd_symbol", "eodhd_currency",
            ])
            rows = list(instruments)
            amazon = next(row for row in rows if row["isin"] == "US0231351067")
            self.assertEqual((amazon["eodhd_symbol"], amazon["eodhd_currency"]), ("AMZN.US", "USD"))
            for code in ("BTC", "ETH"):
                coin, = (r for r in rows if r["kind"] == "CRYPTO" and r["symbol"] == code)
                self.assertEqual((coin["isin"], coin["eodhd_symbol"], coin["eodhd_currency"]),
                                 ("", code + "-USD.CC", "USD"))
            self.assertIn(b'"Amazon.com, Inc.",0001018724,US,', archive.read("stockify-data/organizations.csv"))


class Standalone(MarketDataChecks, unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.stack = isolated_stack(cls, MARKET, POSTGRES_PASSWORD=secrets.token_hex(24))
        cls.stack.run("up", "--build", "--wait", "--wait-timeout", "180")

    def test_cli_preview_http_import_and_replay(self):
        self.cli("sync", "--only", "catalog")
        amount = "0.812345678901234567"
        data = f"base_currency,quote_currency,rate_date,rate\nUSD,EUR,2025-01-03,{amount}\n".encode()
        command = ("import", "--dataset", "fx_rates", "--input", "-")
        preview = json.loads(self.cli(*command, "--preview", data=data))
        self.assertEqual(preview, {"dataset": "fx_rates", "preview": True, "changes": 1, "rows": 1})
        self.assertEqual(self.read("/fx-rates"), [])
        result = self.admin("POST", "/imports/fx_rates", data, 200, media="text/csv")
        self.assertEqual(result, {**preview, "preview": False})
        # Exercise the image's SIGTERM path and reopen the same database.
        self.stack.run("stop", "market-data")
        stopped = json.loads(self.stack.run("ps", "--all", "--format", "json", "market-data"))
        if isinstance(stopped, list):
            stopped, = stopped
        self.assertEqual((stopped["State"], stopped["ExitCode"]), ("exited", 0))
        self.stack.run("up", "--no-build", "--wait", "--wait-timeout", "90", "market-data")
        self.market = Client(self.stack.url("market-data", 8080))
        self.assertEqual(self.market.request("/health"), {"status": "ready"})
        self.assertEqual(self.read("/status")["latestRateDate"], "2025-01-03")
        rate, = self.read("/fx-rates?baseCurrency=USD&quoteCurrency=EUR")
        self.assertEqual((rate["baseCurrency"], rate["quoteCurrency"], rate["rate"]), ("USD", "EUR", amount))
        self.assertEqual(rate["provider"], "MANUAL")
        self.assertNotIn("source", rate)
        self.assertEqual(self.read("/fx-rates?baseCurrency=EUR&quoteCurrency=USD"), [])
        self.assertEqual(json.loads(self.cli(*command, data=data))["changes"], 0)
        with zipfile.ZipFile(io.BytesIO(self.read("/exports/market-data.zip"))) as archive:
            rows = list(csv.DictReader(io.StringIO(archive.read("stockify-data/fx_rates.csv").decode())))
            self.assertEqual(rows, [{"base_currency": "USD", "quote_currency": "EUR", "rate_date": "2025-01-03", "rate": amount,
                                     "source": "MANUAL", "source_updated_at": ""}])


class StockifyChecks(MarketDataChecks):
    def test_database_isolation_and_repeatable_setup(self):
        self.stack.run("run", "--rm", "--no-deps", "-T", "market-data-init")

        def verify(database, user, password, query):
            result = self.stack.run("exec", "-T", "-e", "PGPASSWORD", "db", "psql", "-XAt",
                                    "-v", "ON_ERROR_STOP=1", "-h", "127.0.0.1", "-U", user, "-d", database,
                                    "-c", query, PGPASSWORD=self.stack.env[password])
            self.assertEqual(result.strip(), b"t", query)

        core = ("stockify", "stockify", "STOCKIFY_DB_PASSWORD")
        verify(*core, """SELECT to_regclass('public.portfolio') IS NOT NULL
                         AND to_regclass('public.daily_price') IS NULL""")
        if self.db_user == "stockify":
            verify(*core, "SELECT NOT EXISTS (SELECT FROM pg_roles WHERE rolname='marketdata')")
        else:
            verify(*core, """SELECT NOT (rolsuper OR rolcreatedb OR rolcreaterole OR rolreplication OR rolbypassrls)
                             AND NOT has_table_privilege('marketdata','public.portfolio','SELECT')
                             FROM pg_roles WHERE rolname='marketdata'""")
        verify("marketdata", self.db_user, self.db_password, """
            SELECT current_user = pg_get_userbyid(datdba)
               AND (SELECT tableowner = current_user FROM pg_tables
                    WHERE schemaname='public' AND tablename='daily_price')
               AND to_regclass('public.exchange_rate') IS NOT NULL
               AND to_regclass('public.portfolio') IS NULL
            FROM pg_database WHERE datname=current_database()""")


class Development(StockifyChecks, unittest.TestCase):
    """Use only the disposable development project provisioned by CI."""
    db_user = "stockify"
    db_password = "STOCKIFY_DB_PASSWORD"

    @classmethod
    def setUpClass(cls):
        required = ("STOCKIFY_SMOKE_EMAIL", "STOCKIFY_SMOKE_PASSWORD", "STOCKIFY_DB_PASSWORD", "MARKET_DATA_API_KEY")
        if not all(os.environ.get(key) for key in required):
            raise RuntimeError("Development requires the disposable Stockify smoke-test stack and credentials")
        cls.stack = Compose(ROOT, os.environ, "--profile", "market-data")

    def test_market_data_build_matches_checkout(self):
        version = self.stack.env.get("STOCKIFY_VERSION") or "dev"
        revision = self.stack.env.get("STOCKIFY_REVISION") or "unknown"
        build = self.build_info(self.read("/metrics"))
        self.assertEqual((build["version"], build["revision"]), (version, revision))

    def test_core_previews_market_data_archive(self):
        api = Client(self.stack.url("core", 8080) + CORE_API)
        api.request("/sessions", method="POST", status=201,
                    body={"email": os.environ["STOCKIFY_SMOKE_EMAIL"], "password": os.environ["STOCKIFY_SMOKE_PASSWORD"]})
        self.assertIsNone(api.request("/admin/market-data")["marketData"])
        api.request("/admin/market-data/status", status=409)
        api.request("/admin/market-data/catalog", status=409)
        api.request("/admin/market-data/management/organizations", status=403)
        api.request("/admin/market-data/pull", status=409)
        api.request("/admin/market-data/pull", method="POST", status=409)
        preview = api.request("/catalog/exchange/import/zip?preview=true", method="POST",
                              body=self.read("/exports/market-data.zip"), media="application/zip")
        self.assertTrue({"CURRENCIES", "ORGANIZATIONS", "INSTRUMENTS"} <= {r["dataset"] for r in preview})


class Installation(StockifyChecks, unittest.TestCase):
    db_user = "marketdata"
    db_password = "MARKET_DATA_DB_PASSWORD"

    @classmethod
    def setUpClass(cls):
        tmp = tempfile.TemporaryDirectory()
        cls.addClassCleanup(tmp.cleanup)
        directory = Path(tmp.name)
        shutil.copy(ROOT / "compose.yaml", directory)
        cls.stack = isolated_stack(cls, directory, STOCKIFY_VERSION="ci", STOCKIFY_REGISTRY="local",
                                   STOCKIFY_WEB_PORT="0", STOCKIFY_MARKET_SYNC_CRON="off",
                                   STOCKIFY_DB_PASSWORD=secrets.token_hex(24), MARKET_DATA_DB_PASSWORD=secrets.token_hex(24))
        up = ("up", "--no-build", "--pull", "never", "--wait", "--wait-timeout", "180")
        cls.services = json.loads(cls.stack.run("config", "--format", "json"))["services"]
        cls.stack.run(*up)
        cls.web = Client(cls.stack.url("web", 3000))
        cls.homepage = cls.web.request("/")
        cls.ready = cls.web.request("/backend/q/health/ready")
        cls.owner = cls.web.request("/backend/api/v1/registrations", method="POST", status=201,
                                    body={"email": "owner@example.test", "password": secrets.token_hex(16)})

        # Enable the optional service on an already initialized installation.
        seed = directory / "market-data/init"
        seed.mkdir(parents=True)
        for name in ("instruments.csv", "currencies.csv"):
            shutil.copy(MARKET / "init" / name, seed)
        shutil.copy(MARKET / "config.yaml", directory / "market-data/config.yaml")
        cls.stack.options += ("--profile", "market-data")
        cls.stack.env["STOCKIFY_MARKET_DATA_URL"] = "http://market-data:8080"
        cls.stack.env["STOCKIFY_MARKET_DATA_API_KEY"] = cls.stack.env["MARKET_DATA_API_KEY"]
        cls.stack.env["STOCKIFY_MARKET_DATA_ADMIN_KEY"] = cls.stack.env["MARKET_DATA_ADMIN_KEY"]
        cls.stack.run(*up, "market-data", "core")

    def test_release_configuration_and_first_account(self):
        self.assertEqual(set(self.services), {"core", "db", "web"})
        self.assertFalse(any("build" in service for service in self.services.values()))
        for name in ("core", "db"):
            self.assertFalse(self.services[name].get("ports"))
        all_services = json.loads(self.stack.run("config", "--format", "json"))["services"]
        self.assertFalse(any("build" in service for service in all_services.values()))
        self.assertEqual(all_services["market-data"]["image"], "local/stockify-market-data:ci")
        self.assertIn(b'id="__nuxt"', self.homepage)
        self.assertEqual(self.ready["status"], "UP")
        self.assertEqual(self.owner["role"], "ADMIN")
        self.assertEqual(self.web.request("/backend/q/health/ready")["status"], "UP")

    def test_incremental_pull_and_local_corrections(self):
        def sql(database, query):
            return self.stack.run("exec", "-T", "db", "psql", "-XAt", "-v", "ON_ERROR_STOP=1",
                                  "-U", "stockify", "-d", database, "-c", query).strip()

        route = "/backend/api/v1/admin/market-data"

        upstream = self.web.request(route + "/status")
        self.assertIn("remaining", upstream["eodhd"])
        self.assertIn("duePriceFeeds", upstream)
        self.assertCountEqual([(entry["dataset"], entry["provider"]) for entry in upstream["sync"]],
                              [("prices", "eodhd"), ("fx", "ecb"), ("fundamentals", "sec"), ("fundamentals", "eodhd"),
                               ("metadata", "sec"), ("metadata", "eodhd")])
        for entry in upstream["sync"]:
            self.assertNotIn("scope", entry)
            self.assertIs(entry["enabled"], False)
            self.assertIsNone(entry["nextScheduledAt"])

        def pull(expected="SUCCEEDED", *, full=False, selection=None, previous=None):
            path = route + "/pull"
            if previous is not None:
                accepted = self.web.request(route + "/catalog/subscription", method="POST",
                                            body={"previous": previous, "selection": selection})
            else:
                target = route + "/catalog/pull" if selection else path + ("?full=true" if full else "")
                accepted = self.web.request(target, method="POST", body=selection, status=202)
            self.assertIsNone(accepted["nextScheduledAt"])
            deadline = time.monotonic() + 45
            while time.monotonic() < deadline:
                status = self.web.request(path)
                if status["state"] not in ("QUEUED", "RUNNING"):
                    self.assertEqual(status["state"], expected, status)
                    self.assertIsNone(status["stage"])
                    self.assertEqual(status["full"], accepted["full"])
                    if selection is None:
                        self.assertIsNotNone(status["watermark"])
                    return status
                if status["state"] == "RUNNING":
                    self.assertIn(status["stage"], ("DOWNLOADING", "IMPORTING"))
                time.sleep(0.5)
            self.fail("Market Data pull did not finish")

        def single(instrument_id, mode, state, saved):
            run = self.web.request(route + "/runs", method="POST", status=202,
                                   body={"mode": mode, "instrumentIds": [instrument_id]})
            deadline = time.monotonic() + 30
            while run["state"] == "RUNNING" and time.monotonic() < deadline:
                time.sleep(0.5)
                run = self.web.request(route + "/runs/" + run["id"])
            self.assertEqual(run["state"], "FINISHED", run)
            self.assertEqual(run["instrumentIds"], [instrument_id])
            self.assertEqual(run["source"], "MARKET_DATA")
            latest = sql("marketdata", "SELECT CURRENT_DATE-1").decode() if mode == "PRICES" else None
            self.assertEqual(run["outcomes"], [{"instrumentId": instrument_id, "state": state,
                                                "latestPriceDate": latest, "saved": saved, "message": None}])

        self.addCleanup(sql, "marketdata", """
            DELETE FROM daily_price WHERE trading_date IN ('2025-01-02','2025-01-03',CURRENT_DATE-1)
                AND feed_id IN (SELECT id FROM price_feed WHERE provider_symbol='AMZN.US');
            DELETE FROM corporate_action WHERE instrument_id IN (SELECT id FROM instrument WHERE isin='US0231351067');
            DELETE FROM exchange_rate WHERE rate_date='2025-01-03';
            DELETE FROM financial_report WHERE source='SEC.0001018724'""")
        sql("marketdata", """
            INSERT INTO daily_price(feed_id,trading_date,close)
                SELECT id,'2025-01-03',150 FROM price_feed WHERE provider_symbol='AMZN.US';
            INSERT INTO corporate_action(instrument_id,ex_date,new_units,old_units,source)
                SELECT id,'2025-01-06',2,1,'EODHD' FROM instrument WHERE isin='US0231351067';
            INSERT INTO exchange_rate(base_currency,quote_currency,rate_date,source,rate)
                VALUES ('EUR','USD','2025-01-03','ECB',1.25);
            INSERT INTO financial_report(instrument_id,source,fiscal_year,fiscal_period,currency,period_end,revenue)
                SELECT id,'SEC.0001018724',2024,'FY','USD','2024-12-31',1000 FROM instrument WHERE isin='US0231351067'""")
        # A broker holding with a preferred EUR series predates the Market Data connection.
        sql("stockify", """
            INSERT INTO instrument(id,name,kind,symbol,currency_id)
                VALUES ('tr-btc','Bitcoin','CRYPTO','BTC',resolve_currency('EUR'));
            INSERT INTO api_eodhd_feed(instrument_id,feed_id,enabled,fundamentals)
                VALUES ('tr-btc',ensure_price_feed('tr-btc','EODHD.BTC-EUR.CC','EUR'),false,false);
            INSERT INTO instrument_price_preference(instrument_id,feed_id)
                SELECT instrument_id,feed_id FROM api_eodhd_feed WHERE instrument_id='tr-btc';
            INSERT INTO market_price(feed_id,quote_date,close_price)
                SELECT feed_id,CURRENT_DATE-2,87000 FROM api_eodhd_feed WHERE instrument_id='tr-btc'""")
        # Import before the remote catalog exists. Matching must not book trades.
        portfolios = "/backend/api/v1/portfolios"
        book = self.web.request(portfolios, method="POST", status=201,
                                body={"id": "test-mapping", "name": "Mapping", "baseCurrency": "EUR"})
        path = portfolios + "/" + book["id"]
        instruments = [
            {"id": "tr-us0231351067", "isin": "US0231351067", "kind": "STOCK", "symbol": "US0231351067",
             "name": "Amazon", "currency": "EUR"},
            {"id": "tr-eth", "kind": "CRYPTO", "symbol": "ETH", "name": "Ether", "currency": "EUR"},
        ]
        trades = [{"instrumentId": i["id"], "type": "BUY", "date": "2024-01-05", "currency": "EUR",
                   "quantity": "1", "unitPrice": "10", "amount": "10", "externalReference": "tr:" + i["id"]}
                  for i in instruments]
        staged = self.web.request(path + "/imports", method="POST", body={"source": "TRADE_REPUBLIC",
                                  "filename": "test.csv", "instruments": instruments, "transactions": trades})
        self.assertEqual(staged["pending"], 2)
        catalog = route + "/catalog"
        management = route + "/management"
        info = self.web.request(catalog)
        self.assertTrue(info["management"])
        self.assertCountEqual(info["pending"], ["US0231351067", "crypto:ETH"])
        self.assertFalse(info["subscription"]["all"])
        self.assertIn("EUR/USD", [item["pair"] for item in info["catalog"]["pairs"]])
        self.assertIn("crypto:BTC", info["local"])
        self.web.request(catalog + "/pull", method="POST", status=400, body=info["subscription"])
        selected = {**info["subscription"], "instruments": ["US0231351067"], "dataset": "SPLITS"}
        self.assertIsNone(pull(selection=selected, previous=info["subscription"])["watermark"])
        self.assertEqual(sql("stockify", "SELECT count(*) FROM corporate_action WHERE ex_date='2025-01-06'"), b"1")
        self.assertEqual(sql("stockify", "SELECT count(*) FROM market_price WHERE quote_date='2025-01-03'"), b"0")
        self.assertEqual(sql("stockify", "SELECT count(*) FROM company_figures WHERE revenue=1000"), b"0")
        self.assertEqual(sql("stockify", "SELECT count(*) FROM fx_rate WHERE rate_date='2025-01-03'"), b"0")
        partial = self.web.request(catalog)
        self.assertNotIn("US0378331005", partial["local"])
        self.assertEqual(partial["pending"], ["crypto:ETH"])
        self.assertEqual(sql("stockify", "SELECT watermark IS NOT NULL FROM market_data_subscription"), b"t")

        self.assertEqual(partial["subscription"], selected)
        # A stale tab must not commit a new pull. Removing a selection keeps the imported instrument.
        self.web.request(catalog + "/subscription", method="POST", status=409,
                         body={"previous": info["subscription"], "selection": {**selected, "dataset": "ALL"}})
        stopped = self.web.request(catalog + "/subscription", method="POST",
                                   body={"previous": selected, "selection": info["subscription"]})
        self.assertEqual(stopped["state"], "SUCCEEDED")
        self.assertIn("US0231351067", self.web.request(catalog)["local"])
        self.web.request(catalog + "/subscription", method="PUT", body=selected, status=204)
        self.web.request(route + "/eodhd-schedule", method="PUT", status=409,
                         body={"instrumentId": "tr-btc", "enabled": True})

        company = self.web.request(management + "/organizations", method="POST", body={"name": "Temporary company"})
        security = self.web.request(management + "/instruments", method="POST",
                                    body={"organizationId": company, "isin": "DE0000000011", "kind": "STOCK", "name": "Test"})
        self.web.request(f"{management}/organizations/{company}", method="PUT", status=204,
                         body={"name": "Renamed company", "countryCode": "DE"})
        details = self.web.request(f"{management}/instruments/{security}")
        self.assertEqual(details["organizationId"], company)
        self.web.request(f"{management}/instruments/{security}", method="PUT", status=204,
                         body={**details, "name": "Renamed stock"})
        updated = self.web.request(f"{management}/instruments/{security}")
        self.assertEqual(updated["name"], "Renamed stock")
        self.assertEqual(updated["organizationId"], company)
        listing = self.web.request(management + "/listings", method="POST",
                                   body={"instrumentId": security, "symbol": "TEST", "exchange": "XNAS", "currency": "USD"})
        self.web.request(f"{management}/listings/{listing}/feeds/TEST.US", method="PUT",
                         body={"interval": "MANUAL"}, status=204)
        self.web.request(f"{management}/instruments/{security}", method="DELETE", status=409)
        self.web.request(f"{management}/instruments/{security}?includeFeeds=true", method="DELETE", status=204)
        self.web.request(f"{management}/organizations/{company}", method="DELETE", status=204)
        first = pull()
        complete = self.web.request(catalog)
        self.assertEqual(complete["subscription"], selected)
        self.assertEqual(complete["pending"], [])
        self.assertEqual(self.web.request(path + "/transactions")["total"], 0)
        self.assertTrue(first["full"])
        self.assertGreater(first["changed"], 0)
        price = "SELECT trim_scale(close_price) FROM market_price WHERE quote_date='2025-01-03'"
        self.assertEqual(sql("stockify", price), b"150")
        self.assertEqual(sql("stockify", "SELECT trim_scale(rate) FROM fx_rate WHERE rate_date='2025-01-03' AND base_currency_id=resolve_currency('EUR') AND quote_currency_id=resolve_currency('USD')"), b"1.25")
        self.assertEqual(sql("stockify", "SELECT count(*) FROM company_figures WHERE revenue=1000"), b"1")
        instrument = sql("stockify", "SELECT id FROM instrument WHERE isin='US0231351067'").decode()
        ratios = """SELECT a.new_units,a.old_units,a.recorded_by IS NULL FROM corporate_action a
                    JOIN instrument i ON i.id=a.instrument_id WHERE i.isin='US0231351067' ORDER BY a.ex_date"""
        self.assertEqual(sql("stockify", ratios), b"2|1|t")
        chart = f"/backend/api/v1/instruments/{instrument}/prices?from=2025-01-03&to=2025-01-03"
        self.assertEqual(self.web.request(chart)["items"][0]["splitAdjustedClose"], "75")
        # A targeted read must pick up a second event even outside its price overlap.
        sql("marketdata", """INSERT INTO corporate_action(instrument_id,ex_date,new_units,old_units,source)
                              SELECT id,'2025-01-07',1,5,'MANUAL' FROM instrument WHERE isin='US0231351067'""")
        # A targeted read can reuse an imported series without a direct provider account.
        sql("marketdata", """INSERT INTO daily_price(feed_id,trading_date,close)
                             SELECT id,CURRENT_DATE-1,165 FROM price_feed WHERE provider_symbol='AMZN.US'""")
        crypto = sql("stockify", "SELECT id FROM instrument WHERE kind='CRYPTO' AND symbol='BTC' AND isin IS NULL").decode()
        self.assertEqual(crypto, "tr-btc")
        self.addCleanup(sql, "marketdata", """DELETE FROM daily_price WHERE feed_id IN
                           (SELECT id FROM price_feed WHERE provider_symbol='BTC-USD.CC')""")
        sql("marketdata", """INSERT INTO daily_price(feed_id,trading_date,close)
                             SELECT id,CURRENT_DATE-age,98765 FROM price_feed CROSS JOIN (VALUES (180),(1)) d(age)
                             WHERE provider_symbol='BTC-USD.CC'""")
        single(crypto, "PRICES", "SAVED", 2)
        single(crypto, "PRICES", "SAVED", 0)
        btc_series = """SELECT source,currency,count(*),count(DISTINCT feed_id) FROM instrument_price
                        WHERE instrument_id='tr-btc' GROUP BY source,currency ORDER BY source"""
        expected_btc = b"EODHD.BTC-EUR.CC|EUR|1|1\nEODHD.BTC-USD.CC|USD|2|1"
        self.assertEqual(sql("stockify", btc_series), expected_btc)
        single(instrument, "PRICES", "SAVED", 2)
        single(instrument, "PRICES", "SAVED", 0)
        editor = f"/backend/api/v1/catalog/instruments/{instrument}/sync-runs"
        options = self.web.request(editor)
        self.assertTrue(options["marketDataConfigured"])
        self.assertFalse(options["eodhdConfigured"])
        self.assertFalse(options["secConfigured"])
        self.web.request(route + "/runs", method="POST", status=409,
                         body={"mode": "SEC_REPORTS", "instrumentIds": [instrument], "source": "DIRECT"})
        self.assertTrue(options["marketDataEligible"])
        result = self.web.request(editor, method="POST", body={})
        self.assertEqual(result["latestPriceDate"], sql("marketdata", "SELECT CURRENT_DATE-1").decode())
        self.assertEqual(result["pricesUpserted"], 0)
        self.assertEqual(self.web.request(editor)["lastRun"]["latestPriceDate"], result["latestPriceDate"])
        self.web.request(editor, method="POST", body={"source": "DIRECT"}, status=409)
        self.web.request(route + "/runs", method="POST", status=409,
                         body={"mode": "PRICES", "instrumentIds": [instrument], "source": "DIRECT"})
        self.assertEqual(sql("stockify", ratios), b"2|1|t\n1|5|t")
        self.assertEqual(self.web.request(chart)["items"][0]["splitAdjustedClose"], "375")
        self.assertEqual(sql("stockify", "SELECT count(*) FROM ledger_entry WHERE type='SPLIT'"), b"0")
        single(instrument, "EODHD_REPORTS", "NO_DATA", 0)
        self.assertEqual(self.read("/sync-jobs"), [])
        self.assertEqual(self.web.request(route + "/pull")["watermark"], first["watermark"])
        preview = self.web.request(f"/backend/api/v1/instruments/{instrument}/fundamentals/import-previews",
                                   method="POST", body={"provider": "SEC"})
        self.assertEqual(preview["source"], "SEC.0001018724")
        self.assertEqual([row["fiscalYear"] for row in preview["periods"]], [2024])
        sql("marketdata", "UPDATE daily_price SET close=151,updated_at=now() WHERE trading_date='2025-01-03'")
        # Fail at the last write of the import in the disposable installation.
        sql("stockify", """ALTER TABLE market_data_pull ADD CONSTRAINT reject_checkpoint
                           CHECK (state <> 'SUCCEEDED') NOT VALID""")
        try:
            failure = pull("FAILED")
            self.assertFalse(failure["full"])
            self.assertTrue(failure["error"])
            self.assertEqual(failure["watermark"], first["watermark"])
            self.assertEqual(sql("stockify", price), b"150")
        finally:
            sql("stockify", "ALTER TABLE market_data_pull DROP CONSTRAINT reject_checkpoint")
        pull()
        self.assertEqual(sql("stockify", price), b"151")
        sql("stockify", "UPDATE market_price SET close_price=155,source_updated_at=NULL WHERE quote_date='2025-01-03'")
        sql("marketdata", "UPDATE daily_price SET close=152,updated_at=now() WHERE trading_date='2025-01-03'")
        # A historical backfill outside the overlap only appears in a new full snapshot.
        sql("marketdata", """INSERT INTO daily_price(feed_id,trading_date,close,updated_at)
                             SELECT id,'2025-01-02',145,'2025-01-02T18:00:00Z' FROM price_feed
                             WHERE provider_symbol='AMZN.US'""")
        historical = "SELECT trim_scale(close_price) FROM market_price WHERE quote_date='2025-01-02'"
        self.assertFalse(pull()["full"])
        self.assertEqual(sql("stockify", historical), b"")
        self.assertEqual(sql("stockify", price), b"155")
        self.assertTrue(pull(full=True)["full"])
        self.assertEqual(sql("stockify", historical), b"145")
        self.assertEqual(sql("stockify", price), b"155")
        self.assertEqual(sql("stockify", btc_series), expected_btc)
        self.assertEqual(sql("stockify", """SELECT p.source FROM instrument_price_preference pref
                        JOIN instrument_price p USING (instrument_id,feed_id) WHERE pref.instrument_id='tr-btc'"""),
                         b"EODHD.BTC-EUR.CC")

        # A new split changes the JSON projection, while the raw revision must
        # stay identical after both the targeted read and the full ZIP import.
        revision = """SELECT extract(epoch FROM p.source_updated_at) FROM market_price p
                      JOIN price_feed_details v ON v.feed_id=p.feed_id
                      WHERE v.source='EODHD.AMZN.US' AND p.quote_date=CURRENT_DATE-1"""
        raw = sql("marketdata", """SELECT extract(epoch FROM p.updated_at) FROM daily_price p
                                    JOIN price_feed f ON f.id=p.feed_id
                                    WHERE f.provider_symbol='AMZN.US' AND p.trading_date=CURRENT_DATE-1""")
        self.assertTrue(raw)
        self.assertEqual(sql("stockify", revision), raw)
        sql("marketdata", """INSERT INTO corporate_action(instrument_id,ex_date,new_units,old_units,source)
                             SELECT id,CURRENT_DATE,2,1,'EODHD' FROM instrument WHERE isin='US0231351067'""")
        single(instrument, "PRICES", "SAVED", 1)
        self.assertEqual(sql("stockify", revision), raw)
        self.assertTrue(pull(full=True)["full"])
        self.assertEqual(sql("stockify", revision), raw)

    def test_catalog_crud_survives_reinitialization(self):
        currency = {"code": "CAD", "name": "Dollar", "fxEnabled": True}
        self.assertEqual(self.admin("POST", "/currencies", currency, 201)["code"], "CAD")
        self.addCleanup(self.admin, "DELETE", "/currencies/CAD")
        self.admin("PUT", "/currencies/CAD", {"name": "Canadian dollar", "fxEnabled": False})
        issuer = self.admin("POST", "/organizations", {"name": "Test issuer"}, 201)["id"]
        self.addCleanup(self.admin, "DELETE", f"/organizations/{issuer}")
        stock = {"isin": "CA0000000001", "name": "Test", "organizationId": issuer}
        instrument = self.admin("POST", "/instruments", stock, 201)["id"]
        self.addCleanup(self.admin, "DELETE", f"/instruments/{instrument}")
        venue = {"instrumentId": instrument, "symbol": "TST", "exchange": "XTSE", "currency": "CAD"}
        listing = self.admin("POST", "/listings", venue, 201)["id"]
        self.addCleanup(self.admin, "DELETE", f"/listings/{listing}")
        self.assertEqual(self.read(f"/listings/{listing}")["feeds"], [])
        feed = f"/listings/{listing}/feeds/eodhd/TST.TO"
        fundamentals = f"/instruments/{instrument}/fundamentals/eodhd"
        self.admin("PUT", f"/listings/{listing}", venue, 405)
        self.assertEqual(self.read(f"/listings/{listing}/prices"), [])
        self.admin("PUT", feed, {"interval": "DAILY"}, 201)
        self.admin("PUT", feed, {"interval": "WEEKLY"})
        self.assertEqual(self.read(feed)["interval"], "WEEKLY")
        self.admin("PUT", fundamentals, {"providerSymbol": "TST.TO", "enabled": False}, 201)
        self.assertFalse(self.read(fundamentals)["enabled"])
        self.assertFalse(self.read(f"/instruments/{instrument}")["fundamentals"][0]["enabled"])
        self.admin("DELETE", "/currencies/CHF")
        self.addCleanup(self.admin, "POST", "/currencies", {"code": "CHF", "name": "Schweizer Franken", "fxEnabled": True}, 201)
        self.cli("sync", "--only", "catalog")
        result = self.read(f"/listings/{listing}")
        self.assertEqual(result["isin"], stock["isin"])
        self.assertTrue(result["feeds"][0]["enabled"])
        for source in (feed, fundamentals):
            self.admin("DELETE", source)
            self.read(source, status=404)
        self.assertEqual(self.read(f"/listings/{listing}")["feeds"], [])
        self.assertEqual(self.read(f"/instruments/{instrument}")["fundamentals"], [])
        self.assertEqual(self.read("/currencies/CAD"), {"code": "CAD", "name": "Canadian dollar", "fxEnabled": False})
        self.read("/currencies/CHF", status=404)


if __name__ == "__main__":
    unittest.main()
