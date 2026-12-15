# Stockify

Stockify ist eine selbst gehostete Portfolio- und Research-Anwendung. Importiere dein Trade-Republic-Depot per CSV, werte Käufe und Verkäufe nach FIFO aus und untersuche Aktien anhand von Kursen und Unternehmensberichten. Jedes Konto hat ein privates Depot. Instrumentenkatalog, Kursreihen und Kennzahlen teilen sich alle Konten einer Installation.

## Schnellstart

Für eine neue Installation brauchst du Docker mit Compose v2. Lege neben [compose.yaml](compose.yaml) eine `.env` nach dem Muster von [.env.example](.env.example) an. Setze `STOCKIFY_DB_PASSWORD` auf ein eigenes, zufälliges Passwort. Bewahre bei einem Update die bestehende Konfiguration und das Datenbankpasswort auf.

**Aus dem Quellcode** kannst du direkt Web, Core und PostgreSQL starten.

```sh
docker compose -f compose.yaml -f compose.dev.yaml up --build --wait
```

**Mit veröffentlichten Images** genügen die Compose-Datei und die Konfiguration. Wähle eine verfügbare `STOCKIFY_VERSION` und starte mit `docker compose up --wait`. Die Images werden beim ersten erfolgreichen [Release](.github/workflows/release.yml) bereitgestellt.

Öffne [Stockify](http://localhost:3000) und erstelle das erste Konto. Es erhält Administratorrechte. Richte es vor dem Freigeben der Anwendung ein. Weitere Konten erhalten Benutzerrechte. Für den Einstieg ist kein Marktdatenzugang erforderlich.

Mit dem optionalen [Compose-Profil `market-data`](docs/installation.md#market-data-aktivieren) kannst du außerdem Kurse in einer eigenen Datenbank auf demselben PostgreSQL-Server sammeln. Der Go-Dienst läuft auch eigenständig. Core kann [Daten über die API abrufen](docs/installation.md#core-mit-market-data-verbinden). Der manuelle ZIP-Import bleibt verfügbar.

Unter **Transaktionen → CSV importieren** kannst du den Brokerexport prüfen und anschließend übernehmen. Zum Ausprobieren gibt es eine [synthetische Demo-CSV](web/public/demo-transaktionen.csv). Private Dateien gehören außerhalb von `web/` und `core/`, beispielsweise in den lokal ignorierten Ordner `private/`.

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
