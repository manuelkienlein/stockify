# Market Data

Der eigenständige Go-Dienst speichert Kurse, [Aktiensplits](#aktiensplits-und-reverse-splits), Unternehmensprofile und Finanzberichte in einer eigenen PostgreSQL-Datenbank. Du kannst [eigene CSV-Dateien importieren](#csv-import-in-market-data) oder Daten von EODHD, SEC EDGAR und der EZB abrufen. Über die REST-API kannst du den Katalog verwalten, [Abrufe starten und überwachen](#synchronisierungen-starten-und-prüfen) und Daten lesen. Für den [Import in Stockify](#manueller-import-in-stockify) gibt es einen gemeinsamen ZIP-Export. Der Dienst benötigt weder eine Stockify-Installation noch Zugriff auf deren Datenbank.

[Stockify-Dokumentation](../docs/README.md) · [Datenfluss](../docs/architecture.md#woher-kommen-die-marktdaten) · [Konfiguration](../docs/configuration.md#market-data) · [OpenAPI](openapi.yaml)

## Wegweiser

| Aufgabe | Abschnitte |
| --- | --- |
| Die Begriffe kennenlernen | [Instrument, Listing und Feed am Beispiel](../docs/data-model.md#von-der-firma-zum-tageskurs) · [Beziehungen in PostgreSQL](docs/schema.md) |
| Einen Kurs finden oder eine Lücke erklären | [API-Rundgang mit Apple](docs/trace-a-price.md) · [Letzter Kurs je Feed mit SQL](docs/schema.md#vom-instrument-zum-letzten-kurs) |
| Dienst starten | [Mit Stockify](#betrieb-mit-stockify) · [Eigenständig](#eigenständiger-betrieb) · [Initialisierung](#einmalige-initialisierung) |
| Katalog aufbauen | [Instrumente](#instrumente-in-der-startdatei) · [Bitcoin und Ether](#bitcoin-und-ether) · [Stammdaten per API](#stammdaten-per-api-verwalten) |
| Dateien importieren und exportieren | [CSV-Formate](#dateiformate-und-korrekturen) · [Jahresbericht als Beispiel](#beispiel-für-einen-jahresbericht) · [ZIP für Stockify](#manueller-import-in-stockify) |
| Abrufe einrichten | [Zeitpläne](#zeitplanung) · [Intervall je Quelle](#abrufintervall-pro-kursquelle) · [Kontingent und Reihenfolge](#eodhd-kontingent) |
| Daten verstehen | [Splits und Kursänderungen](#aktiensplits-und-reverse-splits) · [Unternehmensprofile und Berichte](#unternehmensprofile-und-berichte) |
| Schnittstelle nutzen | [REST-API](#rest-api) · [Filter](#anbieter-und-kennungen) · [Seiteneinteilung](#seiteneinteilung) · [Aufträge](#synchronisierungen-starten-und-prüfen) |
| Betrieb und Entwicklung | [Status und Prometheus](#status-und-prometheus) · [Sicherung](../docs/backup.md#market-data-sichern) · [Release](#release-und-betrieb) · [Tests](#entwicklung-und-tests) |

**Arbeitsordner für die Beispiele.** Die kurzen Befehle mit `docker compose` verwenden den eigenständigen Stack in `market-data/`. Im gemeinsamen Stack führe sie im Hauptverzeichnis mit deinen Compose-Dateien und dem Profil `market-data` aus. Ein Beispiel für den lokalen Build ist `docker compose -f compose.yaml -f compose.dev.yaml --profile market-data logs market-data`.

## Betrieb mit Stockify

Das [Compose-Profil `market-data`](../docs/installation.md#market-data-aktivieren) startet den Dienst aus dem Stockify-Hauptverzeichnis. Es verwendet den vorhandenen PostgreSQL-Container mit der eigenen Datenbank `marketdata`. In der [Entwicklung](../docs/development.md#lokaler-stack) gilt derselbe Login wie für Core (`stockify`). Beim Self-Hosting gilt die separate Rolle `marketdata`. Zugangsdaten und Dateipfade stehen in der [Stockify-Konfiguration](../docs/configuration.md#market-data). Die [Anbindung von Core](../docs/installation.md#core-mit-market-data-verbinden) ist optional. Für die Synchronisation genügt Lesezugriff. Nur für die [globale Verwaltung](../docs/administration.md#dienst-verwalten) benötigt Core zusätzlich den Admin-Schlüssel.

## Eigenständiger Betrieb

Die folgenden Befehle laufen im Verzeichnis `market-data/`. Die dortige Compose-Datei startet den Go-Dienst mit einem eigenen PostgreSQL-Container. [config.yaml](config.yaml) und die [Startdaten](init/) sind sofort einsatzbereit. Kopiere bei der Ersteinrichtung nur die Vorlage für die Zugangsdaten.

```sh
cp -n .env.example .env
```

Erzeuge mit `openssl rand -hex 32` je einen eigenen Wert für `POSTGRES_PASSWORD` und `MARKET_DATA_API_KEY`. Für Schreibzugriffe über die API setze zusätzlich `MARKET_DATA_ADMIN_KEY`. Die Vorlage enthält den Testwert `EODHD_API_TOKEN=demo` für Apple und Amazon. [Alle Variablen im Vergleich mit dem Stockify-Profil](../docs/configuration.md#zugänge-und-dateien-des-go-dienstes)

Für den [reinen CSV-Betrieb](../docs/configuration.md#nur-csv-und-api) deaktiviere die Anbieter vor dem Start.

```sh
docker compose up --build --wait
curl -fsS http://127.0.0.1:8081/health
```

Bei `{"status":"ready"}` ist der Dienst mit seiner Datenbank verbunden.

Mit `docker compose exec market-data market-data sync` startest du die konfigurierten Abrufe sofort. Das kann Anbieterkontingent verbrauchen. Ohne diesen Aufruf wartet der Dienst auf die geplanten Termine. Für den alleinigen Betrieb mit der EZB setze `providers.eodhd.enabled` auf `false`. Der EZB-Abruf braucht keinen Anbieterschlüssel.

Der Hostport ist mit `MARKET_DATA_PORT` einstellbar. Compose bindet die API lokal an 127.0.0.1. Der Container erwartet `server.port: 8080`. Mit `MARKET_DATA_CONFIG_FILE` kannst du anstelle von `./config.yaml` eine andere Konfigurationsdatei einbinden. PostgreSQL hat keinen veröffentlichten Port. Das Volume `database` bleibt bei `docker compose down` erhalten.

## Einmalige Initialisierung

[001_initial.sql](internal/postgres/migrations/001_initial.sql) legt das Basisschema an. Nur beim Wechsel von der alten, vor Version 1 zusammengefassten Migrationsreihe benötigst du eine leere Market-Data-Datenbank. Bei einer bestehenden Datenbank mit diesem Basisschema spielen `serve` und `sync` ausstehende Migrationen automatisch ein. [Migration 002](internal/postgres/migrations/002_split_checks.sql) ergänzt den Zeitpunkt der letzten Split-Prüfung. [Migration 003](internal/postgres/migrations/003_instrument_identifiers.sql) ergänzt die optionalen Spalten `wkn` und `ticker`. Bestehende IDs und Kurse bleiben erhalten. Die neuen Felder sind bei vorhandenen Instrumenten zunächst leer.

**Upgrade auf Schema 004.** [Sichere die Datenbank](../docs/backup.md#market-data-sichern) vor dem Update. [Migration 004](internal/postgres/migrations/004_catalog_metadata.sql) übernimmt die bisher sichtbaren Profilwerte einmalig in freie Stammdatenfelder. Bestehende eigene Werte bleiben erhalten. Die separaten Anbieterprofile einschließlich abweichender Zweitwerte und ihrer Prüfzeiten sowie die Sichten `instrument_details` und `organization_details` entfallen. Eigene abhängige Views müssen vorher auf die Tabellen umgestellt werden. Nach dem Update schreibt ein Berichtsabruf keine Stammdaten mehr.

Beide Fassungen des Basisschemas 001 werden beim Upgrade unterstützt. Bei einem abgebrochenen Update mit `42P16` oder `42P07` folge der [Anleitung zum Neustart mit dem korrigierten Image](../docs/troubleshooting.md#market-data-startet-mit-einem-migrationsfehler).

Beim ersten `serve` oder `sync` importiert der Dienst die Startdaten aus dem Ordner `init/` neben der YAML-Datei in PostgreSQL. Die mitgelieferten Beispiele enthalten Apple, Amazon, Bitcoin und Ether sowie EUR, USD, GBP und CHF. Beide CSV-Dateien dürfen für einen leeren Start nur die Kopfzeile enthalten. EUR bleibt als Basis für EZB-Kurse vorhanden.

- [init/currencies.csv](init/currencies.csv) enthält `code,name,fx_enabled`. Bei `true` berücksichtigt die EZB-Synchronisierung die Fremdwährung. Bis zu 50 Fremdwährungen können gleichzeitig aktiv sein.
- [init/instruments.csv](init/instruments.csv) enthält Instrumente, Unternehmen und Notierungen. Zusätzliche Handelswährungen legt der Erstimport mit deaktiviertem EZB-Abruf an. Dasselbe gilt für neue Berichtswährungen beim Fundamentaldatenabruf.

Der Dienst speichert den erfolgreichen Import zusammen mit den Daten in einer Transaktion. Bei einem Fehler kannst du die Datei korrigieren und den Start wiederholen. Danach liest der Dienst für alle Abrufe die Datenbank. Änderungen an den CSV-Dateien wirken sich nur auf neue Installationen aus. Auch nach dem Löschen des letzten Instruments bleibt der Katalog leer.

Um die Datenbank ohne Kursabruf und ohne Anbieterschlüssel zu initialisieren, kannst du auch diesen Befehl verwenden. Bei einer bereits initialisierten Datenbank ändert er keine Stammdaten.

```sh
docker compose run --rm market-data sync --only catalog
```

Die Vorlagen werden versioniert und in das Image kopiert. Für persönliche Startdaten verwende einen separaten, von Git ausgeschlossenen Ordner und setze `MARKET_DATA_INIT_DIR` in der jeweiligen `.env`. Compose bindet diesen Ordner schreibgeschützt unter `/app/init` ein.

### Bitcoin und Ether

Die [Startdatei](init/instruments.csv) enthält Bitcoin und Ether mit aktiven EODHD-Kursquellen. Market Data ruft beide beim nächsten planmäßigen Kurslauf ab. Der Standardzeitplan läuft täglich um 22:30 Uhr UTC, auch am Wochenende. Dafür müssen EODHD und der Kurszeitplan aktiviert sein. Die Abrufe benötigen ein passendes API-Token und verbrauchen EODHD-Credits.

Bei einer **bestehenden Installation** prüfe zuerst mit `GET /api/listings?assetCode=BTC` und `GET /api/listings?assetCode=ETH`, welche Notierungen bereits vorhanden sind. Fehlende Coins kannst du über den [CSV-Import](#csv-import-in-market-data) ergänzen. Speichere dafür die Kopfzeile und die benötigten Zeilen als `coins.csv`. Die ISIN bleibt bei nativen Coins leer. Der Typ `CRYPTO` und das Kürzel in `symbol` kennzeichnen das Instrument.

```csv
isin,name,kind,symbol,exchange,currency,provider,provider_symbol,price_interval
,Bitcoin,CRYPTO,BTC,XOFF,USD,eodhd,BTC-USD.CC,DAILY
,Ether,CRYPTO,ETH,XOFF,USD,eodhd,ETH-USD.CC,DAILY
```

Prüfe die Vorschau aus dem Stockify-Projektverzeichnis und starte anschließend denselben Befehl ohne `--preview`.

```sh
docker compose -f compose.yaml -f compose.dev.yaml --profile market-data exec -T market-data market-data import --dataset instruments --input - --preview < coins.csv
```

Der Import lässt vorhandene Aktivierungen unverändert. Eine deaktivierte Zuordnung kannst du mit `PUT /api/listings/{id}/feeds/eodhd/BTC-USD.CC` und `{"interval":"DAILY"}` aktivieren. Verwende für Ether `ETH-USD.CC`. Mit `GET /api/prices?assetCode=BTC` kannst du die gespeicherten Werte prüfen.

In Stockify übernimmst du unter **Datenabrufe → Market Data** die ausgewählten Instrumente und verfügbaren Anbieterkurse. Der Einzelabruf im verbundenen Core liest standardmäßig gespeicherte Anbieterdaten aus Market Data und startet dort keinen Anbieterauftrag. Bei **EODHD direkt** oder **SEC EDGAR direkt** verwendet Core seine eigenen Anbieterzugänge. Für manuell importierte Werte verwende den [ZIP-Import mit Vorschau](#manueller-import-in-stockify). Automatische Abgleiche überspringen manuelle Kurse, Wechselkurse und Berichte. Manuelle Splits werden übernommen.

### Instrumente in der Startdatei

Für eine Notierung reichen `isin,symbol,exchange,currency`. Die beiden Spalten `provider,provider_symbol` sind optional. Trage beide Werte ein, wenn der Dienst Kurse abrufen soll. Mit `price_interval=DISABLED` kannst du die Zuordnung für eine neue Kursquelle hinterlegen und den Abruf vorerst deaktivieren. Ohne explizites Intervall gilt für neue Kursquellen `sync.prices.default_interval` aus der [Konfiguration](config.yaml). Für ein Instrument ohne Notierung kannst du `symbol,exchange,currency` gemeinsam weglassen oder leer lassen. Für eine Aktie mit SEC-Zuordnung genügt etwa `isin,name,organization_name,sec_cik`. Bis zum ersten erfolgreichen Profilabruf dient das Symbol als Name. Wenn du keinen Namen vorgibst, lade das Profil am besten vor dem ersten Stockify-Import. Stockify behält einen bereits vergebenen Instrumentennamen bei.

```csv
isin,symbol,exchange,currency,provider,provider_symbol
US0378331005,AAPL,XNAS,USD,eodhd,AAPL.US
US0231351067,AMZN,XNAS,USD,eodhd,AMZN.US
```

Die CSV verwendet UTF-8 und Kommas. Setze Namen mit Komma in doppelte Anführungszeichen. Die Spalten dürfen in anderer Reihenfolge stehen. `exchange` ist der vierstellige MIC des Handelsplatzes. Prüfe, dass die Handelswährung und das Anbietersymbol zur Notierung passen.

`kind` gibt den Wertpapiertyp für Stockify an. Erlaubt sind `STOCK`, `ETF`, `BOND_ETF`, `FUND`, `ETC` und `CRYPTO`. Bei fehlender Spalte oder leerem Wert gilt `STOCK`. Prüfe vor dem ersten Export insbesondere die Typen vorhandener Fonds und ETFs. Alle Notierungen derselben ISIN müssen in Name und Typ übereinstimmen.

### Abrufintervall pro Kursquelle

Die optionale CSV-Spalte `price_interval` gilt für die Initialisierung und den Import von Instrumenten. Ohne Angabe verwendet der CSV-Import bei neuen Zuordnungen `sync.prices.default_interval` (Standard `DAILY`). Ein erneuter Import lässt die gespeicherte Zuordnung unverändert.

| Wert | Abruf |
| --- | --- |
| `DAILY` | Ab dem nächsten UTC-Kalendertag nach einem erfolgreichen Abruf |
| `WEEKLY` | Nach sieben Kalendertagen |
| `MONTHLY` | Nach einem Kalendermonat |
| `MANUAL` | Nur gezielt mit `symbol` bzw. `--symbol` |
| `DISABLED` | Kein Abruf, auch bei Angabe des Symbols |

Der Zeitplan startet den Kurslauf. Er prüft für jede Quelle, ob sie fällig ist. Ein manueller Sammellauf über CLI oder API überspringt die Fälligkeitsprüfung und berücksichtigt alle aktiven Quellen außer `MANUAL`. Ein historischer Abruf mit `to` verschiebt die nächste Fälligkeit nicht. Bei einem Fehler bleibt die Quelle für einen erneuten Versuch fällig.

Mit `PUT /api/listings/{id}/feeds/eodhd/BTC-USD.CC` und `{"interval":"WEEKLY"}` änderst du das Intervall einer Quelle. Beim Ersetzen über die API ist `interval` erforderlich. Mit `DISABLED` pausierst du die Quelle, mit `MANUAL` beschränkst du sie auf manuelle Abrufe. Bei Kryptowährungen müssen Asset und Währung im EODHD-Paar zur Notierung passen. Für BTC in USD ist das `BTC-USD.CC`.

### Optionale Stammdaten

Die CSV befüllt die Stammdaten in `instrument` und `organization`. Ein [manueller Stammdatenabruf](#stammdaten-einmalig-ergänzen) kann Lücken in diesen Tabellen füllen. Änderungen in der Datenbank wirken sich auf API und Exporte aus. Die CSV bleibt unverändert.

| CSV-Spalten | Bedeutung |
| --- | --- |
| `wkn` | Eindeutige Wertpapierkennnummer zu einer ISIN. Sechs Großbuchstaben oder Ziffern, einschließlich führender Nullen. |
| `ticker` | Bevorzugtes Kürzel des Instruments, etwa `AAPL`. Das Kürzel eines konkreten Handelsplatzes steht in `symbol`. |
| `organization_name`, `sec_cik` | Name des Unternehmens und optionale SEC-Kennung. Der Dienst ergänzt führende Nullen auf zehn Stellen. Für Unternehmensangaben ist der Name erforderlich. |
| `organization_country_code`, `industry_name`, `organization_description`, `website` | Sitzland, Branche, Unternehmensbeschreibung und Webadresse. Die Website ist nur über die REST-API verfügbar. |
| `country_code`, `sector_code`, `description` | Land, Sektor und Beschreibung des Instruments. Verwende die Länder- und Sektorcodes des Zielkatalogs, z. B. `US` und `TECHNOLOGY`. |
| `benchmark`, `expense_ratio_pct`, `distribution`, `replication` | Nur für `FUND`, `ETF` und `BOND_ETF`. Die Kostenquote ist ein Prozentsatz wie `0.20` mit bis zu fünf Nachkommastellen. Als Ertragsverwendung gilt `ACCUMULATING` oder `DISTRIBUTING`. |

Bei mehreren Notierungen derselben ISIN genügt das vollständige Profil in einer Zeile. Lasse die Profilfelder der übrigen Zeilen leer oder trage dieselben Werte ein. Mehrere Aktienklassen können sich ein Unternehmen teilen. Wiederhole dafür den exakten `organization_name` bei jeder ISIN. Widersprüche bei Profilen oder SEC-Kennungen brechen den Erstimport ab.

Bei einem bestehenden Katalog kannst du die Kennungen gezielt über den Datensatz `instruments` nachtragen. Das folgende Beispiel ergänzt die WKN für [Apple](https://live.deutsche-boerse.com/aktie/apple-inc) und [Amazon](https://www.boerse-stuttgart.de/de-de/produkte/aktien/stuttgart/906866-amazon-com-inc/). Der Import füllt Lücken. Eine abweichende vorhandene WKN oder ein abweichender Ticker führt zu `409`. Verwende zum Ändern den vollständigen `PUT`-Aufruf.

```csv
isin,name,wkn,ticker
US0378331005,Apple Inc.,865985,AAPL
US0231351067,Amazon.com Inc.,906866,AMZN
```

Der [Export für Stockify Core](#manueller-import-in-stockify) behält sein Austauschformat. WKN und Instrumentticker sind in Market Data über die JSON-API verfügbar. Core bekommt weiterhin das Symbol der ausgewählten Notierung.

## CSV-Import in Market Data

Für eigene Berichte brauchst du keinen Fundamentaldatentarif. Mit [fünf ENV-Schaltern](../docs/configuration.md#nur-csv-und-api) kannst du die automatischen Anbieterabrufe abschalten. Starte den Dienst mit `docker compose up -d --build --wait`. Alternativ genügt für die CLI einmalig `docker compose run --rm market-data sync --only catalog`, um Datenbank und Startdaten einzurichten.

### Beispiel für einen Jahresbericht

Speichere die folgenden **fiktiven Testwerte** in einer lokalen `reports.csv`. Die ISIN gehört zur mitgelieferten Amazon-Aktie. Bei einem eigenen Katalog ersetze sie durch die ISIN einer vorhandenen Aktie.

```csv
isin,fiscal_year,fiscal_period,period_end,currency,revenue,net_income,eps
US0231351067,2025,FY,2025-12-31,USD,1000000,75000,1.25
```

Prüfe zuerst die Vorschau. Die CLI liest die Datei vom Host über die Standardeingabe. Bei gestopptem Dienst kannst du `docker compose exec -T market-data market-data` durch `docker compose run --rm -T market-data` ersetzen.

```sh
docker compose exec -T market-data market-data import --dataset reports --input - --preview < reports.csv
```

Bei einem neuen Bericht lautet das Ergebnis `{"dataset":"reports","rows":1,"changes":1,"preview":true}`. Der Dienst prüft auch die Datenbankregeln und rollt die Transaktion zurück. Zum Speichern sende dieselbe Datei ohne `--preview`.

```sh
docker compose exec -T market-data market-data import --dataset reports --input - < reports.csv
```

Bei direktem Dateizugriff erkennt `market-data import --input reports.csv` den Datensatz am Dateinamen. Bei `--input -` ist `--dataset` erforderlich. Die CLI braucht Datenbankzugriff, aber keinen API-Schlüssel.

Alternativ kannst du die Datei mit dem Admin-Schlüssel als `text/csv` direkt an die REST-API senden. Setze dazu `MARKET_DATA_ADMIN_KEY` auch in deiner Shell. Entferne nach erfolgreicher Vorschau `?preview=true` zum Speichern.

```sh
api=http://127.0.0.1:8081/api
curl -sS --fail-with-body -H "Authorization: Bearer $MARKET_DATA_ADMIN_KEY" \
  -H 'Content-Type: text/csv' --data-binary @reports.csv "$api/imports/reports?preview=true"
```

### Dateiformate und Korrekturen

Pro Aufruf akzeptieren `import --dataset` und `POST /api/imports/{dataset}` eine UTF-8-Datei mit Kopfzeile, Komma als Trennzeichen, Dezimalpunkt und Datumsangaben im Format `YYYY-MM-DD`. Das Limit liegt bei 16 MiB und 50.000 Datensätzen. Lasse unbekannte Zahlenfelder leer. Ein Fehler verwirft die gesamte Datei. Bei mehreren Dateien importiere erst den Katalog und danach die zugehörigen Beobachtungen.

| Datensatz | Erforderliche Spalten | Ergänzungen und Regeln |
| --- | --- | --- |
| `currencies` | `code,name,fx_enabled` in dieser Reihenfolge | Wie [currencies.csv](init/currencies.csv). Bei bestehenden Währungen bleibt die Aktivierung unverändert. |
| `organizations` | `organization_name` | Optional `sec_cik,country_code,industry_name,description,website`. Der Name ordnet das Unternehmen zu. |
| `instruments` | `isin` | Wie [instruments.csv](init/instruments.csv). Für eine Notierung ergänze `symbol,exchange,currency` gemeinsam. Details unter [Instrumente in der Startdatei](#instrumente-in-der-startdatei). |
| `prices` | `quote_date,currency,close_price` und `isin` oder `asset_code` | Genau eine vorhandene Notierung muss passen. Ergänze bei Bedarf `venue` und `listing_symbol` (ersatzweise `symbol`). Optional sind `volume`, `adjusted_close` sowie gemeinsam `open_price,high_price,low_price`. |
| `splits` | `isin,ex_date,new_units,old_units` | Vorhandenes Wertpapier. Neue Anteile pro bisherige Anteile, optional `source=MANUAL`. [Beispiel und Regeln](#aktiensplits-und-reverse-splits) |
| `reports` | `isin,fiscal_year,fiscal_period,period_end,currency` | Vorhandene Aktie, `FY` oder `Q1` bis `Q4` und mindestens eine Kennzahl aus `revenue,operating_income,net_income,total_assets,free_cash_flow,eps`. Optional `period_start,published_on`. |
| `fx_rates` | `base_currency,quote_currency,rate_date,rate` | Positiver Betrag in Zielwährung je Basiseinheit, etwa `CHF,USD,2025-01-03,1.10`. Fehlende Währungen legt der Import an. |

- `rows` zählt Eingabezeilen ohne Kopfzeile. Bei Instrumenten umfasst `changes` auch angelegte oder ergänzte Unternehmen, Währungen, Notierungen und Kursquellen. Ein identischer erneuter Import ergibt `changes: 0`.
- Stammdatenimporte ergänzen Lücken. Ändere bereits belegte Felder über die [Katalog-API](#stammdaten-per-api-verwalten). Widersprüche etwa bei der CIK oder einer aktiven Anbieterzuordnung führen zu einem Konflikt.
- Verwende bei einer Korrektur dieselbe Richtung. Für dieselbe Quelle und denselben Tag ist nur eine Richtung je Währungspaar zulässig.
- Für Kurse, Wechselkurse und Berichte muss die optionale Spalte `source` leer sein oder `MANUAL` enthalten. Anbieterwerte bleiben separat erhalten. Korrekturen ersetzen den ganzen manuellen Datensatz für dieselbe Notierung und denselben Tag, dieselbe Währung und denselben Tag oder dieselbe Aktie, Geschäftsjahr, Periode und Berichtswährung. Gib bei einer Korrektur alle weiterhin gewünschten Kennzahlen erneut an.
- Die API meldet fehlerhafte CSV-Daten mit `400`, Zuordnungs- und Sperrkonflikte mit `409`, zu große Dateien mit `413` und einen falschen Medientyp mit `415`. Der [Stockify-Export](#manueller-import-in-stockify) hat zum Teil andere Spalten. Lade hier jeweils eine Eingabedatei im oben beschriebenen Format hoch.

## Aktiensplits und Reverse Splits

Mit `sync.prices.splits: true` lädt Market Data die [Split-Historie von EODHD](https://eodhd.com/financial-apis/api-splits-dividends) bis heute beim ersten Abruf und danach standardmäßig alle sieben Kalendertage. Das Intervall gilt je ISIN und beginnt mit der letzten erfolgreichen Prüfung, auch bei leerer Antwort. Mehrere Notierungen teilen sich die Anfrage. Bei monatlichen Kursen kann der tägliche Kurslauf die Splits separat prüfen, ohne Kurse abzurufen. Krypto-Feeds lösen keine Splitprüfung aus.

Weicht ein neuer unbereinigter Schlusskurs um **mindestens 30 %** vom vorherigen Schlusskurs ab, prüft Market Data die Historie vorzeitig. Ein Kurssprung allein erzeugt keinen Split. Reicht das Kontingent für die Prüfung nicht aus, bleibt sie fällig. Bereits geprüfte Handelstage in der Überlappung lösen keine erneute Prüfung aus.

Pro tatsächlich ausgeführter Splitanfrage fällt **eine zusätzliche API-Einheit** an. Mit `MARKET_DATA_SYNC_PRICES_SPLIT_INTERVAL_DAYS` kannst du das Intervall auf 1 bis 365 Tage setzen. Mit `MARKET_DATA_SYNC_PRICES_SPLITS=false` schaltest du die Anbieterabfrage für Splits ab. Der CSV-Import bleibt verfügbar.

Beispiel für eine `splits.csv` mit einem Split und einem Reverse Split für ein fiktives Wertpapier. Ersetze die ISIN durch eine vorhandene und verwende die tatsächlichen Ex-Tage und Verhältnisse.

```csv
isin,ex_date,new_units,old_units
DE0000000001,2024-06-03,10,1
DE0000000001,2025-03-10,1,5
```

```sh
docker compose exec -T market-data market-data import --dataset splits --input - --preview < splits.csv
docker compose exec -T market-data market-data import --dataset splits --input - < splits.csv
```

Eine Datei darf pro ISIN und Ex-Tag nur eine Zeile enthalten. Market Data kürzt Verhältnisse exakt. Ein erneuter Import desselben Verhältnisses ändert nichts. Ein widersprüchliches Verhältnis stoppt die gesamte Datei. Alle Notierungen verwenden denselben Split.

| Kursfeld in der API | Verwendung |
| --- | --- |
| `close` | Unbereinigter Schlusskurs für den jeweiligen Handelstag und die Depotbewertung |
| `splitAdjustedClose` | Schlusskurs multipliziert mit den Verhältnissen alt/neu aller nachfolgenden Splits bis heute. Der Kurs am Ex-Tag selbst berücksichtigt den betreffenden Split bereits. |
| `adjustedClose` | Optionaler Anbieterwert, bei EODHD für Splits und Dividenden bereinigt |

Die CSV-Dateien behalten die ursprünglichen Kurse. Übernimm `splits.csv` zusammen mit den Kursen, um die Bereinigung in Core zu berechnen. Der automatische Abgleich übernimmt EODHD-Splits und manuell in Market Data erfasste Splits. Core [berechnet die Bestände](../docs/usage.md#aktiensplits-und-reverse-splits) automatisch und berücksichtigt vorhandene Brokerbuchungen genau einmal.

JSON-Kurse enthalten zwei UTC-Zeitstempel. `sourceUpdatedAt` ist der Änderungszeitpunkt des Rohkurses. Core vergleicht ihn beim Einzelabruf mit derselben Revision wie `source_updated_at` aus dem gemeinsamen ZIP. `updatedAt` berücksichtigt zusätzlich Änderungen an `splitAdjustedClose`. Wenn ein Split vorab eingetragen wurde, liefert `updatedSince` die betroffenen Kurse ab 00:00 UTC am Ex-Tag erneut. Bei einem nachgetragenen Split zählt der Zeitpunkt der Speicherung. Der Ex-Tag selbst und spätere Kurse bleiben von diesem Split unberührt. Für CSV und ZIP gilt weiterhin der Änderungszeitpunkt des Rohkurses. Ein reines Split-Update erscheint im gemeinsamen ZIP als Ereignis ohne erneute Übertragung der gesamten Kurshistorie.

Neue Splits und Änderungen bereits gespeicherter bereinigter Kurse im Überlappungszeitraum lösen einen erneuten Abruf älterer EODHD-Kurse aus. Jede Notierung holt die betroffenen Daten bei ihrem nächsten regulären Lauf in Schritten von bis zu 730 Tagen nach. Bereits geladene Zeiträume des aktuellen Laufs werden ausgespart. Ein Auftrag mit explizitem `--to` verschiebt die Nachlieferung auf den nächsten regulären Lauf. Zusätzliche Anfragen zählen zum Kontingent. Der Dienst speichert den Fortschritt je Kursquelle. Fehlen in einer Nachlieferung bereits bekannte Handelstage, bleibt der Abschnitt zum erneuten Abruf vorgemerkt. Bis zum Abschluss können ältere Anbieterwerte noch den vorherigen Stand zeigen.

## Zeitplanung

Die Zeitpläne stehen in [config.yaml](config.yaml). Viper bevorzugt nicht leere Umgebungsvariablen vor YAML-Werten und verwendet für fehlende Einträge die eingebauten Standardwerte. Die Namen der [ENV-Überschreibungen](../docs/configuration.md#einstellungen-in-market-data-überschreiben) sind in beiden Compose-Varianten gleich.

Das folgende Beispiel in der jeweiligen `.env` verschiebt den Kursabruf auf 21:15 Uhr von Montag bis Freitag in der Berliner Zeitzone. Die Zeitzone gilt für alle drei Zeitpläne in Market Data.

```dotenv
MARKET_DATA_SCHEDULER_TIMEZONE=Europe/Berlin
MARKET_DATA_SYNC_PRICES_CRON="15 21 * * 1-5"
```

`validate-config` prüft die aufgelösten Einstellungen und beide Startdateien ohne Datenbankzugriff. Der zweite Befehl übernimmt die Änderungen bei laufender Datenbank.

```sh
docker compose run --rm --no-deps market-data validate-config
docker compose up -d --force-recreate --no-deps --wait market-data
```

| Abschnitt | Standard in der Vorlage | Bedeutung |
| --- | --- | --- |
| `sync.prices` | täglich 22:30 UTC | Tageskurse der fälligen EODHD-Kursquellen |
| `sync.prices.splits` | aktiviert | [Split-Historie](#aktiensplits-und-reverse-splits) im Kursauftrag |
| `sync.prices.split_interval_days` | 7 | Abstand zwischen regulären Split-Prüfungen je ISIN |
| `sync.fundamentals` | deaktiviert, Sonntag 05:00 UTC | Finanzberichte für Aktien |
| `sync.metadata` | deaktiviert, erster Tag jedes Monats 03:00 UTC | Fehlende Stammdaten für Aktien aus EODHD ergänzen |
| `sync.fx` | Montag bis Freitag 16:15 UTC | EZB-Referenzkurse für USD, GBP und CHF |
| `initial_history_days` | 365 | Anfängliche Historie je neuer Reihe in Kalendertagen |
| `overlap_days` | 14 | Vorlauf ab dem letzten gespeicherten Datum, um Korrekturen zu übernehmen |
| `scheduler.timezone` | UTC | Zeitzone für die fünfstelligen Cron-Ausdrücke |
| `scheduler.catch_up_on_startup` | `true` | Beim Start je aktivem Zeitplan den jüngsten verpassten Termin nachholen |
| `scheduler.catch_up_max_age` | `24h` | Höchstalter eines Termins beim Nachholen und beim Warten auf eine Sperre, von `1m` bis `168h` |

**Neustart während eines Termins.** Ist der Dienst von 22:25 bis 22:35 Uhr offline, startet er den verpassten Kurslauf von 22:30 Uhr beim Hochfahren. Nach längerer Downtime reicht ein Lauf je Zeitplan. Bei der ersten Aktivierung, nach einer Änderung von Cron-Ausdruck, Zeitzone oder Stammdatenmodus und beim ersten Start nach Migration 005 beginnt die Erfassung mit dem aktuellen Zeitpunkt. Der Dienst startet dann keine rückwirkenden Abrufe.

Hat ein anderer Auftrag die Sperre, versucht der Zeitplan alle fünf Sekunden erneut, den Auftrag anzulegen. Der nächste reguläre Termin oder das Höchstalter beendet das Warten. Ein bereits gestarteter Auftrag zählt auch bei Abbruch, Teilabschluss oder ausgeschöpftem Budget als bearbeitet. Ein Nachholauftrag verbraucht das reguläre Anbieterkontingent. Mit `MARKET_DATA_SCHEDULER_CATCH_UP_ON_STARTUP=false` schaltest du das Nachholen beim Start aus.

Bei gleicher Startminute können unabhängige Aufgaben [parallel laufen](#synchronisierungen-starten-und-prüfen). Ein einzelner CLI-Aufruf von `sync` arbeitet seine Aufgaben nacheinander ab. Der nächste Lauf holt fehlende Tage ab dem zuletzt gespeicherten Datum nach. Es werden keine Kurse für fehlende Handelstage erfunden.

```sh
docker compose exec market-data market-data sync --only fx
docker compose exec market-data market-data sync --only prices
docker compose exec market-data market-data sync --symbol AAPL.US --from 2025-01-02 --to 2025-01-07
docker compose logs -f market-data
```

`sync --symbol` begrenzt nur den Kursabruf. `sync --only fx` lässt die Instrumente in der Datenbank unverändert. `sync.prices.enabled: false` schaltet den automatischen Zeitplan ab, manuelle Abrufe bleiben bei aktiviertem EODHD möglich. `sync.fx.enabled` aktiviert die EZB-Datenquelle.

EODHD-Kursanfragen umfassen bis zu 730 Kalendertage. Das Tageslimit gilt pro UTC-Tag, das Minutenlimit für die letzten 60 Sekunden. Wiederholungen zählen ebenfalls. Bei temporären Verbindungsfehlern gibt es bis zu drei EODHD-Versuche. Sperrzeiten bleiben über Neustarts erhalten. Die EZB wird für die konfigurierten Währungen gemeinsam in Abschnitten von bis zu 366 Tagen abgefragt.

### EODHD-Kontingent

**Reihenfolge bei knappem Budget.** Der Kurslauf berücksichtigt die [Abrufintervalle](#abrufintervall-pro-kursquelle) der Quellen. Unter den fälligen Quellen kommen noch nie abgefragte Reihen ohne Kurse zuerst. Dann zählt der spätere Tag aus dem jüngsten Kurs und dem letzten Abrufversuch. Bei Gleichstand haben ältere oder fehlende Kurse Vorrang, danach der frühere Versuch und zuletzt die Quellen-ID. Damit blockieren auch Feiertage, leere Antworten und fehlerhafte Symbole die übrigen Quellen nicht. Eine Ablehnung vor dem Abruf wegen des Tageslimits erhält den Platz in der Warteschlange.

Wenn eine Splitprüfung die letzte verfügbare Einheit verbraucht hat, kommt der Kurs beim nächsten Versuch vor einer erneut fälligen Splitprüfung an die Reihe. Bei einer einzigen täglichen Einheit und täglicher Splitprüfung wechseln sich beide ab. Wurde nach dem Kursabruf eine historische Korrektur wegen des Kontingents zurückgestellt, kann der nächste reguläre Lauf zuerst ein Korrekturfenster bearbeiten.

**Lange manuelle Importe.** Bei explizitem `--from` beginnt ein erneut gestarteter Auftrag wieder am angegebenen Datum. Teile große Nachimporte bei knappem Budget in abgeschlossene Zeiträume mit `--from` und `--to` auf. Prüfe vor dem nächsten Abschnitt den Jobstatus. Für 30 Jahre brauchst du pro Feed rund 16 Kursanfragen zuzüglich möglicher Splitabfragen und Wiederholungen.

Bei 60 täglich fälligen Aktien mit je einer Notierung und 20 Einheiten pro Tag dauert eine reine Kursrunde drei Tage. Fallen für alle 60 zusätzlich erstmalige Split-Prüfungen an, sind es bei jeweils einem Kurs- und Splitabruf 120 Einheiten, also sechs Tagesbudgets. Weitere Notierungen, Kryptowährungen, Wiederholungen und Nachlieferungen benötigen ebenfalls Einheiten.

`providers.eodhd.daily_limit` begrenzt den Verbrauch in der jeweiligen Datenbank. Die Vorlage lässt das Limit bei 20 Einheiten. Passe es an dein tatsächliches Kontingent an. Mit `providers.eodhd.reserve` kannst du einen Teil freihalten. Beim Überschreiten von 80 % und 95 % des nutzbaren Budgets schreibt der Dienst eine Warnung. Bei HTTP 401 oder 403 startet der laufende Auftrag keine weiteren Instrumente. Bereits laufende Anfragen können noch enden.

Mit `providers.eodhd.check_usage: true` fragt der Dienst vor einem Kursauftrag zusätzlich den Verbrauch über `/api/user` ab. Er übernimmt für den aktuellen UTC-Tag den höheren Verbrauch und das niedrigere Tageslimit. Ein fehlgeschlagener Abgleich stoppt diesen Auftrag vor dem Kursabruf. Die Option ist standardmäßig ausgeschaltet. Unabhängige Datenbanken koordinieren keine Reservierungen untereinander.

## Unternehmensprofile und Berichte

### Stammdaten einmalig ergänzen

Der Erstimport und ein normaler `sync` lassen die Stammdaten unverändert. Du kannst `metadata` für Aktien jederzeit manuell starten oder einen eigenen Zeitplan aktivieren. Die Vorlage enthält diese Einstellungen.

```yaml
sync:
  metadata:
    enabled: false
    cron: "0 3 1 * *"
    providers: [eodhd]
    mode: fill_missing
```

Mit `MARKET_DATA_SYNC_METADATA_ENABLED=true` startet der Dienst den Auftrag am ersten Tag jedes Monats um 03:00 Uhr in `scheduler.timezone` (Standard UTC). Bei `[eodhd, sec]` starten zwei Aufträge ohne feste Reihenfolge. Wenn du eine bestimmte Quelle bevorzugst, wähle nur diese aus. Der konfigurierte Modus gilt nur für den Zeitplan. Manuelle Aufträge verwenden ohne explizite Angabe immer `fill_missing`.

Bei `fill_missing` überspringt der Dienst eine Aktie vor dem Abruf, wenn Name und Land der Aktie, Unternehmen, Unternehmensland und Branche sowie für US-ISINs die CIK vorhanden sind. Für EODHD müssen zusätzlich Sektor, Unternehmensbeschreibung und Website vorliegen. Liefert der Anbieter einzelne Angaben nicht, kann ein späterer Lauf erneut Einheiten verbrauchen. Bei `overwrite` fragt der Dienst auch vollständige Aktien ab.

Bei einer schlanken Startdatei genügt für EODHD beispielsweise diese Zeile mit aktiver Kursquelle.

```csv
isin,symbol,exchange,currency,provider,provider_symbol
US0231351067,AMZN,XNAS,USD,eodhd,AMZN.US
```

Der folgende Aufruf ergänzt fehlende Felder für eine Aktie. Ohne `--isin` oder `--symbol` verarbeitet der Auftrag alle geeigneten Aktien. Ein erneuter Abruf kann auch bei unveränderten Daten Einheiten verbrauchen.

```sh
docker compose exec market-data market-data sync --only metadata --provider eodhd --isin US0231351067
```

Alternativ kannst du denselben Auftrag mit dem Admin-Schlüssel starten.

```sh
curl -fsS -H "Authorization: Bearer $MARKET_DATA_ADMIN_KEY" \
  --json '{"dataset":"metadata","provider":"eodhd","isin":"US0231351067","mode":"fill_missing"}' \
  http://127.0.0.1:8081/api/sync-jobs
```

| Modus | Wirkung |
| --- | --- |
| `fill_missing` (Standard) | Ergänzt leere Felder. Bereits gespeicherte Werte bleiben erhalten, unabhängig von ihrer Herkunft. |
| `overwrite` | Ersetzt auch manuell gepflegte Angaben durch nichtleere Anbieterwerte. Verwende dafür ausdrücklich `--mode overwrite` oder `"mode":"overwrite"`. |

Der Auftrag kann Name, Land und Sektor der Aktie sowie Unternehmensname, Land, Branche, Beschreibung und Website ergänzen. Ein Unternehmen kann mehreren Aktien gehören. Änderungen an diesem Unternehmen gelten für alle diese Aktien. Der Dienst behält bestehende Zuordnungen sowie ISIN, WKN und Ticker bei. Er kann eine fehlende CIK ergänzen. Eine widersprüchliche CIK stoppt die Änderung für diese Aktie. Die Daten einer Aktie und ihres Unternehmens werden gemeinsam gespeichert.

- **EODHD** benötigt einen aktivierten Anbieter, ein Token und Zugriff auf die Unternehmensdaten. Der Auftrag nutzt die aktive Fundamentaldatenzuordnung. Fehlt diese, genügt eine aktive EODHD-Kursquelle. Eine ausdrücklich deaktivierte Fundamentaldatenzuordnung sperrt den Abruf. Pro Versuch reserviert der Dienst zehn Einheiten. Ein eigener Berichtsauftrag verbraucht separat Einheiten.
- **SEC** benötigt eine Kontaktadresse und eine CIK oder eine eindeutige US-Zuordnung wie unten beschrieben. Die SEC liefert unter anderem Name und Branche. Der Stammdatenabruf überspringt die Finanzberichte.

### Finanzberichte synchronisieren

Die Vorlage lässt `sync.fundamentals.enabled` ausgeschaltet. Du kannst einen einzelnen Abruf auch ohne Zeitplan starten. Bei gemeinsamem Betrieb im Stockify-Hauptverzeichnis verwende `MARKET_DATA_SEC_CONTACT` und `MARKET_DATA_EODHD_API_TOKEN` in der dortigen `.env`. Im eigenständigen Stack heißen sie `SEC_CONTACT` und `EODHD_API_TOKEN`. Erstelle den Container nach Änderungen an den Umgebungsvariablen neu.

Für einen ersten Test mit der SEC trage deine Kontakt-E-Mail ein. Mit `organization_name` und `sec_cik` genügt eine Aktie ohne Notierung. Für einen reinen SEC-Betrieb setze `providers.eodhd.enabled` und `sync.fx.enabled` auf `false` und wähle `[sec]` für `sync.fundamentals.providers`. Dafür brauchst du keinen EODHD-Schlüssel. Die folgenden Befehle gelten im Verzeichnis `market-data/`.

```sh
docker compose up -d --build --wait market-data
docker compose exec market-data market-data sync --only fundamentals --provider sec --isin US0231351067
docker compose exec market-data market-data export --dataset reports --format csv --output /tmp/reports.csv
```

In der Standardkonfiguration verwendet der Dienst EODHD für Kurse und Splits. Für einen späteren Abruf von EODHD-Fundamentaldaten musst du `eodhd` ausdrücklich in `sync.fundamentals.providers` eintragen. Das gilt auch für `--provider eodhd` und einzelne API-Aufträge. Das erfordert einen Schlüssel mit Zugriff auf die [Fundamentaldaten](https://eodhd.com/financial-apis/stock-etfs-fundamental-data-feeds). Der Berichtsauftrag speichert nur Finanzkennzahlen. Pro Versuch reserviert der Dienst **zehn Einheiten** vom selben [Tagesbudget](https://course.eodhd.com/lessons/api-what-a-call-costs) wie für Tageskurse. Eine Kursanfrage kostet eine Einheit. Das Minutenlimit zählt HTTP-Anfragen. Bei der Standardgrenze von 20 Einheiten können zwei Fundamentaldatenabrufe bereits das Tagesbudget ausschöpfen. Lege den Zeitplan passend zum Kursabruf und deinem Tarif fest.

Für regelmäßige Abrufe mit den mitgelieferten Einstellungen genügt `MARKET_DATA_SYNC_FUNDAMENTALS_ENABLED=true` in der jeweiligen `.env`. Alternativ kannst du den folgenden Abschnitt in deiner YAML-Datei setzen. Das Beispiel lädt sonntags die letzten fünf Jahre aus der SEC.

```yaml
sync:
  fundamentals:
    enabled: true
    cron: "0 5 * * 0"
    providers: [sec]
    history_years: 5
```

- `providers` unterstützt `[sec]`, `[eodhd]` oder beide. `sync --only fundamentals` verwendet die Liste, `--provider` beschränkt den manuellen Lauf auf eine Quelle. Ein normaler `sync` ohne Filter berücksichtigt Fundamentaldaten nur bei aktiviertem Zeitplan.
- Der Dienst plant jeden Anbieter je Aktie einmal. `--isin` wählt eine einzelne Aktie aus. Alternativ filtert `--symbol` nach dem vollständigen Anbietersymbol. Für EODHD ist zusätzlich eine aktive Zuordnung am Instrument unter `/instruments/{id}/fundamentals/eodhd` erforderlich. Eine Kursquelle allein löst keinen Abruf von Fundamentaldaten aus. Die Historie umfasst 1 bis 20 Jahre, soweit verfügbar. Die Optionen `--from` und `--to` gelten bei Fundamentaldaten nur für den Export.
- [SEC EDGAR](https://www.sec.gov/search-filings/edgar-application-programming-interfaces) verwendet die vorhandene CIK. Ohne Kennung sucht der Dienst nur bei US-ISIN und `.US`-Symbol nach einem eindeutigen Ticker. Für andere Unternehmen trage `organization_name` und `sec_cik` ein. Mehrere Aktienklassen teilen sich den Abruf pro CIK. Der Dienst sendet die Kontaktadresse im User-Agent und wartet mindestens 200 ms zwischen zwei SEC-Anfragen eines Laufs.
- Die Anbieterzuordnung wird beim Abruf geprüft. Bei Abweichungen kontrolliere ISIN, Anbietersymbol und CIK.
- Die Berichte enthalten je nach Quelle Umsatz, operatives Ergebnis, Nettoergebnis, Bilanzsumme, freien Cashflow und Gewinn je Aktie. Gespeichert werden strukturierte Kennzahlen. Quellen, Berichtswährungen und Perioden bleiben getrennt. Fehlende Werte bleiben leer.
- Die SEC-Auswertung berücksichtigt 10-K, 20-F, 40-F und 10-Q einschließlich Änderungen. Sie ordnet die Werte dem jeweiligen Einreichungsdatum und Periodenende zu. Aus kumulierten Zahlen werden nur vergleichbare additive Quartalswerte abgeleitet. EODHD-Quartale werden anhand des Geschäftsjahresendes bestimmt. Bei unklarer Zuordnung entfällt das Quartal.
- Wiederholungen aktualisieren geänderte Kennzahlen. Unveränderte Berichte behalten ihren Änderungszeitpunkt.

## Manueller Import in Stockify

```sh
docker compose exec market-data market-data export --output /tmp/market-data.zip
docker compose cp market-data:/tmp/market-data.zip ./market-data.zip
```

In Stockify unter **Einstellungen → Admin → Import & Export** das ZIP auswählen, die Vorschau prüfen und bestätigen. Der kombinierte Export enthält unter `stockify-data/` die folgenden Dateien.

| Datei | Inhalt |
| --- | --- |
| `currencies.csv` | Verwendete Währungen aus Notierungen, Kursen, Berichten und Wechselkursen. Fehlt der Name, dient der Code als Name. |
| `instruments.csv` | Eine Zeile je exportiertem Instrument mit ISIN oder Coin-Kürzel, Symbol, Name, Typ, Währung, optionalen Profilfeldern sowie `eodhd_symbol` und `eodhd_currency` für den aktiven Anschluss. Stockify kann damit neue Instrumente vor den Kursen anlegen. |
| `organizations.csv` | Ein Eintrag je zugehörigem Unternehmen, sofern vorhanden. |
| `exchanges.csv` | Die Handelsplätze der exportierten Kurse, sofern vorhanden. |
| `prices.csv` | Tageskurse mit Handelsplatz und Anbieterschlüssel, z. B. `XNAS` und `EODHD.AMZN.US`. Große Dateien werden in nummerierte Teile aufgeteilt. |
| `splits.csv` | Splits und Reverse Splits mit ISIN, Ex-Tag, Verhältnis und Quelle |
| `reports.csv` | Jahres- und Quartalsberichte je ISIN, Quelle und Währung. Vor dem ersten Abruf enthält die Datei nur die Kopfzeile. |
| `fx_rates.csv` | Wechselkurse mit Basis- und Zielwährung |

Alle Dateien des kombinierten ZIPs stammen aus demselben Datenbankstand. Eine Notierung ohne Kursquelle erscheint mit leerem `eodhd_symbol`. Bei Aktien ohne Notierung verwendet der Export die ISIN als Symbol und die Währung des jüngsten Berichts. Ohne Notierung und ohne Bericht fehlt die für Core erforderliche Währung. Solche Instrumente und ihre Splits bleiben außerhalb des kombinierten ZIPs. Die einzelnen Splitdateien enthalten weiterhin alle ausgewählten Ereignisse. Bei mehreren Notierungen hat eine aktive EODHD-Quelle Vorrang, bei Gleichstand die zuerst gespeicherte Notierung. Auch wenn nur eine andere Notierung im Zeitfenster neue Kurse hat, bleiben Symbol und Währung im Katalog gleich. Auch Kurse deaktivierter Notierungen behalten ihre Stammdaten. Ein vollständiger Export enthält auch Instrumente mit Notierung ohne bisherige Kurse, selbst wenn ihre Kursquelle deaktiviert ist. Nur aktive EODHD-Zuordnungen liefern ein Anbietersymbol. Stockify kann bereits ohne Kursdaten den EODHD-Anschluss für manuelle Abrufe anlegen. Die erste Kurszeile ergänzt den Handelsplatz (MIC). Vorhandene Anschlüsse bleiben bestehen. Der Import aktiviert keinen automatischen Abruf in Stockify.

Mit `--updated-since 2026-01-01T00:00:00Z` bzw. `updatedSince` in der API enthält das ZIP auch geänderte Instrumente, Notierungen und Unternehmensprofile ohne neue Kurse oder Berichte. Unveränderte Stammdaten lösen keinen erneuten Export aus. Mit `from` oder `to` liefert der Export nur Stammdaten zu den ausgewählten Kursen, Splits und Berichten. Löschungen werden nicht übertragen. Der separate Export `prices.zip` setzt bereits vorhandene Instrumente voraus.

**Kursrichtung.** `rate` bezeichnet Einheiten der Zielwährung je Einheit der Basiswährung. Datenbank, REST, CSV und ZIP behalten die eingegebene Richtung und den Dezimalwert bei. Für 1,25 USD je EUR liefert die API `{"baseCurrency":"EUR","quoteCurrency":"USD","rate":"1.25"}` sowie Datum, Quelle und Änderungszeitpunkt. Die CSV-Spalten heißen `base_currency,quote_currency,rate_date,rate,source`.

Manuelle Wertpapier- und Wechselkurse haben im kombinierten ZIP ein leeres `source_updated_at`. Korrekturen an diesen Werten werden in Stockify daher bei einem erneuten Import nicht automatisch übernommen.

**Erneuter Import**. Hat Stockify eine ISIN bereits ohne Unternehmensprofil angelegt, kannst du das vollständige ZIP erneut importieren. Stockify ergänzt fehlende Profilangaben und behält vorhandene Einträge bei. Prüfe bei einem abweichenden Unternehmen zuerst die Zuordnung. Das kombinierte ZIP enthält `source_updated_at` für EODHD-Tageskurse und EZB-Wechselkurse. Ein neuerer Zeitstempel korrigiert einen früheren versionierten Import derselben Reihe am selben Tag. Ältere Pakete, lokale Änderungen und bestehende Kurse ohne Zeitstempel bleiben geschützt. Einzelne CSVs und `prices.zip` behalten ihr bisheriges Format. Aktualisiere Core vor dem Import eines neuen kombinierten ZIPs.

| CLI-Optionen für `export` | Ausgabe |
| --- | --- |
| Ohne Optionen | `market-data.zip` mit Stammdaten, Berichten, Splits, Tageskursen und Wechselkursen |
| `--dataset instruments --format csv` | `stockify-instruments.csv` |
| `--dataset organizations --format csv` | `stockify-organizations.csv` |
| `--dataset splits --format csv` | `splits.csv` |
| `--dataset reports --format csv` | `reports.csv` |
| `--dataset prices` | `prices.zip` nur mit Wertpapierkursen |
| `--format csv` | `prices.csv` |
| `--dataset fx --format csv` | `fx-rates.csv` |

`--from` und `--to` grenzen den Zeitraum inklusive beider Tage ein. Beim kombinierten Export wirkt `--isin` auf Instrumente, Unternehmen, Berichte, Splits und Wertpapierkurse oder alternativ `--asset-code BTC` auf das gewählte Krypto-Instrument. `--base-currency` und `--quote-currency` filtern nur die Wechselkurse. Bei Docker über `--output` einen beschreibbaren Pfad wie `/tmp/market-data.zip` angeben. Die CLI schützt die YAML-Datei und beide Startdateien vor Überschreiben. Der Stockify-Export und die Instrumentenliste für Market Data haben unterschiedliche Spalten.

## REST-API

**Beim Update** aktualisiere Market Data und den angebundenen Core gemeinsam. Der Dienst verwendet `/api` ohne Versionsnummer. Entferne den Versionszusatz in eigenen Clients, Proxy-Regeln und `STOCKIFY_MARKET_DATA_URL`. Verwende `/health` für die Bereitschaftsprüfung und `/api/metrics` für Prometheus. Beginne laufende Abfragen mit Cursor nach der Umstellung wieder auf der ersten Seite. Der Cursor ist an den Pfad gebunden.

Beim ersten Aufruf hilft der [Rundgang von der ISIN bis zum Schlusskurs](docs/trace-a-price.md). Er zeigt, wie du die lokalen IDs findest und bei einer leeren Antwort den letzten Abruf prüfst.

Die [OpenAPI-Datei](openapi.yaml) bietet `http://127.0.0.1:8081` als Standard und Port `8082` für eine zweite lokale Instanz an. Der Präfix `/api` ist bereits in den API-Pfaden enthalten. Bei einem abweichenden `MARKET_DATA_PORT` passe den Port im API-Client an. Setze für diese Beispiele `MARKET_DATA_API_KEY` in der aufrufenden Shell auf denselben Wert wie in der Compose-Konfiguration.

Die API verwendet `Authorization: Bearer <Schlüssel>`. Für alle GET-Abfragen einschließlich `/status` und `/metrics` reicht `MARKET_DATA_API_KEY`. Mit `MARKET_DATA_ADMIN_KEY` kannst du zusätzlich Daten ändern und Synchronisierungen starten. In Swagger UI unter **Authorize** nur den Schlüsselwert eingeben. Swagger UI ergänzt das Präfix `Bearer` automatisch.

```sh
api=http://127.0.0.1:8081/api
curl -fsS -H "Authorization: Bearer $MARKET_DATA_API_KEY" "$api/reports?isin=US0231351067&provider=SEC&providerSymbol=0001018724&limit=10"
curl -fsS -H "Authorization: Bearer $MARKET_DATA_API_KEY" "$api/organizations?isin=US0231351067"
curl -fsS -H "Authorization: Bearer $MARKET_DATA_API_KEY" "$api/listings?isin=US0378331005"
curl -fsS -H "Authorization: Bearer $MARKET_DATA_API_KEY" "$api/prices?isin=US0378331005&provider=EODHD&providerSymbol=AAPL.US&limit=10"
curl -fsS -H "Authorization: Bearer $MARKET_DATA_API_KEY" "$api/prices?assetCode=BTC&provider=EODHD&providerSymbol=BTC-USD.CC"
curl -fsS -H "Authorization: Bearer $MARKET_DATA_API_KEY" "$api/fx-rates?baseCurrency=EUR&quoteCurrency=USD&from=2025-01-02"
curl -fsS -H "Authorization: Bearer $MARKET_DATA_API_KEY" "$api/exports/market-data.zip" -o market-data.zip
```

| GET | Ergebnis |
| --- | --- |
| `/health` | Ohne Schlüssel. 200 bei erreichbarer Datenbank, sonst 503 nach spätestens zwei Sekunden |
| `/api/status`, `/api/metrics` | [Betriebsdaten](#status-und-prometheus) als JSON bzw. Prometheus-Text |
| `/api/sync-jobs`, `/api/sync-jobs/{id}` | [Auftragshistorie](#synchronisierungen-starten-und-prüfen) bzw. einzelner Auftrag mit Ergebnis |
| `/api/sync-jobs/{id}/runs` | Einzelne Abrufe eines Auftrags |
| `/api/instruments`, `/api/instruments/{id}` | Instrumente und lokale IDs, inklusive optionalem Profil und Unternehmen |
| `/api/organizations`, `/api/organizations/{id}` | Alle Unternehmen. Die Liste lässt sich über `isin` filtern. |
| `/api/currencies`, `/api/currencies/{code}` | Währungscode, Name und Status des EZB-Abrufs |
| `/api/listings`, `/api/listings/{id}` | Notierungen mit Handelsplatz, Währung und `feeds` mit Anbieter, Symbol und Aktivierungsstatus |
| `/api/instruments/{id}/listings` | Notierungen dieses Instruments, optional nach `q` und `enabled` gefiltert |
| `/api/instruments/{id}/splits` | Alle Splits dieses Instruments |
| `/api/instruments/{id}/reports` | Finanzberichte dieses Instruments |
| `/api/listings/{id}/feeds` | Alle zugehörigen Kursquellen einschließlich manueller und deaktivierter Reihen |
| `/api/listings/{id}/prices` | Tageskurse einer Notierung |
| `/api/listings/{id}/prices/latest` | Jüngster passender Tageskurs. Am selben Tag hat `MANUAL` Vorrang. |
| `/api/splits` | Splitverhältnisse nach ISIN und Ex-Tag. Filter über `isin`, `provider`, `from`, `to`, `updatedSince`, `limit` und `cursor` |
| `/api/exports/splits.csv` | Splits im Stockify-Format, ohne Seiteneinteilung |
| `/api/reports` | Finanzkennzahlen, jüngstes Periodenende zuerst, optional nach ISIN gefiltert |
| `/api/exports/reports.csv` | Berichte im Stockify-Format |
| `/api/prices` | Tageskurse aller passenden Notierungen |
| `/api/fx-rates` | Gespeicherte Währungspaare für `ECB` und `MANUAL`, filterbar nach `baseCurrency` und `quoteCurrency` |
| `/api/exports/market-data.zip` | Gemeinsames Stockify-Archiv |
| `/api/exports/instruments.csv`, `/api/exports/organizations.csv` | Einzelne Stammdatentabellen im Stockify-Format |
| `/api/exports/prices.csv`, `/api/exports/prices.zip` | Nur Wertpapierkurse |
| `/api/exports/fx-rates.csv` | Wechselkurse mit Basis- und Zielwährung |

### Gezielte Synchronisation mit Stockify

`GET /api/sync-catalog` liefert die Instrumente mit ISIN oder `crypto:<Kürzel>`, Währungen und den letzten Kurs je Paar und Quelle. Für aktivierte EZB-Paare bleiben Datum und Kurs bis zum ersten Datenpunkt leer.

Bei Instrumenten enthält `latestQuote` den jüngsten gespeicherten Schlusskurs ohne nachträgliche Splitbereinigung. Zu diesem Kurs gehören ein eigener Handelsplatz, Währung, Quelle, Handelstag und Speicherzeitpunkt. Bei gleichem Handelstag hat ein manueller Kurs Vorrang. `lastPriceSync` bezeichnet den letzten erfolgreichen EODHD-Kursabruf über alle Notierungen des Instruments. Beide Felder können unabhängig voneinander fehlen. `activeFeeds` zählt alle aktivierten EODHD-Kursquellen einschließlich solcher mit manuellem Intervall.

`POST /api/exports/market-data.zip` akzeptiert mit dem Leseschlüssel einen JSON-Filter. Der Dienst erzeugt den gefilterten Datenstand in einem konsistenten Datenbank-Snapshot. Die übergebenen Kennungen werden für diesen Abruf verwendet. Die Auswahl für automatische Abrufe speichert jede Stockify-Instanz selbst.

```sh
curl -fsS -H "Authorization: Bearer $MARKET_DATA_API_KEY" \
  --json '{"dataset":"ALL","all":false,"instruments":["US0231351067","crypto:BTC"],"pairs":["EUR/CHF"]}' \
  "$api/exports/market-data.zip" -o auswahl.zip
```

Für den ganzen Bestand einer Datenart verwende z. B. `{"dataset":"SPLITS","all":true}`. Unterstützt werden `ALL`, `CATALOG`, `PRICES` einschließlich Splits, `SPLITS`, `REPORTS` und `FX`. `updatedSince` begrenzt den Abruf auf Änderungen. Weitere Details stehen im [API-Vertrag](openapi.yaml).

### Anbieter und Kennungen

`GET /api/instruments/{id}` erwartet die positive, numerische ID aus dieser Market-Data-Instanz. Beim Anlegen liefert die API den direkten Pfad im Header `Location`. Eine ungültige ID ergibt `400`, eine unbekannte numerische ID `404`. Ein vorhandenes Instrument ohne passende Splits liefert `200` mit `[]`.

Suche Wertpapiere über `isin` oder `wkn`, native Coins über `assetCode`. Der exakte Filter `ticker` kann mehrere Treffer liefern. Für die Textsuche durchsucht `q` auch WKN, ISIN, Instrumentticker und Symbole der Notierungen. Das folgende Beispiel verwendet `jq` und die Startdaten.

```sh
api=http://127.0.0.1:8081/api
auth="Authorization: Bearer $MARKET_DATA_API_KEY"
id=$(curl -fsS -H "$auth" "$api/instruments?wkn=865985" | jq -er '.[0].id')
curl -fsS -H "$auth" "$api/instruments/$id"
curl -fsS -H "$auth" "$api/instruments/$id/splits?provider=MANUAL"
curl -fsS -H "$auth" "$api/splits?provider=EODHD&isin=US0378331005&limit=10"
```

Verwende für Splits `provider=EODHD` oder `provider=MANUAL` in Großbuchstaben. Lasse leere Parameter weg. Für die nächste Seite nutze den `Link`-Header mit `cursor`. Ein zusätzliches `offset` oder `providerSymbol` ergibt bei Splits `400`.

Zeitreihen verwenden in JSON das Feld `provider`. Kurse und Berichte von externen Anbietern enthalten zusätzlich `providerSymbol`. Die Filter haben dieselben Namen. Für ein konkretes Symbol ist der passende Anbieter erforderlich. Bei SEC entspricht das Symbol der zehnstelligen CIK mit führenden Nullen. In CSV und ZIP bleibt die Spalte `source` erhalten.

| Zeitreihe | Mögliche Werte für `provider` | Beispiel für `providerSymbol` |
| --- | --- | --- |
| Kurse | `EODHD`, `MANUAL` | `AAPL.US` |
| Berichte | `SEC`, `EODHD`, `MANUAL` | `0000320193` |
| Splits | `EODHD`, `MANUAL` | entfällt |
| Wechselkurse | `ECB`, `MANUAL` | entfällt |

Ohne Anbieterfilter liefern die Listen alle passenden Reihen einschließlich historischer Kurse aus deaktivierten Feeds. Bei `prices/latest` entscheidet zuerst das Datum, dann haben manuelle Kurse und anschließend aktive Feeds Vorrang. Filter gelten vor dieser Auswahl. Alle Lesewege greifen ausschließlich auf gespeicherte Daten zu.

### Seiteneinteilung

| Antwort | Zum Weiterlesen |
| --- | --- |
| Kataloglisten | `limit` und `offset` oder dem nächsten Link folgen |
| Zeitreihen | Dem nächsten Link mit unverändertem `cursor` folgen |
| CSV- oder ZIP-Export | Gesamte Datei herunterladen |

Die Kataloglisten `instruments`, `listings` und `organizations` liefern standardmäßig 1.000 Einträge. Verwende `limit` (1 bis 10.000) und `offset` (ab 0), um alle Seiten zu lesen. Anbieterzuordnungen eines Eintrags bleiben zusammen. `q` sucht ohne Beachtung der Großschreibung nach Namen und bei Instrumenten und Notierungen auch nach Symbolen. `kind` filtert nach Typ, `enabled` nach aktiver EODHD-Kursquelle. Beispiel für eine Suche ist `GET /api/listings?q=btc&kind=CRYPTO&enabled=true&limit=20`.

Enthält eine gefilterte Liste weitere Treffer, verweist der HTTP-Header `Link` mit `rel="next"` auf die nächste Seite. Die relative URL enthält weiterhin die Filter und die Seitengröße. Die Antwort selbst ist ein JSON-Array. Eine leere Seite liefert `200` mit `[]`. Bei einem unbekannten Elternobjekt, etwa `/listings/999999/prices`, erhältst du `404`. Auch `/prices/latest` liefert `404`, wenn kein passender Kurs existiert.

Kurs- und Berichtsabfragen sowie Exporte akzeptieren inklusive Datumsgrenzen `from` und `to` im Format YYYY-MM-DD. `updatedSince` filtert inklusive nach dem Änderungszeitpunkt in RFC 3339. Für Berichte beziehen sich Datumsgrenzen auf das Periodenende. Tageskurse, Splits, Wechselkurse und Berichte liefern standardmäßig 1.000, maximal 10.000 Zeilen je Anfrage.

Für Zeitreihen folge der vollständigen URL aus `Link` mit `rel="next"`, bis der Header fehlt. Der `cursor` ist an Pfad, Filter und Seitengröße gebunden. Geänderte Parameter oder `offset` führen bei Zeitreihen zu HTTP 400. Jede Seite beginnt nach dem letzten gelieferten Sortierschlüssel. Nachträglich eingefügte ältere Zeilen vor dieser Position erscheinen erst bei einer neuen Abfrage. Für einen konsistenten Gesamtdatenstand verwende den gemeinsamen ZIP-Export.

### Fehler und Größenlimits

Fehlerantworten verwenden `application/problem+json` mit `type`, `title`, `status`, `detail` und `code`. Werte für die Programmlogik den HTTP-Status und den maschinenlesbaren Code aus. `detail` beschreibt das Problem. Für JSON-Anfragen gilt eine Grenze von 1 MiB, für CSV-Importe 16 MiB. Bei Überschreitung erhältst du `413`. Beim Export begrenzt `server.max_exports` die parallelen HTTP-Downloads pro Prozess auf standardmäßig zwei. Bei `429` die in `Retry-After` angegebene Anzahl Sekunden warten und erneut anfragen.

Dezimalwerte werden als Strings ohne Gleitkommarundung übertragen. Die Ausgabe unterscheidet fehlendes Volumen von null gehandelten Stücken. ZIP und CSV werden vor dem Download temporär erzeugt. Das Limit beträgt 512 MiB pro Download und 4 GiB entpackt. Bei HTTP 422 den Zeitraum verkleinern.

### Synchronisierungen starten und prüfen

`POST /api/sync-jobs` nimmt mit dem Admin-Schlüssel einen Abruf entgegen. Ein manueller Auftrag kann auch bei ausgeschaltetem Zeitplan Anbieterkontingent verbrauchen. Die API prüft die Konfiguration, speichert den Auftrag in PostgreSQL und antwortet mit `202 Accepted`, der Auftrags-ID und dem Statuspfad im Header `Location`. Das Ergebnis steht erst nach der Ausführung fest.

| `dataset` | `provider` | Filter und Voraussetzungen |
| --- | --- | --- |
| `prices` | `eodhd` | Optional `symbol` wie `AMZN.US`, `from`, `to`. EODHD muss aktiviert und ein Token gesetzt sein. |
| `fx` | `ecb` | Optional `from`, `to`. Verwendet die aktiven Fremdwährungen und erfordert `sync.fx.enabled: true`. |
| `fundamentals` | `sec` (Standard) oder `eodhd` | Optional entweder `isin` oder `symbol`. Die Historie bestimmt `history_years`. Die SEC benötigt eine Kontaktadresse, EODHD einen passenden Tarif und ein Token. |
| `metadata` | `sec` oder `eodhd` (Pflicht) | Optional `isin` oder `symbol`, keine Datumsfilter. [Stammdaten ergänzen oder aktualisieren](#stammdaten-einmalig-ergänzen). |

Für Kurse und Wechselkurse kann `provider` entfallen. `to` setzt `from` voraus. Beide Tage zählen mit und dürfen höchstens dem heutigen UTC-Datum entsprechen. Das folgende Beispiel startet einen SEC-Abruf und liest mit dem Leseschlüssel den aktuellen Stand. Es benötigt `jq`.

```sh
api=http://127.0.0.1:8081/api
auth="Authorization: Bearer $MARKET_DATA_API_KEY"
id=$(curl -sS --fail-with-body -H "Authorization: Bearer $MARKET_DATA_ADMIN_KEY" \
  --json '{"dataset":"fundamentals","provider":"sec","isin":"US0231351067"}' \
  "$api/sync-jobs" | jq -er '.id')
curl -fsS -H "$auth" "$api/sync-jobs/$id"
curl -fsS -H "$auth" "$api/sync-jobs/$id/runs?limit=20"
curl -fsS -H "$auth" "$api/sync-jobs?status=failed&limit=10"
```

Die Historie enthält Aufträge von API, CLI und Zeitplan (`origin` ist `api`, `cli` oder `cron`). `runs`, `failedRuns` und `rowsWritten` zählen Einzelabrufe, fehlgeschlagene Abrufe und geschriebene Datenzeilen. Beide Listen beginnen beim neuesten Eintrag und unterstützen `limit` (Standard 50, maximal 200) und `offset` (ab 0). Nur die Auftragsliste unterstützt den Filter `status`.

| Status | Bedeutung |
| --- | --- |
| `queued` | Der Auftrag wartet auf einen laufenden `serve`-Prozess und übersteht einen Neustart. |
| `running` | Ein Prozess führt den Auftrag aus. |
| `ok` | Der Abruf ist abgeschlossen. Auch null Änderungen sind möglich. |
| `partial` | Mindestens ein Einzelabruf war erfolgreich oder hat Daten gespeichert. Weitere Arbeit ist fehlgeschlagen oder wurde zurückgestellt. |
| `cancelled` | Ein Administrator hat den Auftrag abgebrochen. Bereits gespeicherte Daten bleiben erhalten. |
| `deferred` | Ein Anbieterlimit wurde erreicht. Prüfe das Kontingent vor einem neuen Abruf. |
| `failed` | Der Auftrag ist gescheitert. Prüfe `error`, die Einzelabrufe und die Dienstprotokolle. Bereits gespeicherte Teilergebnisse bleiben erhalten. |

`plannedRuns` und `completedRuns` zeigen den Fortschritt. Bei `plannedRuns: 0` steht der Umfang noch nicht fest oder es gibt keine fälligen Abrufe. Ein Teilabschluss oder Abbruch kann weniger abgeschlossene als geplante Abrufe haben.

Mit dem Admin-Schlüssel fordert `POST /api/sync-jobs/{id}/cancel` ohne Request-Body den Abbruch an. Nach `202` siehst du den Fortschritt unter dem Pfad aus `Location`. Wartende Aufträge enden sofort. Der ausführende Prozess prüft `cancelRequested` etwa einmal pro Sekunde. Für bereits beendete Aufträge liefert die API `409`.

Täglich um 03:17 Uhr in der konfigurierten Zeitzone räumt `serve` die Historie auf. Nach `retention.run_days` (90 Tage) löscht der Dienst die Einzelabrufe abgeschlossener Aufträge. Die Spalten `sync_job.pruned_runs`, `pruned_failed_runs` und `pruned_rows_written` enthalten die Summen der gelöschten Abrufe, Fehler und geschriebenen Zeilen. Dadurch bleiben die Zahlen in der Job-API bis zum Ablauf von `retention.job_days` (365 Tage) vollständig. Kurse, Splits, Wechselkurse und Berichte bleiben erhalten.

**Parallele Abrufe.** PostgreSQL trennt vier Bereiche. Tageskurse und Splits (`prices`), Wechselkurse (`fx`), SEC-Berichte (`sec`) und EODHD-Berichte (`eodhd`) können gleichzeitig laufen. Stammdaten und Berichte desselben Anbieters teilen sich eine Sperre. Sämtliche EODHD-Aufträge teilen sich das Kontingent. Pro Kombination aus Datensatz und Anbieter gibt es höchstens einen wartenden oder laufenden Auftrag, auch bei verschiedenen Symbolen und mehreren Dienstinstanzen. Ein konkurrierender Auftrag per API erhält `409`. Ein laufender Abruf sperrt nur die betroffenen Katalogänderungen und CSV-Importe. So kannst du während eines Kursabrufs weiterhin Währungen bearbeiten.

**Nach einem Abbruch.** Beim nächsten Start von `serve` oder `sync` prüft der Dienst die Sperren. Verwaiste laufende Aufträge erhalten `failed` mit `error: interrupted` oder bei bereits angefordertem Abbruch `cancelled`. Weder unterbrochene noch zurückgestellte Aufträge werden automatisch wiederholt. Ein neuer geplanter oder manueller Abruf hat eine eigene ID.

### Status und Prometheus

Für beide Endpunkte genügt der Leseschlüssel. Der öffentliche Endpunkt `GET /health` prüft die Datenbankverbindung mit zwei Sekunden Timeout. Er eignet sich als Bereitschaftsprüfung. Bei einem Datenbankausfall liefert er `503`. Ein automatischer Neustart des Dienstes behebt einen solchen Ausfall in der Regel nicht.

```sh
api=http://127.0.0.1:8081/api
curl -fsS -H "Authorization: Bearer $MARKET_DATA_API_KEY" "$api/status"
curl -fsS -H "Authorization: Bearer $MARKET_DATA_API_KEY" "$api/metrics"
```

- `status` liefert die Kataloggröße, die jeweils jüngsten gespeicherten Daten (`latestPriceDate`, `latestRateDate`, `latestReportEnd`), das EODHD-Kontingent samt möglicher Sperrfrist und die Auftragsstatistik je Bereich. Datumsfelder fehlen bei leeren Reihen.
- `duePriceFeeds` zählt fällige automatische Kursquellen, `dueSplitChecks` fällige ISINs. Jeder Eintrag in `sync` nennt `dataset` und `provider` statt `scope`. Die Kombinationen sind `prices/eodhd` (inklusive Splits), `fx/ecb`, `fundamentals/sec`, `fundamentals/eodhd`, `metadata/sec` und `metadata/eodhd`. `enabled` zeigt, ob auf dieser Instanz ein automatischer Zeitplan für die Kombination eingerichtet ist. Auch bei deaktiviertem Zeitplan bleibt der bisherige Verlauf sichtbar.
- Je Kombination liefert `sync` den nächsten Start des aktiven Zeitplans (`nextScheduledAt`), den letzten erfolgreichen Einzelabruf (`lastSuccessfulRun`) und die Anzahl fehlgeschlagener Einzelabrufe (`failedRuns`) im gespeicherten Verlauf. Auch ein teilweise abgeschlossener Auftrag kann erfolgreiche Einzelabrufe enthalten.
- Verwende für Prometheus `metrics_path: /api/metrics` und den Leseschlüssel als Bearer-Token. `market_data_sync_jobs{scope="prices",status="failed"}` zählt alle gespeicherten fehlgeschlagenen Kursaufträge. `market_data_sync_last_success_seconds` und `market_data_sync_last_failure_seconds` liefern Unix-Zeitstempel pro Bereich, vor dem ersten solchen Abschluss jeweils `0`.
- `market_data_eodhd_units_today` und `market_data_eodhd_daily_limit` beziehen sich auf das Tagesbudget in Einheiten. `market_data_eodhd_requests_last_minute` zählt HTTP-Anfragen der vergangenen 60 Sekunden. Eine aktive Sperrfrist steht in `market_data_eodhd_blocked_until_seconds`, sonst gilt `0`.
- `stalePriceFeeds` und `market_data_stale_price_feeds` zählen aktive, automatisch abrufbare Quellen ohne Kurs innerhalb der letzten 4, 11 oder 35 Tage für `DAILY`, `WEEKLY` bzw. `MONTHLY`. Unter `listings` findest du pro EODHD-Quelle die verfügbaren Zeitpunkte `lastAttemptAt`, `lastSuccessAt` und `nextSyncAt` sowie bei Fehlern `consecutiveFailures`.
- Die Metriken umfassen außerdem HTTP-Anzahlen je Statusklasse, ein Histogramm der HTTP-Laufzeiten (`market_data_http_request_duration_seconds`), Datenbankverbindungen, aktive Exporte, Auftragsdauer und Build-Informationen. `eodhd.remaining` berücksichtigt die Reserve. `priceUnits` und `fundamentalUnits` zählen die lokal reservierten Einheiten pro Datensatz.

### Monitoring im Betrieb

Der authentifizierte Endpunkt `/api/metrics` verwendet den offiziellen Prometheus-Client für Go. Ein Abfrageintervall von 30 Sekunden ist ein sinnvoller Startwert. Die Datenbankabfrage für Status und Metriken hat fünf Sekunden Zeit. Prozesszähler beginnen nach jedem Neustart bei null. In PostgreSQL gespeicherte Auftragszahlen können durch die Bereinigung der Historie sinken.

| Beobachtung | PromQL-Beispiel |
| --- | --- |
| HTTP-Fehler in den letzten fünf Minuten | `sum(increase(market_data_http_requests_total{class="5xx"}[5m]))` |
| Provider mit HTTP 429 | `sum by (provider) (increase(market_data_provider_requests_total{result="429"}[15m]))` |
| Wiederholungen nach Anbieterfehlern | `increase(market_data_provider_retries_total[1h])` |
| Wegen Sperren oder Altersgrenze verfallene Termine | `increase(market_data_scheduler_events_total{event="expired"}[1h])` |
| Kursquellen mit offenen historischen Korrekturen | `market_data_pending_price_refreshes` |
| Wartezeit auf Datenbankverbindungen in Sekunden | `rate(market_data_db_wait_duration_seconds_total[5m])` |

`pendingPriceRefreshes` in `/api/status` zählt dieselben Quellen mit offenen Korrekturen. Für die Aktualität eines teilweise abgeschlossenen Laufs verwende `market_data_sync_last_successful_run_seconds` zusammen mit `market_data_stale_price_feeds`. Das nächste geplante Startdatum liefert `market_data_sync_next_scheduled_seconds`. Der Wert `0` bedeutet, dass es keinen bekannten Zeitpunkt gibt.

`market_data_scheduler_events_total` unterscheidet Nachholversuche (`catch_up`), Wartezeiten auf belegte Bereiche (`busy`) und verfallene Termine (`expired`). Die Anbieterzähler erfassen die HTTP-Versuche dieses Prozesses. Das persistente Tagesbudget erfasst auch andere Prozesse mit derselben Datenbank. Die Histogramme `market_data_provider_request_duration_seconds` und `market_data_http_request_duration_seconds` trennen externe Anfragen und eingehende HTTP-Aufrufe.

### Logs zu einer Anfrage finden

Jede HTTP-Antwort enthält eine vom Dienst erzeugte `X-Request-ID`. Suche in den JSON-Logs nach derselben `request_id`. Das Zugriffsprotokoll nennt Methode, Routenmuster, HTTP-Status, Dauer und Antwortgröße. Header, Query-Parameter und Inhalte der Anfrage bleiben außen vor. Erfolgreiche Healthchecks und Prometheus-Abfragen erscheinen erst mit `LOG_LEVEL=debug` (gemeinsamer Stack `MARKET_DATA_LOG_LEVEL=debug`).

Für einen Sync findest du unter `job` die ID aus `/api/sync-jobs`. Beim Einreihen verbindet das Log diese ID mit der `request_id`. Für Einzelabrufe und die Laufzeiten der Anbieteranfragen aktiviere `debug`. Start und Ende nennen auch Bereich und Ursprung, bei Cron-Aufträgen zusätzlich den vorgesehenen Zeitpunkt `scheduled_for`. Bei einem Abbruch nach Beginn eines Downloads beendet der Dienst die Verbindung, damit ein unvollständiges Archiv erkennbar bleibt.

### Stammdaten per API verwalten

Diese Aktionen sind auch in [Stockify unter Dienst verwalten](../docs/administration.md#dienst-verwalten) verfügbar. `DELETE /api/instruments/{id}/with-feeds` entfernt ein unbenutztes Instrument zusammen mit seinen Notierungen und Preisfeeds in einer Transaktion. Bei abhängigen Daten bleibt die Konfiguration erhalten und der Dienst antwortet mit HTTP 409.

Setze für Schreibzugriffe `MARKET_DATA_ADMIN_KEY` in der jeweiligen `.env` und erstelle den Container neu. Erzeuge dafür einen eigenen Wert mit `openssl rand -hex 32`. Der Admin-Schlüssel erlaubt Lesen und Schreiben. `MARKET_DATA_API_KEY` erlaubt weiterhin nur Lesen. Verwende den Admin-Schlüssel für die folgenden Beispiele auch in der aufrufenden Shell.

| Ressource unter `/api` | Pfad zum Eintrag | Verwendung |
| --- | --- | --- |
| `/currencies` | `/currencies/{code}` | Handelswährung anlegen und EZB-Abruf mit `fxEnabled` steuern |
| `/organizations` | `/organizations/{id}` | Unternehmen einschließlich CIK, Land, Branche und Website verwalten |
| `/instruments` | `/instruments/{id}` | Wertpapier mit ISIN und Name anlegen. Optional sind `wkn`, `ticker` und `organizationId`. |
| `/listings` | `/listings/{id}` | Instrument über `instrumentId` mit Handelsplatz, Symbol und vorhandener Währung verbinden |

`POST` auf die Sammlung liefert `201` mit `Location` und der erzeugten ID bzw. dem Währungscode. `GET` liest Sammlung oder Eintrag. Bei Instrumenten, Unternehmen und Währungen ersetzt `PUT` alle Eingabefelder. Ausgelassene optionale Felder werden geleert oder erhalten ihren Standardwert. Notierungen sind unveränderlich. Erstelle bei einer Änderung eine neue Notierung. `DELETE` entfernt ungenutzte Einträge. Erfolgreiches Ersetzen und Löschen liefern `204`.

Kursquellen und Zuordnungen für Fundamentaldaten besitzen jeweils eine eigene URL. `GET` liest die Zuordnung. `PUT` legt sie an (`201` mit `Location`) oder ersetzt ihre Konfiguration (`204`). `DELETE` entfernt die Zuordnung (`204`). Eine fehlende Zuordnung ergibt `404`. Die SEC-Kennung wird weiterhin am Unternehmen gepflegt.

| Pfad unter `/api` | Angaben für `PUT` | Verhalten bei `DELETE` |
| --- | --- | --- |
| `/listings/{id}/feeds/eodhd/{symbol}` | `interval` ist erforderlich. Das Symbol in der URL identifiziert auch deaktivierte Quellen. | Bei vorhandenen Kursen oder Abrufprotokollen schützt `409` die Historie. Pausiere die Quelle mit `DISABLED`. |
| `/instruments/{id}/fundamentals/eodhd` | `providerSymbol` ist erforderlich, `enabled` ist optional (Standard `true`). | Bereits gespeicherte Berichte und Unternehmensprofile bleiben erhalten. |

Dieses Beispiel benötigt `jq`. Die neue Aktie ist nach dem ersten Aufruf im Katalog sichtbar. Ihre aktive Notierung wird beim nächsten Kursabruf und beim vollständigen Stockify-Export berücksichtigt. Für zusätzliche Symbole kann ein eigener EODHD-Schlüssel erforderlich sein.

```sh
api=http://127.0.0.1:8081/api
admin="Authorization: Bearer $MARKET_DATA_ADMIN_KEY"
id=$(curl -fsS -H "$admin" --json '{"isin":"US5949181045","name":"Microsoft","kind":"STOCK","ticker":"MSFT"}' \
  "$api/instruments" | jq -er '.id')
listing=$(curl -fsS -H "$admin" --json "{\"instrumentId\":$id,\"symbol\":\"MSFT\",\"exchange\":\"XNAS\",\"currency\":\"USD\"}" \
  "$api/listings" | jq -er '.id')
feed="$api/listings/$listing/feeds/eodhd/MSFT.US"
curl -fsS -H "$admin" -X PUT --json '{"interval":"DAILY"}' "$feed"
curl -fsS -H "$admin" "$feed"
curl -fsS -H "$admin" -X PUT --json '{"providerSymbol":"MSFT.US","enabled":false}' "$api/instruments/$id/fundamentals/eodhd"
curl -fsS -H "$admin" --json '{"code":"CAD","name":"Kanadischer Dollar","fxEnabled":true}' "$api/currencies"
curl -fsS -H "$admin" -X PUT --json '{"name":"Kanadischer Dollar","fxEnabled":false}' "$api/currencies/CAD"
```

`PUT /api/instruments/{id}` ersetzt die editierbaren Angaben vollständig. Sende alle Felder mit, die erhalten bleiben sollen. Wenn du `wkn` oder `ticker` weglässt, löscht der Dienst die jeweilige Angabe. ISIN, Krypto-Kürzel, Instrumententyp und Währungscode sind unveränderlich. Für einen anderen Handelsplatz, ein anderes Instrument, Symbol oder eine andere Handelswährung erstelle eine neue Notierung. Konfiguriere die Kursquelle separat über den Feed-Endpunkt. Pro Notierung und Anbieter ist höchstens eine Quelle aktiv. Manuelle Kurse können daneben bestehen. Der Dienst behält alte Kursreihen bei. Ein Anbietersymbol bleibt an seine Notierung gebunden. Bei Abhängigkeiten, Dubletten oder einer Sperre des betroffenen Bereichs liefert die API `409`. Für EODHD-Notierungen mit Historie verwende `interval: DISABLED`, für Währungen mit Historie `fxEnabled: false`. EUR bleibt die Basiswährung der EZB-Reihen.

## Release und Betrieb

- Verwende für Core, Web und Market Data dieselbe veröffentlichte Versionsnummer. Vergleiche nach dem Start die Labels `version` und `revision` der Metrik `market_data_build_info` unter `GET /api/metrics` mit Tag und Commit.
- Verwende eine eigene PostgreSQL-Datenbank und eine direkte Verbindung oder einen Pool mit fester Sitzungszuordnung. Eine Auftragssperre muss über mehrere Transaktionen hinweg auf derselben Datenbanksitzung bleiben. Ein Pool mit wechselnden Sitzungen pro Transaktion ist dafür ungeeignet.
- Starte zunächst eine Instanz. Verwende bei mehreren Instanzen dieselben aktiven Zeitpläne, Zeitzonen und Einstellungen. PostgreSQL koordiniert die Vergabe jedes Cron-Termins und schützt vor parallelen Abrufen im selben Bereich. Unterschiedliche Zeitpläne auf derselben Datenbank würden die gespeicherten Termine gegenseitig verändern.
- Beende vor einem Schemawechsel laufende Aufträge und alte Instanzen. Starte zuerst eine Instanz mit `sync --only catalog` oder `serve`. Der Dienst lehnt neuere Datenbankschemata ab. Ein älteres Image allein macht eine Migration nicht rückgängig. Prüfe vor dem Update die Wiederherstellung des bisherigen Datenbankstands.
- Beide Compose-Dateien gewähren dem Dienst 25 Sekunden zum Beenden. Er stoppt Zeitplan und Worker, protokolliert unterbrochene Abrufe und wartet bis zu 15 Sekunden auf laufende HTTP-Anfragen und Hintergrundarbeiten. Prüfe nach dem Start `/health` sowie die Auftragsübersicht. Unterbrochene Anbieterabrufe werden nicht automatisch wiederholt.
- Überwache `/api/status`, `/api/metrics` und den freien Platz für temporäre Exporte. Ein erfolgreicher Healthcheck bestätigt die Erreichbarkeit der Datenbank. Die Aktualität der Daten erkennst du an den Kursdaten und den letzten erfolgreichen Aufträgen.

## Entwicklung und Tests

Die [Datenbankreferenz](docs/schema.md) beschreibt Schlüssel, Beziehungen, Splitbereinigung und Aufträge. Der [Weg durch den Go-Code](docs/trace-a-price.md#wo-lässt-sich-das-im-code-nachvollziehen) verknüpft die wichtigsten Arbeitsschritte mit den zuständigen Paketen.

Go 1.26.12 oder neuer und eine eigene PostgreSQL-Datenbank mit direkter Verbindung verwenden. Das Binary liest die Prozessumgebung. Die lokale `.env` wird von Docker Compose geladen. Beim direkten Aufruf `DATABASE_URL` (PostgreSQL-URL oder pgx-Verbindungsparameter) und benötigte Schlüssel in der Shell setzen. Für die API gilt `MARKET_DATA_API_KEY`, für Anbieter gelten `EODHD_API_TOKEN` und `SEC_CONTACT`. Für ein getrenntes PostgreSQL-Passwort verwende `PGPASSWORD`.

```sh
go build -o market-data ./cmd/market-data
./market-data validate-config
./market-data serve
```

Der Standardpfad ist `config.yaml` im aktuellen Verzeichnis. Mit `--config` kannst du eine andere Datei wählen. Die Konfigurationsprüfung benötigt keine Datenbank und keine Anbieteraufrufe. `serve` und `sync` initialisieren die Datenbank mit den eingebetteten Migrationen. `import` und `export` setzen eine initialisierte Datenbank voraus. `sync_job` speichert Aufträge, `sync_run` die einzelnen Abrufe und deren Ergebnisse.

[contract.go](contract.go) bettet die OpenAPI-Datei in das Programm ein. Der Router verwendet die Parameter und JSON-Schemas der passenden Operation. Die Prüfungen für zusammengehörige Werte wie `provider` und `providerSymbol` stehen in [internal/api](internal/api/). Baue nach Vertragsänderungen das Binary bzw. Image neu.

**Weitere Datenanbieter** können die bestehenden Schnittstellen in [internal/collector](internal/collector/) für Kurse, Splits, Berichte oder Wechselkurse implementieren. Verwende [providerhttp](internal/providerhttp/client.go) für einzelne GET-Anfragen mit Timeout, Größenlimit und gesperrten Weiterleitungen. Die Anbieterpakete übernehmen Authentifizierung, Datenformat und Kontingente. So reserviert EODHD für jeden Wiederholungsversuch erneut Einheiten, während SEC seine Kontaktadresse mitsendet und Abrufe zeitlich begrenzt. Ergänze bei einer neuen Quelle auch die Zuordnung im Katalog, die Datenbankregeln, Konfiguration, Auftragsverarbeitung und die passenden Anbieterwerte in OpenAPI.

Ergänze Schemaänderungen nach dem Release als neue, fortlaufend nummerierte Goose-Migrationen unter [internal/postgres/migrations/](internal/postgres/migrations/). Verwende die nächste freie Nummer nach der letzten vorhandenen Migration. Bereits veröffentlichte Migrationen bleiben unverändert.

Alle folgenden Befehle laufen im Verzeichnis `market-data/`. Die Go-Tests prüfen Routen, Zugriffsrechte, Pfadparameter, Filter, Anfragetypen und Antworten aller Operationen gegen [OpenAPI](openapi.yaml). Die CI prüft außerdem mit `govulncheck` den Go-Code und mit Trivy das getestete Image. Core, Web und Market Data werden gemeinsam über einen Tag der Form `vX.Y.Z` veröffentlicht. Ohne `TEST_DATABASE_URL` überspringt der lokale Testlauf die PostgreSQL-Tests.

```sh
go vet ./...
go test -race ./...
```

Für Migrationen, manuelle Importe, Auftragsverarbeitung und Sperren brauchst du eine **separate Testdatenbank** mit dem Recht, Schemas anzulegen. Jeder Test erstellt sein eigenes Schema und entfernt es anschließend. Die CI stellt dafür PostgreSQL 17 bereit. Lokal kannst du eine bereits angelegte Testdatenbank verwenden.

```sh
TEST_DATABASE_URL='postgres://localhost/marketdata_test?sslmode=disable' go test -race -shuffle=on -count=1 ./...
```

Die CI prüft zusätzlich Splitverhältnisse mit generierten Eingaben. Der Benchmark arbeitet mit 10.000 Instrumenten und einer Million Kursen. Er prüft die Zeilenzahlen bei Katalogabgleich, Korrektur, Split, Rohdatenexport und letztem Kurs. Für den Benchmark muss `TEST_DATABASE_URL` gesetzt sein. Vergleiche Zeitmessungen nur unter vergleichbaren Bedingungen.

```sh
go test -run '^$' -fuzz '^FuzzSplitRatio$' -fuzztime=5s -parallel=2 ./internal/market
go test -run '^$' -bench '^BenchmarkCatalogDelta$' -benchtime=1x ./cmd/market-data
```

Der [Deployment-Test](../tests/integration/test_deployment.py) benötigt Python 3 und Docker Compose. Er baut das Image und startet ein eigenes Compose-Projekt mit PostgreSQL, zufälligen Testschlüsseln und deaktivierten Anbieterabrufen. Er prüft CLI-Vorschau, HTTP-Import, reguläres Beenden, Datenbestand nach einem Neustart, wiederholten Import, Status, Metriken und identische ZIP-Exporte. Anschließend entfernt er die Testcontainer und ihre Volumes. Die lokale `.env` wird dabei ignoriert.

```sh
python3 ../tests/integration/test_deployment.py -v Standalone
```

Anbieterreferenzen sind die [EODHD-Dokumentation](https://eodhd.com/financial-apis/api-for-historical-data-and-volumes) und die [EZB-Abfragebeispiele](https://data.ecb.europa.eu/help/api/data-examples).
