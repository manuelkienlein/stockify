"""Inspect the effective Stockify configuration without starting containers."""
import argparse
import json
import re
import subprocess
import sys
from pathlib import Path
from urllib.parse import urlsplit


def compose_services():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("-f", "--file", action="append", default=[])
    parser.add_argument("--profile", action="append", default=[])
    parser.add_argument("--env-file", action="append", default=[])
    args = parser.parse_args()
    command = ["docker", "compose"]
    for flag, values in (("--env-file", args.env_file), ("-f", args.file), ("--profile", args.profile)):
        for value in values:
            command.extend([flag, value])
    # Compose's JSON and errors may contain secrets. Never echo either stream.
    result = subprocess.run([*command, "config", "--format", "json"], capture_output=True, timeout=30)
    if result.returncode:
        for key in ("STOCKIFY_DB_PASSWORD", "POSTGRES_PASSWORD", "MARKET_DATA_API_KEY"):
            if f"Set {key} in ".encode() in result.stderr:
                sys.exit(f"Pflichtfeld fehlt. Setze {key} in der .env.")
        sys.exit("Compose konnte die Konfiguration nicht laden. Prüfe Dateien und Pflichtfelder in der .env.")
    return json.loads(result.stdout)["services"]


def check_connection(address, token, market, writer=""):
    if not address or not token:
        yield "STOCKIFY_MARKET_DATA_URL und STOCKIFY_MARKET_DATA_API_KEY gemeinsam setzen."
        return
    if not token.isascii() or not token.isprintable() or " " in token:
        yield "STOCKIFY_MARKET_DATA_API_KEY ohne Leerzeichen und ohne Bearer-Präfix eintragen."
    try:
        url = urlsplit(address)
        if (url.scheme not in ("http", "https") or not url.hostname or url.username is not None
                or url.query or url.fragment or any(c.isspace() for c in address)):
            raise ValueError
        port = url.port
    except ValueError:
        yield "STOCKIFY_MARKET_DATA_URL muss eine gültige HTTP(S)-Adresse ohne Zugangsdaten, Query oder Fragment sein."
        return
    if re.search(r"/api/v[0-9]+/*$", url.path):
        yield "Versionsnummer aus STOCKIFY_MARKET_DATA_URL entfernen. Verwende die Dienstadresse oder den Pfad /api."
    if url.hostname == "market-data":
        if not market:
            yield "Für die interne Adresse das Compose-Profil market-data aktivieren."
        elif token != market["MARKET_DATA_API_KEY"].strip():
            yield "Für den internen Dienst STOCKIFY_MARKET_DATA_API_KEY=${MARKET_DATA_API_KEY} setzen."
        if writer and writer != market.get("MARKET_DATA_ADMIN_KEY", "").strip():
            yield "STOCKIFY_MARKET_DATA_ADMIN_KEY muss dem Admin-Schlüssel des internen Dienstes entsprechen."
        if url.scheme != "http" or port != 8080:
            yield "Im Compose-Netz STOCKIFY_MARKET_DATA_URL=http://market-data:8080 verwenden."


def check(services):
    core = services.get("core", {}).get("environment", {})
    market = services.get("market-data", {}).get("environment", {})
    if not core and not market:
        sys.exit("Kein Stockify-Dienst gefunden. Im Projektordner oder in market-data/ starten.")

    if core:
        print("Stockify ·", "lokaler Build" if "build" in services["core"] else "Release-Images")
        address = core.get("STOCKIFY_MARKET_DATA_URL", "").strip()
        token = core.get("STOCKIFY_MARKET_DATA_API_KEY", "").strip()
        writer = core.get("STOCKIFY_MARKET_DATA_ADMIN_KEY", "").strip()
        if writer and (not token or writer == token or not writer.isascii() or not writer.isprintable() or " " in writer):
            yield "STOCKIFY_MARKET_DATA_ADMIN_KEY benötigt eine Leseverbindung und einen separaten Schlüssel."
        if address or token:
            print("Core · Datenquelle Market Data")
            yield from check_connection(address, token, market, writer)
        elif core.get("STOCKIFY_MARKET_EODHD_API_TOKEN") or core.get("STOCKIFY_MARKET_SEC_CONTACT"):
            print("Core · direkter Anbieterzugriff konfiguriert")
        else:
            print("Core · keine Anbieterzugänge konfiguriert")

    if market:
        admin = market.get("MARKET_DATA_ADMIN_KEY", "").strip()
        key = market.get("MARKET_DATA_API_KEY", "").strip()
        print("Market Data ·", "Lese- und Schreibzugriff" if admin else "nur Lesezugriff")
        # Report only the names of active overrides. Viper handles parsing and validation.
        prefixes = ("MARKET_DATA_PROVIDERS_", "MARKET_DATA_SYNC_",
                    "MARKET_DATA_SCHEDULER_", "MARKET_DATA_SERVER_", "MARKET_DATA_RETENTION_")
        overrides = sorted(name for name, value in market.items() if value and name.startswith(prefixes))
        if overrides:
            print("Market Data · ENV überschreibt YAML für", ", ".join(overrides))
        if not key:
            yield "MARKET_DATA_API_KEY für Lesezugriffe setzen."
        if admin and admin == key:
            yield "MARKET_DATA_ADMIN_KEY muss sich vom Leseschlüssel unterscheiden."
        if core and "build" not in services["core"]:
            if not market.get("PGPASSWORD") or market["PGPASSWORD"] == core["STOCKIFY_DB_PASSWORD"]:
                yield "Für die Rolle marketdata ein eigenes MARKET_DATA_DB_PASSWORD setzen."
        mounts = {v["target"]: Path(v["source"]) for v in services["market-data"]["volumes"] if v["type"] == "bind"}
        if not mounts["/app/config.yaml"].is_file():
            yield "MARKET_DATA_CONFIG_FILE muss auf eine vorhandene YAML-Datei zeigen."
        if not mounts["/app/init"].is_dir():
            yield "MARKET_DATA_INIT_DIR muss auf einen vorhandenen Ordner zeigen."

    ports = []
    for service in ("web", "core", "db", "market-data"):
        for port in services.get(service, {}).get("ports", []):
            number = str(port.get("published", ""))
            if number.isdecimal():
                ports.append(f"{service} {number}")
    if ports:
        print("Hostports ·", ", ".join(ports))


if __name__ == "__main__":
    try:
        problems = list(check(compose_services()))
    except (OSError, ValueError, KeyError, subprocess.TimeoutExpired):
        sys.exit("Prüfung fehlgeschlagen. Prüfe Docker Compose, die Compose-Dateien und die Dienstadressen.")
    for problem in problems:
        print("Fehler ·", problem, file=sys.stderr)
    if problems:
        sys.exit(1)
    print("Compose-Einstellungen geprüft.")
