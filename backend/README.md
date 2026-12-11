# Stockify-Backend

Quarkus 3.40.2 mit Java 25, PostgreSQL 17 und Flyway. Das Backend verwaltet getrennte EUR-Depots pro Konto. Docker Compose veröffentlicht die API und PostgreSQL auf der lokalen Loopback-Adresse.

## Start und Konfiguration

Der [Compose-Schnellstart](../README.md#mit-docker-compose-starten) startet die gesamte Anwendung. Für die lokale Frontend-Entwicklung genügen `docker compose up -d --build db backend` und der [Nuxt-Entwicklungsserver](../docs/entwicklung.md). Flyway migriert die Datenbank. Das benannte Volume `stockify_data` hält die Daten zwischen Containerstarts. Bei einer neuen Installation erhält das erste Konto die Rolle `ADMIN` und ein eigenes leeres Depot. Weitere Registrierungen erhalten `USER` und je ein eigenes leeres Depot. Bestehende Konten öffnen bei der Anmeldung ihr zugeordnetes Depot.

- [Swagger UI](http://127.0.0.1:8080/q/swagger-ui/) und [OpenAPI](http://127.0.0.1:8080/q/openapi)
- [Bereitschaftsprüfung](http://127.0.0.1:8080/q/health/ready) mit Datenbankprüfung
- `STOCKIFY_DB_PASSWORD` setzt das lokale Datenbankpasswort bei der erstmaligen Erstellung des Volumes.
- `STOCKIFY_API_PORT` ändert den veröffentlichten Host-Port und `STOCKIFY_CORS_ORIGINS` die erlaubten Frontend-Ursprünge.
- `STOCKIFY_AUTH_SECURE_COOKIE=true` verlangt HTTPS für die Sitzungscookies. Im lokalen HTTP-Betrieb bleibt der Standard `false`.

## REST-API

Alle fachlichen Endpunkte beginnen mit `/api/v1`. Nach Anmeldung oder Registrierung liefert `/auth/me` die Standard-Depot-ID des Kontos. Verwende diese für `{portfolioId}`. Browser- und CLI-Clients senden für Änderungen `X-Stockify-Request: 1` sowie das HttpOnly-Sitzungscookie. Der Marktdatenabgleich verwendet seine eigene Bearer-Authentifizierung.

| Methode und Pfad | Funktion |
|---|---|
| `POST /auth/register`, `POST /auth/login` | Konto erstellen oder anmelden |
| `GET /auth/me`, `POST /auth/logout` | Angemeldetes Konto lesen oder Sitzung beenden |
| `GET`, `POST /portfolios` | Depots auflisten oder anlegen |
| `GET /portfolios/{portfolioId}` | Depot und Basiswährung lesen |
| `GET`, `POST /portfolios/{portfolioId}/transactions` | Buchungen filtern oder manuell erfassen |
| `GET`, `DELETE /portfolios/{portfolioId}/transactions/{id}` | Buchung lesen oder aus dem aktiven Buch ausbuchen |
| `POST /portfolios/{portfolioId}/imports/preview` | Normalisierte Buchungen prüfen |
| `GET`, `POST /portfolios/{portfolioId}/imports` | Importläufe abrufen oder einen Import speichern |
| `GET /portfolios/{portfolioId}/summary` | Cash, Positionen, FIFO-Ergebnisse und Bewertung zum Stichtag |
| `GET /portfolios/{portfolioId}/history?from=2025-12-31&to=2026-03-31` | Tägliche Depotwerte mit Rendite, Drawdown und Kennzeichnung von Datenlücken |
| `GET /portfolios/{portfolioId}/reports` | Jahresvergleich mit Stichtagsvermögen, Wertänderung, Ein- und Auszahlungen, Kursgewinn/-verlust, Rendite und Steuern |
| `GET /portfolios/{portfolioId}/reports/{year}` | Gebuchte Jahres- und Monatsergebnisse mit realisierten Trades |
| `GET`, `POST /instruments` | Instrumente abfragen oder als Admin erfassen |
| `GET /instruments/{id}` | Instrument lesen |
| `GET`, `POST /instruments/{id}/prices` | Gemeinsame Kursreihen lesen. Admins können manuelle und Anbieterkurse speichern. |
| `GET`, `POST /instruments/{id}/fundamentals` | Jahres- und Quartalskennzahlen lesen oder als Admin speichern |
| `POST /instruments/{id}/fundamentals/import-preview` | Unternehmenszahlen vom Anbieter abrufen und als Admin prüfen |
| `POST /instruments/{id}/fundamentals/import` | Als Admin ausgewählte Berichte aus der Vorschau speichern |
| `GET /admin/market-data`, `GET`, `POST /admin/market-data/run` | Als Admin Datenstand prüfen, Sammelabruf starten und verfolgen |
| `GET`, `POST /instruments/{id}/market-sync` | Status und manueller EODHD-Abgleich für konfigurierte Instrumente |
| `GET /portfolios/{portfolioId}/watchlist` | Beobachtete Instrumente abrufen |
| `PUT`, `DELETE /portfolios/{portfolioId}/watchlist/{instrumentId}` | Instrument auf die Watchlist setzen oder entfernen |

Geldbeträge, Kurse und Stückzahlen werden als Dezimalstrings übertragen, etwa `"123.45"`. Die Buchungsbeträge sind positiv und der Buchungstyp bestimmt das Vorzeichen. Beim Split beschreibt die Stückzahl eine vorzeichenbehaftete Bestandsänderung. Gebühren sind eigene Buchungen oder Teil einer Handelsbuchung. Der Import erwartet normalisierte JSON-Daten und die Rohdatei bleibt im Browser.

## Datenmodell und Berechnung

- `portfolio` bestimmt die Basiswährung. `instrument` verwaltet Stammdaten mit eindeutiger ISIN, soweit vorhanden.
- `ledger_entry` ist die Quelle für den Buchungsbestand, mit stabiler Sequenz, Buchungsdatum, optionaler Uhrzeit, Referenz, Quelle und Importherkunft. Das Löschen markiert den Datensatz als ausgebucht.
- `import_batch` protokolliert jeden abgeschlossenen Import. Ein Import prüft Referenzen beim Speichern erneut und legt neue Buchungen in einer Transaktion an. Ein widersprüchlicher Trade sperrt auch seine zugehörige Steuerbuchung im selben Importlauf.
- `market_price` speichert eine Beobachtung je Feed und Tag. Die Notierung bestimmt Handelsplatz und Währung. `watchlist` verbindet Depots mit beobachteten Instrumenten.
- `financial_report` speichert unter anderem Umsatz, Ergebnis, EPS und Free Cashflow je Instrument, Geschäftsjahr, Periode, Quelle und Berichtswährung. Das KGV ist ein dimensionsloser Faktor und EPS wird je Aktie angegeben.
- Für die Stichtagsansicht verwendet die Portfolio-Logik den jüngsten verfügbaren EUR-Marktkurs oder Buchungskurs. Die Position liefert Bewertungsquelle und Datum. Bei fehlendem Anfangsbestand bleiben Gesamtwert und unbekannte Einstandswerte offen. Belegte Teilergebnisse sind weiterhin abrufbar.
- Manuelle Kurse werden mit Quelle `MANUAL` gespeichert. Je Instrument, Datum und Währung gilt der jeweils zuletzt gespeicherte manuelle Kurs. Ein optionaler Zeitpunkt wird als Offset-Zeitstempel übergeben, etwa `2026-03-02T18:20:00+01:00`. Die Tagesbewertung verwendet das übergebene Kalenderdatum.
- Der Bewertungsverlauf verwendet EUR-Schlusskurse, die höchstens vier Kalendertage alt sind. Cash und externe Geldflüsse werden aus dem Journal ermittelt. Auf eine Bewertungslücke folgen wieder darstellbare Depotwerte, während die durchgehende Renditekette und ihr Drawdown offen bleiben. Der Jahresvergleich verwendet den Schlusswert des Vorjahres als Basis.
- Der Kursgewinn im Jahresvergleich ist die Änderung des Wertpapierbestandswerts plus Bruttoverkaufserlöse abzüglich Bruttokaufbeträge. Ein- und Auszahlungen, Zinsen, Dividenden, Gebühren und Steuern werden getrennt erfasst. Der Kursgewinn bleibt ohne belastbare Bewertung an einem der beiden Stichtage offen.

### Gemeinsame Fachdaten und SQL

`organization` verbindet Anteilsklassen und emittierende Gesellschaften, `industry` enthält die Branche und `fund_profile` die fondsspezifischen Eigenschaften. In `financial_report` gehört jede Zeile genau einer Gesellschaft oder einem Instrument. Pro Eigentümer bilden Geschäftsjahr, Periode, Quelle und Währung den fachlichen Schlüssel. Bei zugeordneten Aktien nutzen alle Anteilsklassen dieselben absoluten Unternehmenswerte. EPS, Buchwert und Dividende je Aktie sowie bisher je Instrument gepflegte Verhältniskennzahlen bleiben der jeweiligen Aktie zugeordnet. Aktien ohne Emittent führen zunächst alle Werte selbst. Die Sicht `reported_fundamentals` führt diese Werte für die Detailseite zusammen. Kurse folgen der Kette `instrument → market_listing → market_price_feed → market_price`. Die Tabelle `legacy_manual_price` erhält die vor der Umstellung erfassten Kurse für die bestehende Admin-Prüfung. Ein historisches TTM-KGV wird mit tatsächlichem Bewertungsdatum und Quelle in `instrument_valuation` gespeichert. Der bestehende EODHD-Abruf importiert Jahreszahlen. Die Berichts-API liefert zusätzlich das rückblickende Jahres-KGV aus positivem Jahres-EPS und dem letzten gleichwährenden Schlusskurs innerhalb einer Woche vor oder am Periodenende.

Die SQL-Funktion vergleicht die Beobachtungen an zwei exakten Stichtagen. Der letzte Parameter wählt gehandelte Schlusskurse (`false`) oder anbieterbereinigte Schlusskurse (`true`). Beide Beobachtungen müssen aus demselben Feed stammen. Bei mehreren vollständigen Reihen hat der konfigurierte Feed Vorrang. Altkurse ohne Bereinigungswert bleiben bei bereinigten Vergleichen außen vor.

```sql
SELECT i.name, c.currency, c.pe_before, c.pe_after, c.close_before, c.close_after
FROM stockify_user u
CROSS JOIN LATERAL stocks_with_falling_pe(
    u.id, u.portfolio_id, DATE '2025-03-31', DATE '2025-06-30', 'MANUAL', false
) c
JOIN instrument i ON i.id = c.instrument_id
WHERE u.email = 'nutzer@example.org'
ORDER BY i.name;
```

Der API-Endpunkt `GET /portfolios/{portfolioId}/stock-comparison` verwendet dieselbe Funktion mit der authentifizierten Benutzer-ID. Schreibzugriffe auf `/catalog/instruments/{id}`, Bewertungen, Zuordnungen und Kursfreigaben verlangen eine Admin-Sitzung. SQL-Direktzugriffe benötigen eine separat berechtigte Datenbankverbindung.

## Unternehmensberichte per API importieren

Unter **Admin → Instrumentenkatalog → Unternehmensberichte** die Datenquelle wählen, **Berichte per API laden** anklicken und die angezeigten Berichte auswählen. Erst **Berichte speichern** übernimmt die Auswahl. Fehlende Anbieterwerte bleiben leer oder behalten bereits gespeicherte Werte derselben Quelle. Manuelle Berichte haben eine eigene Quelle. Die Vorschau gilt 15 Minuten.

- **SEC EDGAR** liefert verfügbare Jahres- und Quartalskennzahlen der letzten fünf Jahre aus strukturierten SEC-Berichten. Setze `STOCKIFY_MARKET_SEC_CONTACT` in der lokalen `.env` auf eine Kontakt-E-Mail und starte das Backend neu. Stockify sendet diese Adresse im von der SEC verlangten `User-Agent`. Ein API-Key ist nicht erforderlich. US-ISIN und Ticker ermöglichen die automatische Zuordnung. Alternativ lässt sich die SEC-CIK eingeben. Die Vorschau zeigt den Namen des SEC-Emittenten zur Kontrolle. [SEC API](https://www.sec.gov/search-filings/edgar-application-programming-interfaces) · [SEC-Zugangsregeln](https://www.sec.gov/search-filings/edgar-search-assistance/accessing-edgar-data)
- **EODHD** verwendet `STOCKIFY_MARKET_EODHD_API_TOKEN` und das im Instrument gespeicherte EODHD-Symbol. Der manuelle Berichtsimport lädt Jahreszahlen ohne zusätzlichen Kursabruf. Der Token muss zum Abruf von Fundamentaldaten berechtigen. [EODHD-Fundamentaldaten](https://eodhd.com/financial-apis/stock-etfs-fundamental-data-feeds)

SEC-Quartale folgen dem Geschäftsjahr des Emittenten. Wenn das einzelne Quartal fehlt, leitet Stockify additive Werte wie Umsatz oder Cashflow aus zusammenpassenden kumulierten Perioden ab. Gewinn je Aktie wird aus dem berichteten Zeitraum übernommen und bleibt bei fehlenden Einzelquartalswerten leer. Deutsche und andere ausländische Aktien können über SEC EDGAR weniger Berichte liefern.

SEC-Berichte können den Buchwert je Aktie aus Eigenkapital und ausstehenden Stammaktien zum gleichen Stichtag ergänzen. Unter **Bewertung, Wachstum und Margen** zeigt die Berichtsmaske berechnete Kennzahlen an. Gespeicherte Eingaben haben in Research Vorrang. Wer wieder die Berechnung verwenden möchte, leert das Feld und speichert den Bericht.

## Datenabrufe im Admin-Bereich

Unter **Admin → Datenabrufe** lassen sich Tageskurse von EODHD und Unternehmensberichte von SEC EDGAR oder EODHD getrennt starten. Eine Auswahl kann aus einzelnen Instrumenten oder allen sichtbaren, zugeordneten Instrumenten bestehen. Der Abruf speichert Anbieterwerte direkt und läuft auch beim Verlassen der Seite weiter. Die Statusansicht zeigt den letzten Lauf des aktiven Backends. Ein Backend-Neustart beendet laufende Abrufe. Bereits gespeicherte Kurse und Berichte bleiben erhalten.

Ein EODHD-Symbol genügt für den manuellen Kursabruf. Der Zeitplan wird in den Instrument-Stammdaten separat aktiviert. Für SEC EDGAR verwendet der Sammelabruf eine eindeutige CIK aus bereits gespeicherten Berichten oder sucht die CIK eines US-Instruments anhand des Tickers. Für andere SEC-Emittenten zuerst einmal einen Bericht mit der CIK über den Einzelimport speichern.

### EODHD-Kontingent

Setze die Werte passend zu deinem Tarif in der lokalen `.env` und starte das Backend mit der aktualisierten Konfiguration. Stockify verwendet ein gemeinsames PostgreSQL-Kontingent für Einzelabrufe, Sammelabrufe und den Zeitplan. So geht der Verbrauch beim Neustart nicht verloren. Andere Anwendungen mit demselben API-Konto sind in diesem Zähler nicht enthalten. Bei einer Tarifgrenze von EODHD pausiert Stockify weitere Abrufe. [EODHD-Tarifgrenzen und Kosten](https://eodhd.com/financial-apis/api-limits)

| Variable | Standard | Bedeutung |
|---|---:|---|
| `STOCKIFY_MARKET_EODHD_DAILY_CALLS` | 20 | Lokale API-Aufrufe pro UTC-Tag. Ein Tageskursabruf kostet 1, ein Berichtabruf 10. |
| `STOCKIFY_MARKET_EODHD_REQUESTS_PER_MINUTE` | 20 | Lokale HTTP-Anfragen in einem gleitenden Zeitfenster von 60 Sekunden. |

Der Sammelabruf wartet am lokalen Minutenlimit und setzt seine Arbeit fort. Am Tageslimit endet der Lauf mit den bis dahin gespeicherten Ergebnissen. Offene Instrumente lassen sich für einen neuen Abruf auswählen. SEC EDGAR arbeitet mit einem eigenen Mindestabstand zwischen Anfragen. [SEC-Zugangsregeln](https://www.sec.gov/search-filings/edgar-search-assistance/accessing-edgar-data)

## Optionaler EODHD-Abgleich

Hinterlege die Umgebungseinstellungen lokal. Depotbuchungen bleiben in PostgreSQL. EODHD erhält die konfigurierten Anbietersymbole und Datumsbereiche zur Abfrage von Tageskursen und Finanzberichten.

| Variable | Wert |
|---|---|
| `STOCKIFY_MARKET_EODHD_API_TOKEN` | API-Token des gewählten EODHD-Zugangs |
| `STOCKIFY_MARKET_SYNC_KEY` | Eigener Schlüssel für den manuellen Abgleich über `Authorization: Bearer …` |
| `STOCKIFY_MARKET_SYNC_MAPPINGS` | Initialwerte für bestehende Instrumente beim Start. In der Admin-Oberfläche lassen sich Feeds aktivieren und deaktivieren. Kommagetrennte Zuordnungen wie `aapl=AAPL.US:USD:fundamentals` für die vorhandene interne ID `aapl` |
| `STOCKIFY_MARKET_SEC_REPORT_CRON` | Optionaler SEC-Zeitplan in UTC (Standard `off`). Verwendet die CIK aus den Unternehmensstammdaten, auch ohne Kursfeed. Erfolgreich gespeicherte Berichte werden frühestens nach sieben Tagen erneut angefordert. Der letzte Import je Instrument und Quelle steht in `financial_report_import`. |
| `STOCKIFY_MARKET_SYNC_CRON` | Quarkus-Cron-Ausdruck in UTC, beispielsweise `0 30 22 * * ?`. Standard ist täglich 22:30 UTC. `off` deaktiviert automatische Abfragen. |

Verwende die tatsächliche Handelswährung der Anbieterreihe. Für Pence ist `GBX` möglich. Der Abgleich speichert die gehandelten Kurse im Original. Fremdwährungskurse erscheinen in Research. Für Depotwerte in EUR braucht Stockify eine EUR-Notierung. Währungsumrechnung und realer Benchmark oder Verbraucherpreisindex sind bislang nicht angebunden.

Unter Swagger kann der manuelle Abgleich einen Zeitraum von bis zu 730 Tagen über `from` und `to` anfordern. Bei `"fundamentals": true` und passender Zuordnung werden zusätzlich verfügbare Jahreswerte geladen. Ohne Zeitraum lädt der erste Lauf bis zu ein Jahr, spätere Läufe aktualisieren ab dem letzten gespeicherten Datum mit Überlappung. Der letzte Abgleichstatus ist bis zum Neustart abrufbar. Zugriff auf einzelne Datensätze hängt vom Anbieterzugang ab. [EODHD-Tageskurse](https://eodhd.com/financial-apis/api-for-historical-data-and-volumes) · [EODHD-Fundamentaldaten](https://eodhd.com/financial-apis/stock-etfs-fundamental-data-feeds)

## Backup und Wiederherstellung

Im Projektordner mit laufendem PostgreSQL-Container:

```bash
mkdir -p backups
sh backend/scripts/backup.sh "backups/stockify-$(date +%F-%H%M%S).dump"
sh backend/scripts/restore-check.sh backups/DATEINAME.dump stockify_restore_probe
```

Die Wiederherstellungsprobe legt eine neue Datenbank an, lädt den Dump transaktional und zählt Depots, Buchungen und Kurse. Wähle pro Probe einen frischen Namen mit Präfix `stockify_restore_`. Das Volume und die Dumps enthalten echte Finanzdaten. Bewahre die Sicherung getrennt vom Docker-Volume auf. Ein anschließender Umstieg kann über eine neue Instanz mit `STOCKIFY_JDBC_URL` auf die geprüfte Datenbank erfolgen.

## Tests

Die Unit-Tests benötigen Java 25 und Maven. Verwende für den API-Test eine separate Docker-Testdatenbank und synthetische Anmeldedaten.

```bash
mvn -f backend/pom.xml verify
STOCKIFY_SMOKE_EMAIL=ci-admin@example.test STOCKIFY_SMOKE_PASSWORD=stockify-smoke-password node backend/scripts/smoke-test.mjs
```

Der API-Test legt separate Depots mit synthetischen Testbuchungen an. Der enthaltene GitHub-Actions-Workflow führt Frontend- und Backend-Prüfungen, Docker-Smoke-Test und Wiederherstellungsprobe in einer temporären Umgebung aus.

## Katalog zwischen Instanzen übertragen

Unter **Admin → Import & Export** exportiert eine leere Auswahl den gesamten Katalog. Markierte Zeilen begrenzen den Export. Als ZIP-Inhalt sind Katalogdaten (Instrumente, Emittenten und Fondsprofile), Tageskurse sowie Berichte mit historischen Bewertungen auswählbar. Private Buchungen, Sitzungen, Nutzer und Abrufkonfigurationen sind vom Export ausgeschlossen.

Eigene CSV-Dateien verwenden UTF-8 und eine Kopfzeile mit mindestens `id,name,kind,symbol,currency`. Komma und Semikolon sind als Trennzeichen zulässig, Dezimalzahlen verwenden den Punkt. Gültige Typen sind STOCK, ETF, BOND_ETF, FUND, ETC und CRYPTO. Beispiel:

```csv
id;name;kind;symbol;currency;issuer;benchmark
beispiel-etf;Beispiel Welt-ETF;ETF;BWET;EUR;Beispiel Fonds AG;Weltindex
```

Der Import ordnet Instrumente über ISIN und Katalog-ID zu, ergänzt leere Profilfelder und fügt fehlende Beobachtungen hinzu. Bei identischen Kursschlüsseln (Instrument, Handelsplatz, Symbol, Währung, Quelle und Datum) gilt der lokale Datensatz. Widersprüchliche Instrumentenidentitäten brechen den gesamten Import ab. Die Zusammenfassung zählt vorhandene Instrumente auch dann als vorhanden, wenn Profilfelder ergänzt wurden. Ein ZIP kann jede Teilmenge von `catalog.csv`, `prices.csv`, `reports.csv` und `valuations.csv` enthalten. Die Dateien liegen direkt im ZIP oder unter `stockify-v1/`. Ohne Katalogdatei müssen referenzierte Instrumenten-IDs und Emittenten lokal vorhanden sein. Für den ersten Austausch zwischen Instanzen empfiehlt sich der Export mit Katalogdaten, damit die Zuordnung auch über die ISIN funktioniert.

Große Kurshistorien teilt der Export an Datensatzgrenzen in Dateien von rund 64 MiB mit eigener Kopfzeile auf (`prices.csv`, `prices-0002.csv` usw.). Pro ZIP sind bis zu 512 MiB komprimiert und insgesamt 4 GiB entpackt zulässig. Ein vorgeschalteter Reverse Proxy muss die Uploadgröße ebenfalls zulassen.
