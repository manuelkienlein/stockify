# Market Data

Der eigenständige Go-Dienst lädt Tageskurse von EODHD und speichert sie in einer eigenen PostgreSQL-Datenbank. Er liefert JSON, CSV und ein ZIP für den manuellen Stockify-Import. Die API greift ausschließlich auf die lokale Datenbank zu. Es gibt keine Verbindung zu einer Stockify-Instanz.

## Erster Start mit Docker Compose

Alle Befehle in diesem Dokument laufen **im Verzeichnis `market-data/`**. Dieses Verzeichnis lässt sich auch als eigenes Projekt betreiben.

```sh
cp config.example.yaml config.yaml
cp .env.example .env
```

Trage in der lokalen `.env` drei getrennte Werte ein.

| Variable | Verwendung |
| --- | --- |
| `POSTGRES_PASSWORD` | Passwort für die neue Datenbank. Beim ersten Anlegen des Volumes gesetzt. |
| `MARKET_DATA_API_KEY` | Eigener Schlüssel für Lesezugriffe. Beispielsweise mit `openssl rand -hex 32` erzeugen. |
| `EODHD_API_TOKEN` | Token für den Kursanbieter. Nur für Abrufe nötig. |

Prüfe die Liste `instruments` in `config.yaml`. Die Vorlage enthält Apple und Microsoft. Die Angaben zu Börse und Währung stammen aus dieser Datei. Stelle sicher, dass sie zur Notierung des Anbieters passen. Für einen reinen Lesebetrieb ohne EODHD-Token setze `sync.prices.enabled` auf `false`.

```sh
docker compose up --build --wait
curl -fsS http://127.0.0.1:8081/health/ready
docker compose exec market-data market-data sync
```

Der letzte Befehl startet den ersten Abruf sofort und verbraucht Anbieteranfragen. Ohne ihn wartet der Dienst auf den nächsten Termin. Die Standardzeit ist täglich 22:30 UTC. Den externen Port änderst du mit `MARKET_DATA_PORT` in der lokalen `.env`. Lasse `server.port` für die mitgelieferte Compose-Datei auf 8080.

Compose bindet die API an den lokalen Rechner. PostgreSQL hat keinen veröffentlichten Port. Die benannten Volumes `database` und `archive` bleiben bei `docker compose down` erhalten. Nutze eine eigene Datenbank mit direkter Verbindung für diesen Dienst.

## Kurse in Stockify importieren

Erzeuge das ZIP im laufenden Container und kopiere es auf den Host.

```sh
docker compose exec market-data market-data export --format zip --output /tmp/prices.zip
docker compose cp market-data:/tmp/prices.zip ./prices.zip
```

Unter **Einstellungen → Admin → Import & Export** in Stockify das ZIP wählen, die Vorschau prüfen und bestätigen. Das ZIP enthält `stockify-data/prices.csv`, bei großen Datenmengen zusätzlich nummerierte Teile. Es enthält keine Stammdaten. Wertpapiere müssen in Stockify über ihre ISIN vorhanden sein und die Währungen müssen bekannt sein. Mit `--isin US0378331005`, `--from 2026-01-01` und `--to 2026-01-31` lässt sich der Export eingrenzen.

**Korrekturen** übernimmt der Dienst für bestehende Kurse. Der aktuelle CSV-/ZIP-Import in Stockify überspringt vorhandene Kurse derselben Reihe am selben Handelstag. Ein erneuter Import ergänzt deshalb nur fehlende Kurse. Quellen werden als `EODHD.AAPL.US` und Handelsplätze als MIC übertragen. Für Anbieterkurse bleibt `recorded_at` leer.

## REST-API

Die [OpenAPI-Datei](openapi.yaml) beschreibt alle Endpunkte. Setze für die folgenden Beispiele `MARKET_DATA_API_KEY` in der aufrufenden Shell auf denselben Wert wie in der Compose-Konfiguration. Der Token des Anbieters bleibt im Dienst.

```sh
api=http://127.0.0.1:8081/api/v1
curl -fsS -H "Authorization: Bearer $MARKET_DATA_API_KEY" "$api/listings?isin=US0378331005"
curl -fsS -H "Authorization: Bearer $MARKET_DATA_API_KEY" "$api/prices?isin=US0378331005&limit=10"
curl -fsS -H "Authorization: Bearer $MARKET_DATA_API_KEY" "$api/exports/prices.zip" -o prices.zip
```

| GET | Ergebnis |
| --- | --- |
| `/health/live`, `/health/ready` | Prozess bzw. Datenbank erreichbar, ohne Schlüssel |
| `/api/v1/instruments`, `/api/v1/instruments/{id}` | Instrumente und lokale IDs |
| `/api/v1/listings` | Notierungen mit Handelsplatz und Währung |
| `/api/v1/listings/{id}/prices` | Tageskurse einer Notierung |
| `/api/v1/listings/{id}/prices/latest` | Jüngster passender Tageskurs |
| `/api/v1/prices` | Tageskurse aller passenden Notierungen |
| `/api/v1/exports/prices.csv`, `/api/v1/exports/prices.zip` | Vollständiger Export der gefilterten Daten |

`isin` filtert nach Wertpapier. Kursabfragen und Exporte akzeptieren inklusive Datumsgrenzen `from` und `to` im Format YYYY-MM-DD. `updatedSince` filtert inklusive nach dem Änderungszeitpunkt in RFC 3339, beispielsweise `2026-01-01T00:00:00Z`. Preislisten liefern standardmäßig 1.000, maximal 10.000 Zeilen je Anfrage, sortiert nach Kursreihe und Datum. Für die nächste Seite `offset` erhöhen. Bei parallelen Änderungen können sich Seitengrenzen verschieben. Für einen konsistenten Gesamtabzug den Export verwenden.

Dezimalwerte werden als Strings ohne Gleitkommarundung übertragen. Die Ausgabe unterscheidet fehlendes Volumen von null gehandelten Stücken. ZIP und CSV werden vor dem Download temporär erzeugt. Das Limit beträgt 512 MiB pro Download und 4 GiB entpackt. Bei HTTP 422 den Zeitraum verkleinern.

## Betrieb und Abrufverhalten

- `serve` und `sync` führen die eingebetteten SQL-Migrationen aus und gleichen die komplette Instrumentenliste mit der Datenbank ab. Entfernte Einträge werden deaktiviert. Ihre Historie bleibt verfügbar. Ein vorhandenes Anbietersymbol kann nicht stillschweigend einer anderen Notierung zugeordnet werden.
- Nach Konfigurationsänderungen den Dienst mit `docker compose up -d --force-recreate market-data` neu erstellen. Verwende für manuelle Abrufe dieselbe Konfiguration. `--symbol` begrenzt nur den Abruf.
- `sync.prices.cron` hat fünf Felder. `scheduler.timezone` bestimmt die Zeitzone. Der erste Abruf umfasst standardmäßig 365 Kalendertage. Weitere Abrufe beginnen 14 Tage vor dem letzten gespeicherten Handelstag. So werden Ausfallzeiten und jüngere Preisberichtigungen erfasst. Ältere Korrekturen gezielt mit `--from` abrufen.
- Für jeden Abruf werden höchstens 730 Kalendertage auf einmal angefordert. Das Tageslimit gilt pro UTC-Tag, das Minutenlimit für die letzten 60 Sekunden. Auch Wiederholungen zählen. Bei vorübergehenden Verbindungsfehlern gibt es bis zu drei Versuche. Eine Sperre des Anbieters bleibt über Neustarts erhalten. Nach Ablauf erfolgt der nächste Versuch beim nächsten geplanten oder manuellen Lauf.
- Die Datenbank sperrt gleichzeitige Schreibläufe. Bei knappen Kontingenten kommen länger nicht bearbeitete Reihen zuerst dran. `sync_run` protokolliert Status, Zeiten und Zahl der geänderten Zeilen. Die Logs sind JSON. Anzeigen mit `docker compose logs -f market-data`.
- Neue Kurse und tatsächliche Korrekturen werden pro Datenpaket atomar gespeichert. Eine leere Antwort löscht keine vorhandenen Kurse. Bei Teilerfolgen bleiben bereits gespeicherte Daten erhalten.

## Optionales Archiv

Mit `archive.enabled: true` wird pro Kursreihe und Kalenderjahr eine komprimierte CSV erzeugt, etwa `/data/archive/prices/EODHD.AAPL.US/2026.csv.gz`. Das lokale Archiv liegt in Compose im Volume `archive`. Für einen Hostordner den Mount durch `./archive:/data/archive` ersetzen und dem Containerbenutzer mit UID 10001 Schreibzugriff geben.

Alternativ kann ein S3-kompatibles Ziel verwendet werden.

```yaml
archive:
  enabled: true
  storage: s3
  region: eu-central-1
  bucket: my-market-data
  prefix: archive
  # endpoint: https://s3.example.org
  raw: false
```

Die Zugangsdaten kommen über das AWS-SDK, etwa aus den AWS-Variablen in `.env`. Für ein eigenes S3-Ziel setzt `endpoint` den Endpunkt und aktiviert Pfadadressierung.

Bei der ersten Archivierung wird die bisherige Historie geschrieben. Danach werden nur geänderte Jahre neu erzeugt. Scheitert ein Upload, bleibt der letzte erfolgreiche Stand in PostgreSQL erhalten und der nächste Lauf versucht es erneut. Mit `market-data archive` lässt sich das normalisierte Archiv vollständig neu aufbauen. `raw: true` speichert zusätzlich validierte Anbieterantworten als `.json.gz`. Diese Originalantworten lassen sich aus normalisierten Kursen nicht wiederherstellen. Das Archiv ersetzt kein Datenbank-Backup.

## Lokale Entwicklung ohne Docker

Go 1.26.1 oder neuer und eine eigene PostgreSQL-Datenbank verwenden. Das Binary liest die Prozessumgebung. Die lokale `.env` wird von Docker Compose geladen. Beim direkten Aufruf `DATABASE_URL` (PostgreSQL-URL oder pgx-Verbindungsparameter) und benötigte Schlüssel in der Shell setzen.

```sh
go build -o market-data ./cmd/market-data
./market-data validate-config --config config.example.yaml
./market-data serve
```

In einer weiteren Shell sind folgende Befehle möglich.

```sh
./market-data sync --symbol AAPL.US --from 2026-01-01 --to 2026-01-31
./market-data export --format csv --isin US0378331005 --output prices.csv
./market-data export --format zip --output prices.zip
./market-data archive
```

Die Konfiguration wird standardmäßig aus `config.yaml` geladen. `validate-config` prüft die YAML-Datei ohne Datenbank und ohne Anbieteraufruf. Für `export` und `archive` muss die Datenbank zuvor durch `serve` oder `sync` initialisiert worden sein.

### Tests

```sh
go vet ./...
go test -race ./...
```

Mit `TEST_DATABASE_URL` auf eine **separate Testdatenbank** laufen zusätzlich Migrationen, Kurskorrekturen, Kontingentverwaltung, Deaktivierung und Wiederholung der Archivierung. Jeder Test erstellt ein eigenes temporäres Schema und entfernt es danach. Die Tests verwenden simulierte EODHD-Antworten und einen lokalen S3-Testserver.
