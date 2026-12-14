# Market Data

Der eigenständige Go-Dienst lädt Tageskurse von EODHD und Euro-Referenzkurse der EZB in eine eigene PostgreSQL-Datenbank. Die REST-API liest ausschließlich gespeicherte Daten. Für den manuellen Import in Stockify gibt es einen gemeinsamen ZIP-Export. Der Dienst benötigt weder eine Stockify-Installation noch Zugriff auf deren Datenbank.

## Betrieb mit Stockify

Das [Compose-Profil `market-data`](../docs/installation.md#market-data-aktivieren) startet den Dienst aus dem Stockify-Hauptverzeichnis. Es verwendet den vorhandenen PostgreSQL-Container mit der eigenen Datenbank `marketdata`. In der [Entwicklung](../docs/development.md#lokaler-stack) gilt derselbe Login wie für Core (`stockify`). Beim Self-Hosting gilt die separate Rolle `marketdata`. Zugangsdaten und Dateipfade stehen in der [Stockify-Konfiguration](../docs/configuration.md#market-data). Das optionale lokale Archiv liegt im Volume `market_data_archive`. Core und Web benötigen den Dienst nicht und rufen ihn nicht automatisch auf.

## Eigenständiger Betrieb

Die folgenden Befehle laufen im Verzeichnis `market-data/`. Die dortige Compose-Datei startet den Go-Dienst mit einem eigenen PostgreSQL-Container. [config.yaml](config.yaml) und [instruments.csv](instruments.csv) sind sofort einsatzbereit. Kopiere bei der Ersteinrichtung nur die Vorlage für die Zugangsdaten.

```sh
cp .env.example .env
```

Trage in der lokalen `.env` getrennte Zugangsdaten ein.

| Variable | Verwendung |
| --- | --- |
| `POSTGRES_PASSWORD` | Passwort für die neue PostgreSQL-Datenbank. Wird beim Erstellen des Volumes gesetzt. |
| `MARKET_DATA_API_KEY` | Eigener Schlüssel für Lesezugriffe. Beispielsweise mit `openssl rand -hex 32` erzeugen. |
| `EODHD_API_TOKEN` | Anbieterschlüssel. Für Apple und Amazon in der Vorlage kann der öffentliche Testwert `demo` verwendet werden. |

```sh
docker compose up --build --wait
curl -fsS http://127.0.0.1:8081/health/ready
docker compose exec market-data market-data sync
```

Der letzte Befehl startet beide Abrufe sofort. Ohne ihn wartet der Dienst auf die geplanten Termine. Für den alleinigen Betrieb mit der EZB setze `providers.eodhd.enabled` auf `false`. Der EZB-Abruf braucht keinen Anbieterschlüssel.

Der Hostport ist mit `MARKET_DATA_PORT` einstellbar. Compose bindet die API lokal an 127.0.0.1. Der Container erwartet `server.port: 8080`. PostgreSQL hat keinen veröffentlichten Port. Die Volumes `database` und `archive` bleiben bei `docker compose down` erhalten.

**Bei einem Update** übernimm eigene Einstellungen aus dem früheren Ordner `config/` in die beiden Dateien im Projektverzeichnis. Die bisherige eingebettete Liste `instruments` funktioniert weiterhin. Für die CSV-Variante ersetze die Liste durch `instruments_file: instruments.csv`. Vorhandene Kurse bleiben bei der automatischen Datenbankmigration erhalten. Der Wechsel vom eigenständigen Stack zum Stockify-Profil verwendet eine andere Datenbank. Bei Bedarf übertrage die bisherige Historie per PostgreSQL-Dump.

## Instrumente und Zeitplanung

[config.yaml](config.yaml) enthält die Zeitpläne und Betriebsparameter. In [instruments.csv](instruments.csv) kannst du die mitgelieferten Notierungen und Unternehmensprofile für Apple und Amazon ergänzen oder ersetzen. Die bisherige Kurzform bleibt gültig.

```csv
isin,name,kind,symbol,exchange,currency,provider,provider_symbol
US0378331005,Apple Inc.,STOCK,AAPL,XNAS,USD,eodhd,AAPL.US
US0231351067,Amazon.com Inc.,STOCK,AMZN,XNAS,USD,eodhd,AMZN.US
```

Die CSV verwendet UTF-8 und Kommas. Setze Namen mit Komma in doppelte Anführungszeichen. Die Spalten dürfen in anderer Reihenfolge stehen. `exchange` ist der vierstellige MIC des Handelsplatzes. Prüfe, dass die Handelswährung und das Anbietersymbol zur Notierung passen. Die Datei wird relativ zur YAML-Datei geladen.

`kind` gibt den Wertpapiertyp für Stockify an. Erlaubt sind `STOCK`, `ETF`, `BOND_ETF`, `FUND`, `ETC` und `CRYPTO`. Bei fehlender Spalte oder leerem Wert gilt `STOCK`. Prüfe vor dem ersten Export insbesondere die Typen vorhandener Fonds und ETFs. Alle Notierungen derselben ISIN müssen in Name und Typ übereinstimmen.

### Optionale Stammdaten

Market Data übernimmt Profile aus der Konfiguration. Der Dienst fragt dafür keine externen Anbieter ab. Die Vorlage enthält die SEC-Kennungen von [Apple](https://www.sec.gov/Archives/edgar/data/320193/0000320193-26-000026-index.html) und [Amazon](https://www.sec.gov/Archives/edgar/data/1018724/0001018724-26-000004-index.html). Branchen, Sektoren und Beschreibungen sind editierbare Beispiele.

| CSV-Spalten | Bedeutung |
| --- | --- |
| `organization_name`, `sec_cik` | Name des Unternehmens und optionale SEC-Kennung. Der Dienst ergänzt führende Nullen auf zehn Stellen. Für Unternehmensangaben ist der Name erforderlich. |
| `organization_country_code`, `industry_name`, `organization_description`, `website` | Sitzland, Branche, Unternehmensbeschreibung und Webadresse. Die Website ist nur über die REST-API verfügbar. |
| `country_code`, `sector_code`, `description` | Land, Sektor und Beschreibung des Instruments. Verwende die Länder- und Sektorcodes des Zielkatalogs, z. B. `US` und `TECHNOLOGY`. |
| `benchmark`, `expense_ratio_pct`, `distribution`, `replication` | Nur für `FUND`, `ETF` und `BOND_ETF`. Die Kostenquote ist ein Prozentsatz wie `0.20` mit bis zu fünf Nachkommastellen. Als Ertragsverwendung gilt `ACCUMULATING` oder `DISTRIBUTING`. |

Bei mehreren Notierungen derselben ISIN genügt das vollständige Profil in einer Zeile. Lasse die Profilfelder der übrigen Zeilen leer oder trage dieselben Werte ein. Mehrere Aktienklassen können sich ein Unternehmen teilen. Wiederhole dafür den exakten `organization_name` bei jeder ISIN. Widersprüche bei Profilen oder SEC-Kennungen brechen den gesamten Abgleich ab.

Bei einer eingebetteten YAML-Liste stehen die Instrumentenfelder direkt am Eintrag und die Unternehmensfelder unter `organization`, etwa `organization: {name: "Apple Inc.", sec_cik: "0000320193", country_code: US}`. Verwende dort `description` für die Unternehmensbeschreibung.

### Abgleich und Zeitplanung

Beide Dateien sind versioniert und werden beim Build in das Image kopiert. Compose bindet die lokalen Dateien schreibgeschützt ein. Prüfe vor einem Commit oder der Weitergabe eines selbst gebauten Images, ob es private Instrumente enthält. Zugangsdaten gehören ausschließlich in die Umgebung.

Die Konfiguration wird beim Start und vor manuellen Kursabrufen abgeglichen. Fehlerhafte oder leere Dateien werden abgewiesen. Das Entfernen einzelner Zeilen deaktiviert die zugehörigen Abrufe, die Kurshistorie bleibt abrufbar. Zum bewussten Deaktivieren aller Notierungen ersetze `instruments_file` durch `instruments: []`. Ein vorhandenes Anbietersymbol darf keiner anderen Notierung zugewiesen werden.

Um nur die Stammdaten und Notierungen abzugleichen, genügt der folgende Befehl. Er braucht keinen EODHD-Schlüssel und lädt keine Kurse. Die vollständige Liste ist maßgeblich. Wenn du Profilfelder für eine ISIN leerst, entfernt der Dienst diese Angaben beim Abgleich. Eine bereits vergebene SEC-Kennung bleibt am Unternehmen erhalten.

```sh
docker compose exec market-data market-data sync --only catalog
```

Nach Änderungen an Zeitplänen oder falls der Container nach einem Dateiaustausch noch die alte Datei sieht, prüfe die Konfiguration und erstelle den Dienst neu.

```sh
docker compose run --rm --no-deps market-data validate-config
docker compose up -d --force-recreate market-data
```

| Abschnitt | Standard in der Vorlage | Bedeutung |
| --- | --- | --- |
| `sync.prices` | täglich 22:30 UTC | EODHD-Tageskurse aller aktiven Notierungen |
| `sync.fx` | Montag bis Freitag 16:15 UTC | EZB-Referenzkurse für USD, GBP und CHF |
| `initial_history_days` | 365 | Anfängliche Historie je neuer Reihe in Kalendertagen |
| `overlap_days` | 14 | Vorlauf ab dem letzten gespeicherten Datum, um Korrekturen zu übernehmen |
| `scheduler.timezone` | UTC | Zeitzone für die fünfstelligen Cron-Ausdrücke |

Beide Zeitpläne laufen bei gleicher Startminute nacheinander. Bei Ausfall eines Anbieters kann die andere Quelle weiterhin aktualisiert werden. Der nächste Lauf holt fehlende Tage ab dem zuletzt gespeicherten Datum nach. Es werden keine Kurse für fehlende Handelstage erfunden.

```sh
docker compose exec market-data market-data sync --only fx
docker compose exec market-data market-data sync --only prices
docker compose exec market-data market-data sync --symbol AAPL.US --from 2025-01-02 --to 2025-01-07
docker compose logs -f market-data
```

`sync --symbol` begrenzt nur den Kursabruf. Beim Abgleich gilt weiterhin die vollständige Instrumentenliste. `sync --only fx` lässt die Instrumente in der Datenbank unverändert. `sync.prices.enabled: false` schaltet den automatischen Zeitplan ab, manuelle Abrufe bleiben bei aktiviertem EODHD möglich. `sync.fx.enabled` aktiviert die EZB-Datenquelle.

EODHD-Anfragen umfassen bis zu 730 Kalendertage. Das Tageslimit gilt pro UTC-Tag, das Minutenlimit für die letzten 60 Sekunden. Wiederholungen zählen ebenfalls. Bei temporären Verbindungsfehlern gibt es bis zu drei EODHD-Versuche. Sperrzeiten bleiben über Neustarts erhalten. Bei knappen Kontingenten kommen länger nicht bearbeitete Reihen zuerst dran. Die EZB wird für die konfigurierten Währungen gemeinsam in Abschnitten von bis zu 366 Tagen abgefragt.

## Manueller Import in Stockify

```sh
docker compose exec market-data market-data export --output /tmp/market-data.zip
docker compose cp market-data:/tmp/market-data.zip ./market-data.zip
```

In Stockify unter **Einstellungen → Admin → Import & Export** das ZIP auswählen, die Vorschau prüfen und bestätigen. Der kombinierte Export enthält unter `stockify-data/` die folgenden Dateien.

| Datei | Inhalt |
| --- | --- |
| `instruments.csv` | Eine Zeile je ISIN mit Symbol, Name, Typ, Währung und optionalen Profilfeldern. Stockify kann damit neue Instrumente vor den Kursen anlegen. |
| `organizations.csv` | Ein Eintrag je zugehörigem Unternehmen, sofern vorhanden. |
| `exchanges.csv` | Die Handelsplätze der exportierten Kurse, sofern vorhanden. |
| `prices.csv` | Tageskurse mit Handelsplatz und Anbieterschlüssel, z. B. `XNAS` und `EODHD.AMZN.US`. Große Dateien werden in nummerierte Teile aufgeteilt. |
| `fx_rates.csv` | Wechselkurse in Euro je Fremdwährungseinheit |

Die Stammdaten stammen aus der Datenbank. Bei mehreren Notierungen liefert die zuerst gespeicherte passende aktive Notierung Symbol und Währung. Auch Kurse deaktivierter Notierungen behalten ihre Stammdaten. Ein vollständiger Export enthält zusätzlich aktive Instrumente ohne Kurse. Stockify erhält den Handelsplatz und das Anbietersymbol erst mit der zugehörigen Kurszeile. Der Import aktiviert keinen automatischen Abruf in Stockify.

Bei einem Zeitfilter enthält das ZIP nur die Instrumente und Unternehmen der ausgewählten Kurse. Für reine Profiländerungen exportiere ohne Zeitfilter, auch ohne `updatedSince`. Die Währungen müssen im Zielkatalog bekannt sein. Der separate Export `prices.zip` setzt bereits vorhandene Instrumente voraus.

**Kursrichtung**. Die EZB liefert Einheiten der Fremdwährung je Euro. Datenbank und JSON-API verwenden diese Originalrichtung mit expliziter Basis- und Zielwährung. Für Stockify wird beim CSV- und ZIP-Export der Kehrwert auf bis zu 18 Nachkommastellen gerundet. Bei einem Beispielkurs von 1,25 USD je EUR steht in `eur_per_unit` somit 0,8. Die Quelle ist `ECB`.

**Erneuter Import**. Hat Stockify eine ISIN bereits ohne Unternehmensprofil angelegt, kannst du das vollständige ZIP erneut importieren. Stockify ergänzt fehlende Profilangaben und behält vorhandene Einträge bei. Prüfe bei einem abweichenden Unternehmen zuerst die Zuordnung. Geänderte Kurse aktualisiert der Dienst in seiner eigenen Datenbank. Der CSV-/ZIP-Import in Stockify überspringt vorhandene Werte derselben Reihe am selben Tag.

| CLI-Optionen für `export` | Ausgabe |
| --- | --- |
| Ohne Optionen | `market-data.zip` mit Stammdaten, Tageskursen und Wechselkursen |
| `--dataset instruments --format csv` | `stockify-instruments.csv` |
| `--dataset organizations --format csv` | `stockify-organizations.csv` |
| `--dataset prices` | `prices.zip` nur mit Wertpapierkursen |
| `--format csv` | `prices.csv` |
| `--dataset fx --format csv` | `fx-rates.csv` |

`--from` und `--to` grenzen den Zeitraum inklusive beider Tage ein. Beim kombinierten Export wirkt `--isin` auf Instrumente, Unternehmen und Wertpapierkurse und `--currency` nur auf die Wechselkurse. Bei Docker über `--output` einen beschreibbaren Pfad wie `/tmp/market-data.zip` angeben. Die CLI schützt die geladene YAML- und Instrumentendatei vor Überschreiben. Der Stockify-Export und die Instrumentenliste für Market Data haben unterschiedliche Spalten.

## REST-API

Die [OpenAPI-Datei](openapi.yaml) verwendet `http://127.0.0.1:8081` als Serveradresse. Der Präfix `/api/v1` ist bereits in den API-Pfaden enthalten. Bei einem abweichenden `MARKET_DATA_PORT` passe den Port im API-Client an. Setze für diese Beispiele `MARKET_DATA_API_KEY` in der aufrufenden Shell auf denselben Wert wie in der Compose-Konfiguration.

```sh
api=http://127.0.0.1:8081/api/v1
curl -fsS -H "Authorization: Bearer $MARKET_DATA_API_KEY" "$api/organizations?isin=US0231351067"
curl -fsS -H "Authorization: Bearer $MARKET_DATA_API_KEY" "$api/listings?isin=US0378331005"
curl -fsS -H "Authorization: Bearer $MARKET_DATA_API_KEY" "$api/prices?isin=US0378331005&limit=10"
curl -fsS -H "Authorization: Bearer $MARKET_DATA_API_KEY" "$api/fx-rates?currency=USD&from=2025-01-02"
curl -fsS -H "Authorization: Bearer $MARKET_DATA_API_KEY" "$api/exports/market-data.zip" -o market-data.zip
```

| GET | Ergebnis |
| --- | --- |
| `/health/live`, `/health/ready` | Prozess bzw. Datenbank erreichbar, ohne Schlüssel |
| `/api/v1/instruments`, `/api/v1/instruments/{id}` | Instrumente und lokale IDs, inklusive optionalem Profil und Unternehmen |
| `/api/v1/organizations`, `/api/v1/organizations/{id}` | Unternehmen mit zugeordneten Instrumenten. Die Liste lässt sich über `isin` filtern. |
| `/api/v1/listings` | Notierungen mit Handelsplatz, Währung und `feeds` mit Anbieter, Symbol und Aktivierungsstatus |
| `/api/v1/listings/{id}/prices` | Tageskurse einer Notierung |
| `/api/v1/listings/{id}/prices/latest` | Jüngster passender Tageskurs |
| `/api/v1/prices` | Tageskurse aller passenden Notierungen |
| `/api/v1/fx-rates` | EZB-Referenzkurse in Originalrichtung |
| `/api/v1/exports/market-data.zip` | Gemeinsames Stockify-Archiv |
| `/api/v1/exports/instruments.csv`, `/api/v1/exports/organizations.csv` | Einzelne Stammdatentabellen im Stockify-Format |
| `/api/v1/exports/prices.csv`, `/api/v1/exports/prices.zip` | Nur Wertpapierkurse |
| `/api/v1/exports/fx-rates.csv` | Wechselkurse in EUR je Einheit |

Kursabfragen und Exporte akzeptieren inklusive Datumsgrenzen `from` und `to` im Format YYYY-MM-DD. `updatedSince` filtert inklusive nach dem Änderungszeitpunkt in RFC 3339. Die Listen der Tages- und Wechselkurse liefern standardmäßig 1.000, maximal 10.000 Zeilen je Anfrage. Für die nächste Seite `offset` erhöhen. Bei parallelen Änderungen können sich Seitengrenzen verschieben.

Dezimalwerte werden als Strings ohne Gleitkommarundung übertragen. Die Ausgabe unterscheidet fehlendes Volumen von null gehandelten Stücken. ZIP und CSV werden vor dem Download temporär erzeugt. Das Limit beträgt 512 MiB pro Download und 4 GiB entpackt. Bei HTTP 422 den Zeitraum verkleinern.

## Optionales Archiv

Mit `archive.enabled: true` wird pro Kursreihe und Kalenderjahr eine komprimierte CSV erzeugt, etwa `/data/archive/prices/EODHD.AAPL.US/2025.csv.gz`. Wechselkurse werden im Stockify-Format unter `/data/archive/fx/ECB/2025.csv.gz` abgelegt. Das lokale Archiv liegt in Compose im Volume `archive`. Für einen Hostordner den Mount durch `./archive:/data/archive` ersetzen und dem Containerbenutzer mit UID 10001 Schreibzugriff geben.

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

Zugangsdaten kommen über das AWS-SDK, etwa aus den AWS-Variablen in `.env`. Ein eigener `endpoint` aktiviert Pfadadressierung.

Bei der ersten Archivierung wird die bisherige Historie geschrieben. Danach werden nur geänderte Jahre neu erzeugt. Scheitert ein Upload, versucht der nächste Lauf es erneut. Mit `market-data archive` lässt sich das normalisierte Archiv neu aufbauen. `raw: true` speichert zusätzlich validierte Anbieterantworten als `.json.gz` für EODHD und `.csv.gz` für die EZB. Diese Originalantworten lassen sich aus normalisierten Kursen nicht wiederherstellen. Das Archiv ersetzt kein Datenbank-Backup.

## Entwicklung und Tests

Go 1.26.1 oder neuer und eine eigene PostgreSQL-Datenbank mit direkter Verbindung verwenden. Das Binary liest die Prozessumgebung. Die lokale `.env` wird von Docker Compose geladen. Beim direkten Aufruf `DATABASE_URL` (PostgreSQL-URL oder pgx-Verbindungsparameter) und benötigte Schlüssel in der Shell setzen.

```sh
go build -o market-data ./cmd/market-data
./market-data validate-config
./market-data serve
```

Der Standardpfad ist `config.yaml` im aktuellen Verzeichnis. Mit `--config` kannst du eine andere Datei wählen. Die Konfigurationsprüfung benötigt keine Datenbank und keine Anbieteraufrufe. `serve` und `sync` initialisieren die Datenbank mit den eingebetteten Migrationen. `sync_run` protokolliert Datenart, Status, Zeiten und Zahl der geänderten Zeilen. Unterbrochene Läufe werden beim nächsten Start gekennzeichnet.

```sh
go vet ./...
go test -race ./...
./scripts/test-docker.sh --check
./scripts/test-docker.sh
```

Mit `TEST_DATABASE_URL` auf eine **separate Testdatenbank** laufen zusätzlich die SQL-Integrationstests. Jeder Test erstellt ein eigenes Schema und entfernt es danach. Das Docker-Skript erstellt ein isoliertes Compose-Projekt mit PostgreSQL 17 und deaktivierten Anbieterabrufen. Es prüft die Migrationen, die Go-Tests und den ZIP-Download und entfernt anschließend nur sein eigenes Testprojekt. Mit `--check` wird ausschließlich die Compose-Konfiguration geprüft.

Anbieterreferenzen sind die [EODHD-Dokumentation](https://eodhd.com/financial-apis/api-for-historical-data-and-volumes) und die [EZB-Abfragebeispiele](https://data.ecb.europa.eu/help/api/data-examples).
