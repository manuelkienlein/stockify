"""Render the shipped examples with Docker Compose, without a daemon or a real .env."""
import json
import os
import re
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
MARKET = ROOT / "market-data"
CHECK = ROOT / "scripts/check-config.py"
SECRET = "synthetic-private-value"


class Configuration(unittest.TestCase):
    def setUp(self):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.env_file = Path(directory.name) / ".env"
        self.env = {k: v for k, v in os.environ.items()
                    if not k.startswith(("STOCKIFY_", "MARKET_DATA_", "COMPOSE_", "AWS_", "POSTGRES_",
                                         "SEC_", "EODHD_", "LOG_LEVEL"))}

    def example(self, folder=ROOT, **settings):
        template = (folder / ".env.example").read_text()
        # A None value uncomments the example verbatim, including references to earlier keys.
        for key, value in settings.items():
            template, count = re.subn(rf"^(?:# )?{key}=(.*)$",
                                      lambda m: f"{key}={m[1] if value is None else value}",
                                      template, flags=re.MULTILINE)
            self.assertEqual(count, 1, key)
        self.env_file.write_text(template)
        self.folder = folder
        self.options = ["--env-file", str(self.env_file)]

    def services(self):
        result = subprocess.check_output(["docker", "compose", *self.options, "config", "--format", "json"],
                                         cwd=self.folder, env=self.env)
        return json.loads(result)["services"]

    def check(self, expected=0):
        result = subprocess.run([sys.executable, CHECK, *self.options], cwd=self.folder, env=self.env,
                                text=True, capture_output=True)
        output = result.stdout + result.stderr
        self.assertNotIn(SECRET, output)
        self.assertEqual(result.returncode, expected, output)
        return output

    def test_examples_cover_compose_inputs(self):
        for folder in (ROOT, MARKET):
            compose = "\n".join(p.read_text() for p in folder.glob("compose*.yaml"))
            inputs = set(re.findall(r"(?<!\$)\$\{([A-Z_0-9]+)", compose))
            inputs.update(re.findall(r"^      (MARKET_DATA_\w+):$", compose, re.MULTILINE))
            keys = re.findall(r"^(?:# )?([A-Z_0-9]+)=", (folder / ".env.example").read_text(), re.MULTILINE)
            self.assertCountEqual(keys, inputs | ({"COMPOSE_FILE", "COMPOSE_PROFILES"} if folder == ROOT else set()))

    def test_minimal_stack_and_core_defaults(self):
        self.example(STOCKIFY_MARKET_EODHD_API_TOKEN=SECRET)
        self.assertIn("STOCKIFY_DB_PASSWORD", self.check(1))
        self.example(STOCKIFY_DB_PASSWORD=SECRET)
        services = self.services()
        self.assertEqual(set(services), {"core", "db", "web"})
        self.assertEqual(services["web"]["environment"], {"NUXT_BACKEND_BASE": "http://core:8080"})
        properties = (ROOT / "core/src/main/resources/application.properties").read_text()
        defaults = re.findall(r"\$\{(STOCKIFY_(?:AUTH|CORS|MARKET)_\w+):([^}]*)}", properties)
        self.assertTrue(defaults)
        for key, default in defaults:
            self.assertEqual(services["core"]["environment"][key], default, key)
        self.assertIn("web 3000", self.check())

    def test_external_market_data_has_no_local_dependencies(self):
        self.example(STOCKIFY_DB_PASSWORD=SECRET, STOCKIFY_MARKET_DATA_URL="https://data.example.test/api",
                     STOCKIFY_MARKET_DATA_API_KEY=SECRET + "-read")
        self.assertNotIn("market-data", self.services())
        self.check()
        self.env["STOCKIFY_MARKET_DATA_URL"] = "https://data.example.test/api/v1/"
        self.assertIn("Versionsnummer", self.check(1))
        self.env["STOCKIFY_MARKET_DATA_URL"] = "https://data.example.test/api"
        self.env["STOCKIFY_MARKET_DATA_API_KEY"] = "Bearer " + SECRET
        self.assertIn("Bearer", self.check(1))
        self.env["STOCKIFY_MARKET_DATA_URL"] = "https://data.example.test:99999"
        self.assertIn("STOCKIFY_MARKET_DATA_URL", self.check(1))

    def test_local_build_with_shared_read_key(self):
        self.example(STOCKIFY_DB_PASSWORD=SECRET, COMPOSE_FILE=None, COMPOSE_PROFILES=None,
                     MARKET_DATA_API_KEY=SECRET + "-read", MARKET_DATA_ADMIN_KEY=SECRET + "-write",
                     STOCKIFY_MARKET_DATA_URL=None, STOCKIFY_MARKET_DATA_API_KEY=None)
        services = self.services()
        core = services["core"]["environment"]
        market = services["market-data"]["environment"]
        self.assertEqual(core["STOCKIFY_MARKET_DATA_API_KEY"], market["MARKET_DATA_API_KEY"])
        self.assertEqual(core["STOCKIFY_MARKET_SYNC_CRON"], "0 30 23 * * ?")
        self.assertNotIn(market["MARKET_DATA_ADMIN_KEY"], core.values())
        self.assertEqual(market["PGPASSWORD"], SECRET)
        self.check()
        self.env["STOCKIFY_MARKET_DATA_URL"] = "http://market-data:8081"
        self.assertIn("http://market-data:8080", self.check(1))
        self.env["MARKET_DATA_CONFIG_FILE"] = "./missing-" + SECRET + ".yaml"
        self.assertIn("MARKET_DATA_CONFIG_FILE", self.check(1))

    def test_yaml_overrides_are_scoped_to_market_data(self):
        for folder, required in [(ROOT, dict(STOCKIFY_DB_PASSWORD=SECRET, MARKET_DATA_DB_PASSWORD=SECRET + "-db",
                                             COMPOSE_PROFILES=None)),
                                 (MARKET, dict(POSTGRES_PASSWORD=SECRET))]:
            with self.subTest(folder=folder):
                required["MARKET_DATA_SEC_CONTACT" if folder == ROOT else "SEC_CONTACT"] = "ops@example.org"
                self.example(folder, **required, MARKET_DATA_API_KEY=SECRET + "-read",
                             MARKET_DATA_SYNC_METADATA_ENABLED="true", MARKET_DATA_SYNC_METADATA_MODE="overwrite",
                             MARKET_DATA_SYNC_METADATA_CRON='"0 3 1 * *"', MARKET_DATA_SYNC_METADATA_PROVIDERS="sec,eodhd",
                             MARKET_DATA_SYNC_PRICES_SPLIT_INTERVAL_DAYS="8", MARKET_DATA_SYNC_FUNDAMENTALS_ENABLED="true",
                             MARKET_DATA_SYNC_PRICES_ENABLED="false", MARKET_DATA_SYNC_FX_OVERLAP_DAYS="0",
                             MARKET_DATA_SYNC_PRICES_CRON='"0 6 * * *"', MARKET_DATA_PROVIDERS_EODHD_DAILY_LIMIT="81",
                             MARKET_DATA_SYNC_PRICES_DEFAULT_INTERVAL="WEEKLY", MARKET_DATA_SERVER_MAX_EXPORTS="4",
                             MARKET_DATA_RETENTION_RUN_DAYS="60", MARKET_DATA_RETENTION_JOB_DAYS="400",
                             MARKET_DATA_PROVIDERS_EODHD_RESERVE="5", MARKET_DATA_PROVIDERS_EODHD_CHECK_USAGE="true")
                services = self.services()
                market = services["market-data"]["environment"]
                self.assertEqual(market["SEC_CONTACT"], "ops@example.org")
                self.assertEqual(market["MARKET_DATA_SYNC_FUNDAMENTALS_ENABLED"], "true")
                self.assertEqual(market["MARKET_DATA_SYNC_PRICES_SPLIT_INTERVAL_DAYS"], "8")
                self.assertEqual(market["MARKET_DATA_SYNC_PRICES_ENABLED"], "false")
                self.assertEqual(market["MARKET_DATA_SYNC_FX_OVERLAP_DAYS"], "0")
                self.assertEqual(market["MARKET_DATA_SYNC_PRICES_CRON"], "0 6 * * *")
                self.assertEqual(market["MARKET_DATA_PROVIDERS_EODHD_DAILY_LIMIT"], "81")
                for name, value in {
                    "SYNC_METADATA_ENABLED": "true", "SYNC_METADATA_MODE": "overwrite",
                    "SYNC_METADATA_CRON": "0 3 1 * *", "SYNC_METADATA_PROVIDERS": "sec,eodhd",
                    "SYNC_PRICES_DEFAULT_INTERVAL": "WEEKLY", "SERVER_MAX_EXPORTS": "4",
                    "RETENTION_RUN_DAYS": "60", "RETENTION_JOB_DAYS": "400",
                    "PROVIDERS_EODHD_RESERVE": "5", "PROVIDERS_EODHD_CHECK_USAGE": "true",
                }.items():
                    self.assertEqual(market["MARKET_DATA_" + name], value)
                self.assertFalse(market.get("MARKET_DATA_SCHEDULER_TIMEZONE"))
                output = self.check()
                self.assertIn("MARKET_DATA_SYNC_PRICES_ENABLED", output)
                self.assertIn("MARKET_DATA_SERVER_MAX_EXPORTS", output)
                self.assertIn("MARKET_DATA_RETENTION_RUN_DAYS", output)
                self.assertNotIn("MARKET_DATA_SCHEDULER_TIMEZONE", output)
                for name, service in services.items():
                    if name != "market-data":
                        self.assertNotIn("MARKET_DATA_SYNC_PRICES_ENABLED", service.get("environment", {}))

    def test_optional_profile_is_independent_of_core(self):
        self.example(STOCKIFY_DB_PASSWORD=SECRET, MARKET_DATA_API_KEY=SECRET + "-read")
        self.options += ["--profile", "market-data"]
        self.assertIn("MARKET_DATA_DB_PASSWORD", self.check(1))
        self.env["MARKET_DATA_DB_PASSWORD"] = SECRET + "-db"
        services = self.services()
        self.assertEqual(services["market-data"]["environment"]["PGPASSWORD"], SECRET + "-db")
        self.assertFalse(services["core"]["environment"]["STOCKIFY_MARKET_DATA_API_KEY"])
        self.check()
        self.env["STOCKIFY_MARKET_DATA_URL"] = "http://market-data:8080"
        self.assertIn("STOCKIFY_MARKET_DATA_API_KEY", self.check(1))
        self.env["STOCKIFY_MARKET_DATA_API_KEY"] = SECRET + "-wrong"
        self.assertIn("MARKET_DATA_API_KEY", self.check(1))

        self.env.update(STOCKIFY_MARKET_DATA_API_KEY=SECRET + "-read", MARKET_DATA_ADMIN_KEY=SECRET + "-write")
        self.assertFalse(self.services()["core"]["environment"]["STOCKIFY_MARKET_DATA_ADMIN_KEY"])
        self.env["STOCKIFY_MARKET_DATA_ADMIN_KEY"] = SECRET + "-read"
        self.assertIn("STOCKIFY_MARKET_DATA_ADMIN_KEY", self.check(1))
        self.env["STOCKIFY_MARKET_DATA_ADMIN_KEY"] = SECRET + "-write"
        self.check()

    def test_standalone(self):
        self.example(MARKET, POSTGRES_PASSWORD=SECRET, MARKET_DATA_API_KEY=SECRET + "-read")
        market = self.services()["market-data"]["environment"]
        self.assertEqual(market["EODHD_API_TOKEN"], "demo")
        self.assertFalse(market["MARKET_DATA_ADMIN_KEY"])
        self.check()
        self.env["MARKET_DATA_ADMIN_KEY"] = SECRET + "-read"
        self.assertIn("MARKET_DATA_ADMIN_KEY", self.check(1))


if __name__ == "__main__":
    unittest.main()
