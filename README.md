# Stockify

Stockify ist eine selbst gehostete Portfolio- und Research-Anwendung. Importiere dein Trade-Republic-Depot per CSV, werte Käufe und Verkäufe nach FIFO aus und untersuche Aktien anhand von Kursen und Unternehmensberichten. Jedes Konto hat ein privates Depot. Instrumentenkatalog, Kursreihen und Kennzahlen teilen sich alle Konten einer Installation.

## Schnellstart

Für eine neue Installation brauchst du Docker mit Compose v2. Kopiere bei der Ersteinrichtung [.env.example](.env.example) als `.env` neben [compose.yaml](compose.yaml). **Nur `STOCKIFY_DB_PASSWORD` ist Pflicht.** Erzeuge ein eigenes Passwort, etwa mit `openssl rand -hex 32`. Behalte bei einem Update die vorhandene Datei und das bisherige Passwort bei.

**Aus dem Quellcode** kannst du direkt Web, Core und PostgreSQL starten.

```sh
docker compose -f compose.yaml -f compose.dev.yaml up --build --wait
```

**Mit veröffentlichten Images** genügen die Compose-Datei und die Konfiguration. Wähle eine verfügbare `STOCKIFY_VERSION` und starte mit `docker compose up --wait`. Die Images werden beim ersten erfolgreichen [Release](.github/workflows/release.yml) bereitgestellt.

Öffne [Stockify](http://localhost:3000) und erstelle das erste Konto. Es erhält Administratorrechte. Richte es vor dem Freigeben der Anwendung ein. Weitere Konten erhalten Benutzerrechte. Für den Einstieg ist kein Marktdatenzugang erforderlich.

Mit dem optionalen [Compose-Profil `market-data`](docs/installation.md#market-data-aktivieren) kannst du außerdem Kurse in einer eigenen Datenbank auf demselben PostgreSQL-Server sammeln. Der Go-Dienst läuft auch eigenständig. Core kann [Daten über die API abrufen](docs/installation.md#core-mit-market-data-verbinden). Der manuelle ZIP-Import bleibt verfügbar.

Unter **Transaktionen → CSV importieren** kannst du den Brokerexport prüfen und anschließend übernehmen. Zum Ausprobieren gibt es eine [synthetische Demo-CSV](web/public/demo-transaktionen.csv). Private Dateien gehören außerhalb von `web/` und `core/`, beispielsweise in den lokal ignorierten Ordner `private/`.

## Einstellungen ändern

Die [Konfiguration](docs/configuration.md) zeigt, welche Datei für welchen Dienst gilt. Für den gemeinsamen Stack genügt die `.env` im Hauptverzeichnis. Auch das optionale Profil liest seine Zugänge dort. Die Datei `market-data/.env` gilt ausschließlich für den eigenständigen Start aus diesem Unterordner.

Für [Zeitpläne, Limits und Archiv](docs/configuration.md#einstellungen-in-market-data-überschreiben) haben gesetzte Umgebungsvariablen in Market Data Vorrang vor der YAML-Datei. Mit `python3 scripts/check-config.py` kannst du die [aktiven Einstellungen prüfen](docs/configuration.md#prüfen-und-übernehmen), ohne Container zu starten oder Schlüssel anzuzeigen.

## Orientierung

| Bereich | Inhalt |
| --- | --- |
| [Web](web/README.md) | Nuxt-Oberfläche und Weiterleitung der Browseranfragen unter `/backend` |
| [Core](core/README.md) | Quarkus-API, Geschäftslogik, Hintergrundaufgaben und PostgreSQL-Migrationen |
| [Market Data](market-data/README.md) | Go-Dienst für Tageskurse und Wechselkurse mit REST-API und ZIP-Export |
| [Installation](docs/installation.md) | Self-Hosting, Umstieg von der alten Verzeichnisstruktur und Updates |
| [Konfiguration](docs/configuration.md) | Ports, Zugänge und Zeitpläne |
| [Datensicherung](docs/backup.md) | Sicherung und Wiederherstellungsprobe mit den [Betriebsskripten](scripts/) |
| [Bedienung](docs/usage.md) | Depot, Auswertungen und Marktdaten |
| [REST-API](docs/api.md) | Externe Systeme anbinden und persönliche API-Schlüssel verwenden |
| [Entwicklung](docs/development.md) | Lokale Umgebung, API-Vertrag und [Integrationstests](tests/integration/) |
