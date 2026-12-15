# Market Data

Der eigenständige Go-Dienst speichert Tageskurse von EODHD und Euro-Referenzkurse der EZB in einer eigenen PostgreSQL-Datenbank. Optional lädt er Unternehmensprofile und Finanzkennzahlen von SEC EDGAR und EODHD. Über die REST-API kannst du den Katalog verwalten und gespeicherte Marktdaten lesen. Für den manuellen Import in Stockify gibt es einen gemeinsamen ZIP-Export. Der Dienst benötigt weder eine Stockify-Installation noch Zugriff auf deren Datenbank.

## Betrieb mit Stockify

Das [Compose-Profil `market-data`](../docs/installation.md#market-data-aktivieren) startet den Dienst aus dem Stockify-Hauptverzeichnis. Es verwendet den vorhandenen PostgreSQL-Container mit der eigenen Datenbank `marketdata`. In der [Entwicklung](../docs/development.md#lokaler-stack) gilt derselbe Login wie für Core (`stockify`). Beim Self-Hosting gilt die separate Rolle `marketdata`. Zugangsdaten und Dateipfade stehen in der [Stockify-Konfiguration](../docs/configuration.md#market-data). Das optionale lokale Archiv liegt im Volume `market_data_archive`. Core und Web benötigen den Dienst nicht und rufen ihn nicht automatisch auf.

## Eigenständiger Betrieb

Die folgenden Befehle laufen im Verzeichnis `market-data/`. Die dortige Compose-Datei startet den Go-Dienst mit einem eigenen PostgreSQL-Container. [config.yaml](config.yaml) und die [Startdaten](init/) sind sofort einsatzbereit. Kopiere bei der Ersteinrichtung nur die Vorlage für die Zugangsdaten.

```sh
cp .env.example .env
```

Trage in der lokalen `.env` getrennte Zugangsdaten ein.

| Variable | Verwendung |
| --- | --- |
| `POSTGRES_PASSWORD` | Passwort für die neue PostgreSQL-Datenbank. Wird beim Erstellen des Volumes gesetzt. |
| `MARKET_DATA_API_KEY` | Eigener Schlüssel für Lesezugriffe. Beispielsweise mit `openssl rand -hex 32` erzeugen. |
| `MARKET_DATA_ADMIN_KEY` | Optionaler separater Schlüssel zum [Verwalten der Stammdaten](#stammdaten-per-api-verwalten). Ohne diesen Schlüssel bleibt die API schreibgeschützt. |
| `MARKET_DATA_INIT_DIR` | Optionaler Hostordner für die Startdateien, standardmäßig `./init`. |
| `EODHD_API_TOKEN` | Anbieterschlüssel. Für die Tageskurse von Apple und Amazon in der Vorlage kann der öffentliche Testwert `demo` verwendet werden. |
| `SEC_CONTACT` | Kontakt-E-Mail für SEC EDGAR, nur für SEC-Abrufe erforderlich. |

```sh
docker compose up --build --wait
curl -fsS http://127.0.0.1:8081/health/ready
docker compose exec market-data market-data sync
```

Der letzte Befehl startet die konfigurierten Abrufe sofort. Ohne ihn wartet der Dienst auf die geplanten Termine. Für den alleinigen Betrieb mit der EZB setze `providers.eodhd.enabled` auf `false`. Der EZB-Abruf braucht keinen Anbieterschlüssel.

Der Hostport ist mit `MARKET_DATA_PORT` einstellbar. Compose bindet die API lokal an 127.0.0.1. Der Container erwartet `server.port: 8080`. PostgreSQL hat keinen veröffentlichten Port. Die Volumes `database` und `archive` bleiben bei `docker compose down` erhalten.

## Einmalige Initialisierung

Beim ersten `serve` oder `sync` importiert der Dienst die Startdaten aus dem Ordner `init/` neben der YAML-Datei in PostgreSQL. Die mitgelieferten Beispiele enthalten Apple und Amazon sowie EUR, USD, GBP und CHF. Beide CSV-Dateien dürfen für einen leeren Start nur die Kopfzeile enthalten. EUR bleibt immer als Basiswährung vorhanden.

- [init/currencies.csv](init/currencies.csv) enthält `code,name,fx_enabled`. Bei `true` berücksichtigt die EZB-Synchronisierung die Fremdwährung. Bis zu 50 Fremdwährungen können gleichzeitig aktiv sein.
- [init/instruments.csv](init/instruments.csv) enthält Instrumente, Unternehmen und Notierungen. Zusätzliche Handelswährungen legt der Erstimport mit deaktiviertem EZB-Abruf an. Dasselbe gilt für neue Berichtswährungen beim Fundamentaldatenabruf.

Der Dienst speichert den erfolgreichen Import zusammen mit den Daten in einer Transaktion. Bei einem Fehler kannst du die Datei korrigieren und den Start wiederholen. Danach liest der Dienst für alle Abrufe die Datenbank. Änderungen an den CSV-Dateien wirken sich nur auf neue Installationen aus. Auch nach dem Löschen des letzten Instruments bleibt der Katalog leer.

**Beim Update** bleiben vorhandene Instrumente, Notierungen, Aktivierungen und Kursreihen erhalten. Sobald Instrumente vorhanden sind, überspringt der Dienst die Beispielinstrumente. Er übernimmt die Währungsliste beim ersten Start der neuen Version. Übertrage dafür eigene Werte aus `sync.fx.currencies` vor dem Update in `init/currencies.csv`. Entferne `sync.fx.currencies`, `instruments` und `instruments_file` aus eigenen YAML-Dateien. Ersetze den bisherigen Dateipfad `MARKET_DATA_INSTRUMENTS_FILE` durch den Ordner `MARKET_DATA_INIT_DIR`. Bereits gespeicherte Profilwerte behalten Vorrang vor Anbieterdaten.

Um die Datenbank ohne Kursabruf und ohne Anbieterschlüssel zu initialisieren, kannst du auch diesen Befehl verwenden. Bei einer bereits initialisierten Datenbank ändert er keine Stammdaten.

```sh
docker compose run --rm market-data sync --only catalog
```

Die Vorlagen werden versioniert und in das Image kopiert. Für persönliche Startdaten verwende einen separaten, von Git ausgeschlossenen Ordner und setze `MARKET_DATA_INIT_DIR` in der jeweiligen `.env`. Compose bindet diesen Ordner schreibgeschützt unter `/app/init` ein.

### Instrumente in der Startdatei

Für eine Notierung reichen `isin,symbol,exchange,currency`. Die beiden Spalten `provider,provider_symbol` sind optional. Trage beide Werte ein, wenn der Dienst Kurse abrufen soll. Für ein Instrument ohne Notierung kannst du `symbol,exchange,currency` gemeinsam weglassen oder leer lassen. Für eine Aktie mit SEC-Zuordnung genügt etwa `isin,name,organization_name,sec_cik`. Bis zum ersten erfolgreichen Profilabruf dient das Symbol als Name. Wenn du keinen Namen vorgibst, lade das Profil am besten vor dem ersten Stockify-Import. Stockify behält einen bereits vergebenen Instrumentennamen bei. Die bisherige Form mit `name` und `kind` bleibt gültig.

```csv
isin,symbol,exchange,currency,provider,provider_symbol
US0378331005,AAPL,XNAS,USD,eodhd,AAPL.US
US0231351067,AMZN,XNAS,USD,eodhd,AMZN.US
```

Die CSV verwendet UTF-8 und Kommas. Setze Namen mit Komma in doppelte Anführungszeichen. Die Spalten dürfen in anderer Reihenfolge stehen. `exchange` ist der vierstellige MIC des Handelsplatzes. Prüfe, dass die Handelswährung und das Anbietersymbol zur Notierung passen.

`kind` gibt den Wertpapiertyp für Stockify an. Erlaubt sind `STOCK`, `ETF`, `BOND_ETF`, `FUND`, `ETC` und `CRYPTO`. Bei fehlender Spalte oder leerem Wert gilt `STOCK`. Prüfe vor dem ersten Export insbesondere die Typen vorhandener Fonds und ETFs. Alle Notierungen derselben ISIN müssen in Name und Typ übereinstimmen.

### Optionale Stammdaten

Manuelle Profilfelder haben Vorrang. Beim [Fundamentaldatenabruf](#unternehmensprofile-und-berichte) ergänzt der Dienst fehlende Werte und speichert die Angaben jedes Anbieters separat. Er schreibt nichts in die CSV zurück. Die Vorlage enthält die SEC-Kennungen von [Apple](https://www.sec.gov/Archives/edgar/data/320193/0000320193-26-000026-index.html) und [Amazon](https://www.sec.gov/Archives/edgar/data/1018724/0001018724-26-000004-index.html). Branchen, Sektoren und Beschreibungen sind editierbare Beispiele.

| CSV-Spalten | Bedeutung |
| --- | --- |
| `organization_name`, `sec_cik` | Name des Unternehmens und optionale SEC-Kennung. Der Dienst ergänzt führende Nullen auf zehn Stellen. Für Unternehmensangaben ist der Name erforderlich. |
| `organization_country_code`, `industry_name`, `organization_description`, `website` | Sitzland, Branche, Unternehmensbeschreibung und Webadresse. Die Website ist nur über die REST-API verfügbar. |
| `country_code`, `sector_code`, `description` | Land, Sektor und Beschreibung des Instruments. Verwende die Länder- und Sektorcodes des Zielkatalogs, z. B. `US` und `TECHNOLOGY`. |
| `benchmark`, `expense_ratio_pct`, `distribution`, `replication` | Nur für `FUND`, `ETF` und `BOND_ETF`. Die Kostenquote ist ein Prozentsatz wie `0.20` mit bis zu fünf Nachkommastellen. Als Ertragsverwendung gilt `ACCUMULATING` oder `DISTRIBUTING`. |

Bei mehreren Notierungen derselben ISIN genügt das vollständige Profil in einer Zeile. Lasse die Profilfelder der übrigen Zeilen leer oder trage dieselben Werte ein. Mehrere Aktienklassen können sich ein Unternehmen teilen. Wiederhole dafür den exakten `organization_name` bei jeder ISIN. Widersprüche bei Profilen oder SEC-Kennungen brechen den Erstimport ab.

## Zeitplanung

[config.yaml](config.yaml) enthält die Zeitpläne und Betriebsparameter. `validate-config` prüft die YAML-Datei und beide Startdateien ohne Datenbankzugriff. Erstelle den Container nach Änderungen an den Zeitplänen neu.

```sh
docker compose run --rm --no-deps market-data validate-config
docker compose up -d --force-recreate market-data
```

| Abschnitt | Standard in der Vorlage | Bedeutung |
| --- | --- | --- |
| `sync.prices` | täglich 22:30 UTC | Tageskurse aller aktiven EODHD-Kursquellen |
| `sync.fundamentals` | deaktiviert, Sonntag 05:00 UTC | Unternehmensprofile und Berichte für Aktien |
| `sync.fx` | Montag bis Freitag 16:15 UTC | EZB-Referenzkurse für USD, GBP und CHF |
| `initial_history_days` | 365 | Anfängliche Historie je neuer Reihe in Kalendertagen |
| `overlap_days` | 14 | Vorlauf ab dem letzten gespeicherten Datum, um Korrekturen zu übernehmen |
| `scheduler.timezone` | UTC | Zeitzone für die fünfstelligen Cron-Ausdrücke |

Bei gleicher Startminute laufen die Aufgaben nacheinander. Bei Ausfall eines Anbieters kann die andere Quelle weiterhin aktualisiert werden. Der nächste Lauf holt fehlende Tage ab dem zuletzt gespeicherten Datum nach. Es werden keine Kurse für fehlende Handelstage erfunden.

```sh
docker compose exec market-data market-data sync --only fx
docker compose exec market-data market-data sync --only prices
docker compose exec market-data market-data sync --symbol AAPL.US --from 2025-01-02 --to 2025-01-07
docker compose logs -f market-data
```

`sync --symbol` begrenzt nur den Kursabruf. `sync --only fx` lässt die Instrumente in der Datenbank unverändert. `sync.prices.enabled: false` schaltet den automatischen Zeitplan ab, manuelle Abrufe bleiben bei aktiviertem EODHD möglich. `sync.fx.enabled` aktiviert die EZB-Datenquelle.

EODHD-Anfragen umfassen bis zu 730 Kalendertage. Das Tageslimit gilt pro UTC-Tag, das Minutenlimit für die letzten 60 Sekunden. Wiederholungen zählen ebenfalls. Bei temporären Verbindungsfehlern gibt es bis zu drei EODHD-Versuche. Sperrzeiten bleiben über Neustarts erhalten. Bei knappen Kontingenten kommen länger nicht bearbeitete Reihen zuerst dran. Die EZB wird für die konfigurierten Währungen gemeinsam in Abschnitten von bis zu 366 Tagen abgefragt.

## Unternehmensprofile und Berichte

Die Vorlage lässt `sync.fundamentals.enabled` ausgeschaltet. Du kannst einen einzelnen Abruf auch ohne Zeitplan starten. Bei gemeinsamem Betrieb im Stockify-Hauptverzeichnis verwende `MARKET_DATA_SEC_CONTACT` und `MARKET_DATA_EODHD_API_TOKEN` in der dortigen `.env`. Im eigenständigen Stack heißen sie `SEC_CONTACT` und `EODHD_API_TOKEN`. Erstelle den Container nach Änderungen an den Umgebungsvariablen neu.

Für einen ersten Test mit der SEC trage deine Kontakt-E-Mail ein. Mit `organization_name` und `sec_cik` genügt eine Aktie ohne Notierung. Für einen reinen SEC-Betrieb setze `providers.eodhd.enabled` und `sync.fx.enabled` auf `false` und wähle `[sec]` für `sync.fundamentals.providers`. Dafür brauchst du keinen EODHD-Schlüssel. Die folgenden Befehle gelten im Verzeichnis `market-data/`.

```sh
docker compose up -d --build --wait market-data
docker compose exec market-data market-data sync --only fundamentals --provider sec --isin US0231351067
docker compose exec market-data market-data export --dataset reports --format csv --output /tmp/reports.csv
```

Für EODHD wähle stattdessen `--provider eodhd`. Das erfordert einen Schlüssel mit Zugriff auf die [Fundamentaldaten](https://eodhd.com/financial-apis/stock-etfs-fundamental-data-feeds). Profil und Berichte werden gemeinsam geladen. Pro Versuch reserviert der Dienst **zehn Einheiten** vom selben [Tagesbudget](https://course.eodhd.com/lessons/api-what-a-call-costs) wie für Tageskurse. Eine Kursanfrage kostet eine Einheit. Das Minutenlimit zählt HTTP-Anfragen. Bei der Standardgrenze von 20 Einheiten können zwei Fundamentaldatenabrufe bereits das Tagesbudget ausschöpfen. Lege den Zeitplan passend zum Kursabruf und deinem Tarif fest.

Für regelmäßige Abrufe ändere den vorhandenen Abschnitt unter `sync` in `config.yaml` und erstelle den Dienst neu. Das Beispiel lädt sonntags die letzten fünf Jahre aus der SEC.

```yaml
sync:
  fundamentals:
    enabled: true
    cron: "0 5 * * 0"
    providers: [sec]
    history_years: 5
```

- `providers` unterstützt `[sec]`, `[eodhd]` oder beide. `sync --only fundamentals` verwendet die Liste, `--provider` beschränkt den manuellen Lauf auf eine Quelle. Ein normaler `sync` ohne Filter berücksichtigt Fundamentaldaten nur bei aktiviertem Zeitplan.
- Der Dienst plant jeden Anbieter je Aktie einmal. `--isin` wählt eine einzelne Aktie aus. Alternativ filtert `--symbol` nach dem vollständigen Anbietersymbol. EODHD verwendet die eigene Zuordnung am Instrument. Fehlt diese, gilt wie bisher das erste aktive EODHD-Kurssymbol. Eine explizit deaktivierte Zuordnung verhindert diesen Rückgriff. Die Historie umfasst 1 bis 20 Jahre, soweit verfügbar. Die Optionen `--from` und `--to` gelten bei Fundamentaldaten nur für den Export.
- [SEC EDGAR](https://www.sec.gov/search-filings/edgar-application-programming-interfaces) verwendet die vorhandene CIK. Ohne Kennung sucht der Dienst nur bei US-ISIN und `.US`-Symbol nach einem eindeutigen Ticker. Für andere Unternehmen trage `organization_name` und `sec_cik` ein. Mehrere Aktienklassen teilen sich den Abruf pro CIK. Der Dienst sendet die Kontaktadresse im User-Agent und wartet mindestens 200 ms zwischen zwei SEC-Anfragen eines Laufs.
- Die SEC liefert unter anderem den Namen und die Branche. EODHD kann auch Beschreibung, Website, Sektor und Land ergänzen. Bei mehreren Quellen haben manuelle Werte für dasselbe Feld Vorrang vor EODHD und SEC. Widersprüchliche Identitäten führen zu einem Fehler. Prüfe bei fehlender Zuordnung die ISIN, das Anbietersymbol und die CIK.
- Die Berichte enthalten je nach Quelle Umsatz, operatives Ergebnis, Nettoergebnis, Bilanzsumme, freien Cashflow und Gewinn je Aktie. Gespeichert werden strukturierte Kennzahlen. Quellen, Berichtswährungen und Perioden bleiben getrennt. Fehlende Werte bleiben leer.
- Die SEC-Auswertung berücksichtigt 10-K, 20-F, 40-F und 10-Q einschließlich Änderungen. Sie ordnet die Werte dem jeweiligen Einreichungsdatum und Periodenende zu. Aus kumulierten Zahlen werden nur vergleichbare additive Quartalswerte abgeleitet. EODHD-Quartale werden anhand des Geschäftsjahresendes bestimmt. Bei unklarer Zuordnung entfällt das Quartal.
- Jeder erfolgreiche Abruf speichert Profil und Berichte gemeinsam. Wiederholungen aktualisieren geänderte Kennzahlen. Unveränderte Berichte behalten ihren Änderungszeitpunkt. Der optionale Archivordner umfasst weiterhin nur Wertpapier- und Wechselkurse.

## Manueller Import in Stockify

```sh
docker compose exec market-data market-data export --output /tmp/market-data.zip
docker compose cp market-data:/tmp/market-data.zip ./market-data.zip
```

In Stockify unter **Einstellungen → Admin → Import & Export** das ZIP auswählen, die Vorschau prüfen und bestätigen. Der kombinierte Export enthält unter `stockify-data/` die folgenden Dateien.

| Datei | Inhalt |
| --- | --- |
| `currencies.csv` | Verwendete Währungen aus Notierungen, Kursen, Berichten und Wechselkursen. Fehlt der Name, dient der Code als Name. |
| `instruments.csv` | Eine Zeile je ISIN mit Symbol, Name, Typ, Währung, optionalen Profilfeldern sowie `eodhd_symbol` und `eodhd_currency` für den aktiven Anschluss. Stockify kann damit neue Instrumente vor den Kursen anlegen. |
| `organizations.csv` | Ein Eintrag je zugehörigem Unternehmen, sofern vorhanden. |
| `exchanges.csv` | Die Handelsplätze der exportierten Kurse, sofern vorhanden. |
| `prices.csv` | Tageskurse mit Handelsplatz und Anbieterschlüssel, z. B. `XNAS` und `EODHD.AMZN.US`. Große Dateien werden in nummerierte Teile aufgeteilt. |
| `reports.csv` | Jahres- und Quartalsberichte je ISIN, Quelle und Währung. Vor dem ersten Abruf enthält die Datei nur die Kopfzeile. |
| `fx_rates.csv` | Wechselkurse in Euro je Fremdwährungseinheit |

Alle Dateien des kombinierten ZIPs stammen aus demselben Datenbankstand. Eine Notierung ohne Kursquelle erscheint mit leerem `eodhd_symbol`. Bei Aktien ohne Notierung verwendet der Export die ISIN als Symbol und die Währung des jüngsten Berichts. Ohne Notierung und ohne Bericht fehlt die für Core erforderliche Währung. Solche Instrumente bleiben im lokalen Katalog. Bei mehreren Notierungen liefert die zuerst gespeicherte passende aktive Notierung Symbol und Währung. Auch Kurse deaktivierter Notierungen behalten ihre Stammdaten. Ein vollständiger Export enthält zusätzlich aktive Instrumente ohne Kurse. Stockify kann bereits ohne Kursdaten den EODHD-Anschluss für manuelle Abrufe anlegen. Die erste Kurszeile ergänzt den Handelsplatz (MIC). Vorhandene Anschlüsse bleiben bestehen. Der Import aktiviert keinen automatischen Abruf in Stockify.

Mit `--updated-since 2026-01-01T00:00:00Z` bzw. `updatedSince` in der API enthält das ZIP auch geänderte Instrumente, Notierungen und Unternehmensprofile ohne neue Kurse oder Berichte. Unveränderte Anbieterprofile lösen keinen erneuten Export aus. Mit `from` oder `to` liefert der Export nur Stammdaten zu den ausgewählten Kursen und Berichten. Löschungen werden nicht übertragen. Der separate Export `prices.zip` setzt bereits vorhandene Instrumente voraus.

**Kursrichtung**. Die EZB liefert Einheiten der Fremdwährung je Euro. Datenbank und JSON-API verwenden diese Originalrichtung mit expliziter Basis- und Zielwährung. Für Stockify wird beim CSV- und ZIP-Export der Kehrwert auf bis zu 18 Nachkommastellen gerundet. Bei einem Beispielkurs von 1,25 USD je EUR steht in `eur_per_unit` somit 0,8. Die Quelle ist `ECB`.

**Erneuter Import**. Hat Stockify eine ISIN bereits ohne Unternehmensprofil angelegt, kannst du das vollständige ZIP erneut importieren. Stockify ergänzt fehlende Profilangaben und behält vorhandene Einträge bei. Prüfe bei einem abweichenden Unternehmen zuerst die Zuordnung. Das kombinierte ZIP enthält `source_updated_at` für EODHD-Tageskurse und EZB-Wechselkurse. Ab Core-Migration V36 korrigiert ein neuerer Zeitstempel einen früheren versionierten Import derselben Reihe am selben Tag. Ältere Pakete, lokale Änderungen und bestehende Kurse ohne Zeitstempel bleiben geschützt. Einzelne CSVs und `prices.zip` behalten ihr bisheriges Format. Aktualisiere Core vor dem Import eines neuen kombinierten ZIPs.

| CLI-Optionen für `export` | Ausgabe |
| --- | --- |
| Ohne Optionen | `market-data.zip` mit Stammdaten, Berichten, Tageskursen und Wechselkursen |
| `--dataset instruments --format csv` | `stockify-instruments.csv` |
| `--dataset organizations --format csv` | `stockify-organizations.csv` |
| `--dataset reports --format csv` | `reports.csv` |
| `--dataset prices` | `prices.zip` nur mit Wertpapierkursen |
| `--format csv` | `prices.csv` |
| `--dataset fx --format csv` | `fx-rates.csv` |

`--from` und `--to` grenzen den Zeitraum inklusive beider Tage ein. Beim kombinierten Export wirkt `--isin` auf Instrumente, Unternehmen, Berichte und Wertpapierkurse und `--currency` nur auf die Wechselkurse. Bei Docker über `--output` einen beschreibbaren Pfad wie `/tmp/market-data.zip` angeben. Die CLI schützt die YAML-Datei und beide Startdateien vor Überschreiben. Der Stockify-Export und die Instrumentenliste für Market Data haben unterschiedliche Spalten.

## REST-API

Die [OpenAPI-Datei](openapi.yaml) verwendet `http://127.0.0.1:8081` als Serveradresse. Der Präfix `/api/v1` ist bereits in den API-Pfaden enthalten. Bei einem abweichenden `MARKET_DATA_PORT` passe den Port im API-Client an. Setze für diese Beispiele `MARKET_DATA_API_KEY` in der aufrufenden Shell auf denselben Wert wie in der Compose-Konfiguration.

```sh
api=http://127.0.0.1:8081/api/v1
curl -fsS -H "Authorization: Bearer $MARKET_DATA_API_KEY" "$api/reports?isin=US0231351067&limit=10"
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
| `/api/v1/organizations`, `/api/v1/organizations/{id}` | Alle Unternehmen. Die Liste lässt sich über `isin` filtern. |
| `/api/v1/currencies`, `/api/v1/currencies/{code}` | Währungscode, Name und Status des EZB-Abrufs |
| `/api/v1/listings`, `/api/v1/listings/{id}` | Notierungen mit Handelsplatz, Währung und `feeds` mit Anbieter, Symbol und Aktivierungsstatus |
| `/api/v1/listings/{id}/prices` | Tageskurse einer Notierung |
| `/api/v1/listings/{id}/prices/latest` | Jüngster passender Tageskurs |
| `/api/v1/reports` | Finanzkennzahlen, jüngstes Periodenende zuerst, optional nach ISIN gefiltert |
| `/api/v1/exports/reports.csv` | Berichte im Stockify-Format |
| `/api/v1/prices` | Tageskurse aller passenden Notierungen |
| `/api/v1/fx-rates` | EZB-Referenzkurse in Originalrichtung |
| `/api/v1/exports/market-data.zip` | Gemeinsames Stockify-Archiv |
| `/api/v1/exports/instruments.csv`, `/api/v1/exports/organizations.csv` | Einzelne Stammdatentabellen im Stockify-Format |
| `/api/v1/exports/prices.csv`, `/api/v1/exports/prices.zip` | Nur Wertpapierkurse |
| `/api/v1/exports/fx-rates.csv` | Wechselkurse in EUR je Einheit |

Kurs- und Berichtsabfragen sowie Exporte akzeptieren inklusive Datumsgrenzen `from` und `to` im Format YYYY-MM-DD. `updatedSince` filtert inklusive nach dem Änderungszeitpunkt in RFC 3339. Für Berichte beziehen sich Datumsgrenzen auf das Periodenende. Die Listen der Tageskurse, Wechselkurse und Berichte liefern standardmäßig 1.000, maximal 10.000 Zeilen je Anfrage. Für die nächste Seite `offset` erhöhen. Bei parallelen Änderungen können sich Seitengrenzen verschieben.

Dezimalwerte werden als Strings ohne Gleitkommarundung übertragen. Die Ausgabe unterscheidet fehlendes Volumen von null gehandelten Stücken. ZIP und CSV werden vor dem Download temporär erzeugt. Das Limit beträgt 512 MiB pro Download und 4 GiB entpackt. Bei HTTP 422 den Zeitraum verkleinern.

### Stammdaten per API verwalten

Setze für Schreibzugriffe `MARKET_DATA_ADMIN_KEY` in der jeweiligen `.env` und erstelle den Container neu. Erzeuge dafür einen eigenen Wert mit `openssl rand -hex 32`. Der Admin-Schlüssel erlaubt Lesen und Schreiben. `MARKET_DATA_API_KEY` erlaubt weiterhin nur Lesen. Verwende den Admin-Schlüssel für die folgenden Beispiele auch in der aufrufenden Shell.

| Ressource unter `/api/v1` | Pfad zum Eintrag | Verwendung |
| --- | --- | --- |
| `/currencies` | `/currencies/{code}` | Handelswährung anlegen und EZB-Abruf mit `fxEnabled` steuern |
| `/organizations` | `/organizations/{id}` | Unternehmen einschließlich CIK, Land, Branche und Website verwalten |
| `/instruments` | `/instruments/{id}` | Wertpapier mit ISIN und Name anlegen, optional mit `organizationId` verknüpfen |
| `/listings` | `/listings/{id}` | Instrument über `instrumentId` mit Handelsplatz, Symbol und vorhandener Währung verbinden |

`POST` auf die Sammlung liefert `201` mit `Location` und der erzeugten ID bzw. dem Währungscode. `GET` liest Sammlung oder Eintrag. `PUT` ersetzt die Eingabefelder eines Eintrags vollständig. Ausgelassene optionale Felder werden geleert oder erhalten ihren Standardwert. `DELETE` entfernt ungenutzte Einträge. Beide Änderungen liefern `204`.

Kursquellen und Fundamentaldaten lassen sich getrennt über zwei Admin-Endpunkte mit `PUT` verwalten. Beide erwarten `providerSymbol` und optional `enabled` (Standard `true`). Derzeit ist `eodhd` als Anbieter verfügbar. Die SEC-Kennung wird am Unternehmen gepflegt.

| Pfad unter `/api/v1` | Wirkung |
| --- | --- |
| `/listings/{id}/feeds/eodhd` | Kursquelle einer Notierung setzen. `GET /listings/{id}` zeigt sie in `feeds`. |
| `/instruments/{id}/fundamentals/eodhd` | Eigenes Symbol für Fundamentaldaten einer Aktie setzen. `GET /instruments/{id}` zeigt die Zuordnung in `fundamentals`. |

Dieses Beispiel benötigt `jq`. Die neue Aktie ist nach dem ersten Aufruf im Katalog sichtbar. Ihre aktive Notierung wird beim nächsten Kursabruf und beim vollständigen Stockify-Export berücksichtigt. Für zusätzliche Symbole kann ein eigener EODHD-Schlüssel erforderlich sein.

```sh
api=http://127.0.0.1:8081/api/v1
admin="Authorization: Bearer $MARKET_DATA_ADMIN_KEY"
id=$(curl -fsS -H "$admin" --json '{"isin":"US5949181045","name":"Microsoft","kind":"STOCK"}' \
  "$api/instruments" | jq -er '.id')
listing=$(curl -fsS -H "$admin" --json "{\"instrumentId\":$id,\"symbol\":\"MSFT\",\"exchange\":\"XNAS\",\"currency\":\"USD\"}" \
  "$api/listings" | jq -er '.id')
curl -fsS -H "$admin" -X PUT --json '{"providerSymbol":"MSFT.US"}' "$api/listings/$listing/feeds/eodhd"
curl -fsS -H "$admin" -X PUT --json '{"providerSymbol":"MSFT.US","enabled":false}' "$api/instruments/$id/fundamentals/eodhd"
curl -fsS -H "$admin" --json '{"code":"CAD","name":"Kanadischer Dollar","fxEnabled":true}' "$api/currencies"
curl -fsS -H "$admin" -X PUT --json '{"name":"Kanadischer Dollar","fxEnabled":false}' "$api/currencies/CAD"
```

ISIN und Währungscode sind unveränderlich. Für einen anderen Handelsplatz, ein anderes Instrument, Symbol oder eine andere Handelswährung erstelle eine neue Notierung. Wie bisher kannst du `providerSymbol` und `enabled` direkt in der Notierung für EODHD angeben. Ohne `providerSymbol` bleiben vorhandene Kursquellen unverändert. Der Dienst behält alte Kursreihen bei. Ein Anbietersymbol bleibt an seine Notierung gebunden. Bei Abhängigkeiten, Dubletten oder während einer Synchronisierung liefert die API `409`. Für Notierungen mit Historie verwende `enabled: false`, für Währungen mit Historie `fxEnabled: false`. EUR bleibt die Basiswährung.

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
