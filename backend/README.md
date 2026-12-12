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
| `GET`, `POST /portfolios/{portfolioId}/transactions` | Buchungen filtern oder manuell erfassen. `GET` unterstützt `from`, `to`, `type`, `instrumentId`, `q`, `limit`, `offset` und `newestFirst` (Standard `false`). |
| `GET /portfolios/{portfolioId}/transactions/overview` | Anzahl, Volumina, Erträge, früheste Buchung, Jahre und Instrument-IDs aller aktiven Buchungen im Depot |
| `POST /portfolios/{portfolioId}/transactions/foreign` | Fremdwährungsbuchung mit Originalwerten und verbindlichem Abrechnungskurs anlegen |
| `GET /portfolios/{portfolioId}/corporate-actions` | Splitvorschläge, Vorbestand, Zielbestand und Buchungsstatus lesen |
| `POST /portfolios/{portfolioId}/corporate-actions/{actionId}/apply` | Split mit geprüftem Vorbestand buchen |
| `GET`, `POST /catalog/corporate-actions`, `DELETE /catalog/corporate-actions/{id}` | Splits lesen, als Admin anlegen oder ungenutzte Einträge entfernen |
| `GET`, `POST /catalog/fx-rates` | Wechselkurse lesen und als Admin pro Währung, Datum und Quelle pflegen |
| `GET`, `DELETE /portfolios/{portfolioId}/transactions/{id}` | Buchung lesen oder aus dem aktiven Buch ausbuchen |
| `POST /portfolios/{portfolioId}/transactions/{id}/void` | Buchung stornieren, optional mit `{"reason":"Doppelte Erfassung"}` bis 500 Zeichen |
| `POST /portfolios/{portfolioId}/imports/preview` | Normalisierte Buchungen prüfen |
| `GET`, `POST /portfolios/{portfolioId}/imports` | Importläufe abrufen oder einen Import speichern |
| `GET /portfolios/{portfolioId}/summary` | Cash, Positionen, FIFO-Ergebnisse und Bewertung zum Stichtag |
| `GET /portfolios/{portfolioId}/history?from=2025-12-31&to=2026-03-31` | Tägliche Depotwerte mit Rendite, Drawdown und Kennzeichnung von Datenlücken |
| `GET /portfolios/{portfolioId}/reports` | Jahresvergleich mit Stichtagsvermögen, Wertänderung, Ein- und Auszahlungen, Kursgewinn/-verlust, Rendite und Steuern |
| `GET /portfolios/{portfolioId}/reports/{year}` | Gebuchte Jahres- und Monatsergebnisse mit realisierten Trades |
| `GET`, `POST /instruments` | Instrumente abfragen oder als Admin erfassen |
| `POST /instruments/lookup` | Katalogeinträge für 1 bis 500 exakte IDs als JSON-Array lesen. Die Abfrage benötigt wie alle POST-Anfragen den Header `X-Stockify-Request: 1`. |
| `GET /instruments/{id}` | Instrument lesen |
| `GET`, `POST /instruments/{id}/prices` | Gemeinsame Kursreihen lesen. Mit `preferred=true` je Währung und Tag den bevorzugten Feed wählen. Admins können manuelle und Anbieterkurse speichern. |
| `GET`, `POST`, `PUT /instruments/{id}/fundamentals` | Jahres- und Quartalskennzahlen lesen oder als Admin speichern |
| `GET /instruments/{id}/fundamentals/history?year=2024&period=FY&currency=EUR&source=MANUAL` | Als Admin die Fassungen beider Berichtsteile mit Herkunft und Belegen abrufen |
| `POST /instruments/{id}/fundamentals/import-preview` | Unternehmenszahlen vom Anbieter abrufen und als Admin prüfen |
| `POST /instruments/{id}/fundamentals/import` | Als Admin ausgewählte Berichte aus der Vorschau speichern |
| `GET /catalog/exchange/templates.zip` | CSV-Vorlagen für alle Marktdatenarten |
| `POST /catalog/exchange/export/{format}` | Auswahl als `zip` oder `csv` herunterladen |
| `POST /catalog/exchange/import/{format}` | Marktdaten als `zip` oder `csv` einlesen. `?preview=true` prüft ohne Übernahme. |
| `GET /admin/market-data`, `GET`, `POST /admin/market-data/run` | Als Admin Datenstand prüfen, Sammelabruf starten und verfolgen |
| `GET`, `POST /instruments/{id}/market-sync` | Status und manueller EODHD-Abgleich für konfigurierte Instrumente |
| `GET /portfolios/{portfolioId}/watchlist` | Beobachtete Instrumente abrufen |
| `PUT`, `DELETE /portfolios/{portfolioId}/watchlist/{instrumentId}` | Instrument auf die Watchlist setzen oder entfernen |

Geldbeträge, Kurse und Stückzahlen werden als Dezimalstrings übertragen, etwa `"123.45"`. Die Buchungsbeträge sind positiv und der Buchungstyp bestimmt das Vorzeichen. Beim Split beschreibt die Stückzahl eine vorzeichenbehaftete Bestandsänderung. Gebühren sind eigene Buchungen oder Teil einer Handelsbuchung. Die Weboberfläche archiviert die Originaldatei nach Bestätigung über `POST /portfolios/{portfolioId}/imports/upload?filename=…` als Binärdaten. Beim Buchen übergibt sie normalisierte JSON-Daten und die erhaltene `uploadId`.

## Datenmodell und Berechnung

- `portfolio` bestimmt die Basiswährung. `instrument` verwaltet Stammdaten mit eindeutiger ISIN, soweit vorhanden.
- `ledger_entry` ist die Quelle für den Buchungsbestand, mit stabiler Sequenz, Buchungsdatum, optionaler Uhrzeit, Referenz, Quelle und Importherkunft. Stornos erhalten den Datensatz mit `voided_at`, dem ausführenden Konto in `voided_by` und dem optionalen Grund in `void_reason`.
- Bei Käufen und Verkäufen ohne übermittelten Bruttobetrag multipliziert das Backend Stückzahl und Stückpreis und rundet kaufmännisch auf Cent. Ein angegebener Abrechnungsbetrag behält seine Genauigkeit.
- Für generische CSV-Zeilen ohne Referenz bildet der Client `csv:v2` aus dem bisherigen Hash, dem Hash der exakten Dezimalwerte und der laufenden Nummer einer identischen Zeile. Beim erneuten Import prüft das Backend alte Referenzen anhand der exakten Buchungswerte. Bestehende Referenzen bleiben gespeichert.
- `import_batch` protokolliert jeden abgeschlossenen Import. Ein Fremdschlüssel bindet Buchungen an Depot, Import-ID und Quelle. Aktive Importreferenzen mit `tr:` und `stockify:` sind je Depot quellenübergreifend eindeutig. Ein Import prüft Referenzen beim Speichern erneut und legt neue Buchungen in einer Transaktion an. Ein widersprüchlicher Trade sperrt auch seine zugehörige Steuerbuchung im selben Importlauf.
- `market_price` speichert eine Beobachtung je Feed und Tag. Die Notierung bestimmt Handelsplatz und Währung. `watchlist_entry` verbindet Depots mit beobachteten Instrumenten.
- `financial_report_export` liefert die aktuellen Berichte einschließlich wirksamer Korrekturen für den ZIP-Export. `reported_fundamentals` liefert die zusammengeführten Werte je Aktie. Das KGV ist ein dimensionsloser Faktor und EPS wird je Aktie angegeben.
- Für die Stichtagsansicht verwendet die Portfolio-Logik den jüngsten verfügbaren EUR-Marktkurs oder Buchungskurs. Die Position liefert Bewertungsquelle und Datum. Bei fehlendem Anfangsbestand bleiben Gesamtwert und unbekannte Einstandswerte offen. Belegte Teilergebnisse sind weiterhin abrufbar.
- Manuelle Kurse werden mit Quelle `MANUAL` gespeichert. Je Instrument, Datum und Währung gilt der jeweils zuletzt gespeicherte manuelle Kurs. Ein optionaler Zeitpunkt wird als Offset-Zeitstempel übergeben, etwa `2026-03-02T18:20:00+01:00`. Die Tagesbewertung verwendet das übergebene Kalenderdatum.
- Der Bewertungsverlauf verwendet EUR-Schlusskurse, die höchstens vier Kalendertage alt sind. Cash und externe Geldflüsse werden aus dem Journal ermittelt. Auf eine Bewertungslücke folgen wieder darstellbare Depotwerte, während die durchgehende Renditekette und ihr Drawdown offen bleiben. Der Jahresvergleich verwendet den Schlusswert des Vorjahres als Basis.
- Der Kursgewinn im Jahresvergleich ist die Änderung des Wertpapierbestandswerts plus Bruttoverkaufserlöse abzüglich Bruttokaufbeträge. Ein- und Auszahlungen, Zinsen, Dividenden, Gebühren und Steuern werden getrennt erfasst. Der Kursgewinn bleibt ohne belastbare Bewertung an einem der beiden Stichtage offen.

V13 übernimmt bekannte Namen und Codes wie Deutschland und DE in denselben Länderdatensatz. Für nicht zuordenbare Länder bleibt der Code offen. Das ZIP enthält portable Codes, für individuelle Freitexte bleibt der ursprüngliche Name erhalten. Ab V14 speichern Fachtabellen nur die Währungs-ID. API und ZIP lesen den Code aus dem Währungsstamm.

Das [Schema-PDF](../docs/Stockify-Datenbankschema.pdf) und der [Schema-Audit](../docs/Stockify-Schema-Audit.pdf) beschreiben den Ausgangsstand V14. Die folgende Übersicht berücksichtigt die Migrationen bis V22.

| Tabellen | Aufgabe |
| --- | --- |
| `"user"`, `sessions` | Konto, Standarddepot und Anmeldesitzungen |
| `import_batch` | Ein Datensatz je Depot-Upload mit Eingangszeit, Originaldatei (`bytea`), Status und Ergebniszählern. Offene Buchungen bleiben bis zum Fortsetzen in `pending_payload`. Alte und reine JSON-Importe haben keine Originaldatei. |
| `import_instrument_match` | Zuordnung eines im konkreten Import fehlenden Wertpapiers. Die Import-ID bindet sie an das Depot. |
| `instrument_broker_alias` | Dauerhafte Übersetzung einer Brokerkennung ohne ISIN in ein Kataloginstrument. Weitere Importe verwenden die bereits bestätigte Zuordnung. |
| `currency`, `country`, `sector`, `industry` | Lokale numerische Primärschlüssel. Währungen haben Code, Namen und Symbol. Länder haben Namen und Ländercode. Sektoren und Branchen haben eigene Codes, die Branche verweist über `sector_id` auf ihren Sektor. |
| `organization`, `organization_identifier` | Interne ID, öffentliche UUID und eindeutige externe Kennungen wie SEC-CIK. Die Sicht `organization_profile` ergänzt die CIK zum Profil. |
| `exchange`, `market_listing` | Handelsplatz, lokales Symbol und Handelswährung. Bei Anbieterkürzeln wie US bleibt der MIC bis zur fachlichen Zuordnung offen. |
| `data_provider`, `data_source` | Anbieter und optionaler externer Schlüssel einer Reihe. `source_catalog` liefert das bisherige API-Format, etwa `EODHD.EX.XETRA`. |
| `corporate_action` | Ein Splitverhältnis pro Instrument und Ex-Tag. Die aktive Journalbuchung je Depot referenziert auch Instrument und Datum. |
| `fx_rate`, `eur_instrument_price` | Zeitreihe in EUR je Einheit einer Fremdwährung und Sicht auf in EUR bewertbare Schlusskurse. |
| `report_period`, `report_series` | Eigentümer, Geschäftsjahr, Periode, Enddatum und gegebenenfalls Beginn. Eine Reihe ergänzt Quelle, Währung und bei Aktienwerten die Anteilsklasse. |
| `report_revision`, `company_figures`, `share_figures` | Fortlaufende Fassungen, Veröffentlichungs- und Erfassungszeit, Herkunft, Bearbeiter bei manuellen Änderungen sowie verfügbare Belege. Die Beträge bleiben exakte Dezimalwerte. |
| `api_report_sync`, `api_eodhd_feed`, `api_eodhd_quota` | Letzter erfolgreicher Berichtsabruf je Instrument und Quelle sowie Feed-Konfiguration und gemeinsam genutztes EODHD-Kontingent. |

### Upgrade auf V22

1. Vor dem Versionswechsel alle schreibenden Instanzen einschließlich Zeitplänen anhalten. [Dump erstellen und Wiederherstellung testen](#backup-und-wiederherstellung). Vor dem Wechsel von V11 auf V12 müssen die privaten Altkurse in der bisherigen Admin-Oberfläche geprüft sein.
2. Auf einer V14-Kopie die [zehn Bestandsprüfungen](../docs/Stockify-V14-Pruefungen.sql) ausführen. Die Datei erwartet die V14-Spalten. Unvereinbare Periodenenden, abweichende Importquellen und doppelte aktive Importreferenzen vor dem Upgrade klären. Bei mehrfach belegten CIKs vor dem Upgrade festhalten, zu welcher Gesellschaft die jeweilige Kennung gehört. Ältere Depots ohne Eigentümer gezielt zuordnen. Danach lässt sich die zunächst nur für neue oder geänderte Zeilen geltende Regel mit `ALTER TABLE portfolio VALIDATE CONSTRAINT portfolio_owner_required` validieren.
3. Das Backend zuerst auf der Testkopie starten. Flyway aktiviert mit V15 Journalregeln und geprüfte Referenzen, mit V16 die Emittentenkennung und mit V17 Anbieter und Handelsplätze. V18 verwendet diese Quellen für die Berichtsrevisionen. Für V17 und V18 ein Wartungsfenster und Platz für Archiv, neue Tabellen und Abgleich einplanen.
4. V18 vergleicht den alten und neuen Bestand in beide Richtungen mit `EXCEPT ALL`, einmal je Eigentümer und einmal je Aktie. Bei Abweichungen bricht die Migration ab. Bereits abgeschlossene Flyway-Versionen können dann noch aktiv sein. Vor Freigabe zusätzlich Bestände, Cash und ausgewählte Kursbewertungen vergleichen. Bei mehreren Feeds kann sich der gewählte Kurs beabsichtigt ändern.
5. V19 ergänzt die Katalogtabellen und optionale Journalspalten. Bestandsbuchungen behalten ihre Werte. Aus alten EUR-Beträgen werden keine Fremdwährungsdaten rekonstruiert.
6. V20 entfernt die Hilfstabelle `organization_cik_review` aus V16. Bestätigte CIKs, Gesellschaften und Berichte bleiben erhalten. Bei noch offenen Altfällen protokolliert Flyway die Anzahl und verwirft die unbestätigten Vorschläge. Die CIK der betroffenen Gesellschaft bleibt leer und lässt sich im Instrumentenkatalog ergänzen.
7. V21 gibt der schreibgeschützten Archivtabelle den Namen `financial_report`. Eigene SQL-Abfragen, die ab V18 über `financial_report` aktuelle Berichte gelesen haben, müssen nun `financial_report_export` verwenden. Der ZIP-Export nutzt diese Sicht bereits.
8. V22 ergänzt die Sektoren „Zyklischer Konsum“ (`CONSUMER_DISCRETIONARY`) und „Nichtzyklischer Konsum“ (`CONSUMER_STAPLES`). Bereits automatisch angelegte Einträge erhalten ihren Code bzw. Anzeigenamen unter derselben ID. Falls Code und Name schon zu verschiedenen Einträgen gehören, bleiben beide erhalten. Der allgemeine Sektor `CONSUMER` bleibt unverändert.
9. Die Anwendung erst nach erfolgreicher Probe mit der neuen Version produktiv starten und Schreibzugriffe wieder öffnen. Für den Rückweg vor Freigabe den geprüften Dump mit der dazu passenden Backend-Version verwenden. Nach neuen Buchungen oder Revisionen zunächst die neuen Daten sichern und die zwischenzeitlichen Änderungen abgleichen. Eine ältere Sicherung allein enthält diese Änderungen nicht.

Die Tabelle `financial_report` bewahrt den Stand vor der Einführung der Berichtsrevisionen einschließlich des ursprünglichen Erstellungsdatums. Die Sicht `reported_fundamentals_archive` ordnet diese Archivwerte den heute verknüpften Aktien zu. Für aktuelle Werte je Aktie bleibt `reported_fundamentals` zuständig.

### Splits und Wechselkurse ab V19

**Kapitalmaßnahmen.** Ein Admin legt mit `{"instrumentId":"acme","exDate":"2025-01-07","newUnits":2,"oldUnits":1,"source":"MANUAL"}` einen Split an. Die API vergleicht Verhältnisse als Brüche. Für einen Reverse Split steht die kleinere Zahl in `newUnits`. Der Ex-Tag bezieht sich auf den Bestand vor allen Geschäften dieses Tages. Das Depot bestätigt `{"expectedUnits":"4"}` für den konkreten Vorschlag. Die Buchung ändert die Stückzahl um vier und erhält den Einstand der Kauflose. Wiederholte Anfragen liefern dieselbe aktive Buchung.

| Status | Bedeutung |
| --- | --- |
| `AVAILABLE` | Berechenbar und zur Bestätigung freigegeben |
| `UPCOMING` | Der Ex-Tag liegt in der Zukunft |
| `WAITING` | Zuerst eine frühere Maßnahme desselben Instruments klären |
| `REVIEW` | Verlauf oder Stückzahl manuell prüfen, etwa bei nicht exakt darstellbaren Bruchstücken |
| `BOOKED` | Bereits durch eine Journalbuchung am Ex-Tag erfasst |
| `APPLIED` | Im Depot mit der Katalogmaßnahme verknüpft |

Ändert eine Korrektur den Vorbestand, müssen betroffene Katalogsplits zuerst in umgekehrter Zeitfolge storniert werden. Nach der Korrektur lassen sie sich chronologisch neu buchen. Beim Brokerimport zählt eine deckungsgleiche Splitbuchung für Instrument und Ex-Tag als Duplikat. Abweichende Stückzahlen führen zu einem Konflikt.

**Abrechnung.** `transactions/foreign` erwartet unter `booking` den regulären Buchungsdatensatz mit Originalwährung und daneben `eurPerUnit`, etwa `{"booking":{"type":"DEPOSIT","date":"2025-01-06","currency":"USD","amount":"100"},"eurPerUnit":"0.92"}`. Das Journal führt 92 EUR und gibt die Originaldaten in `settlement` zurück. Bruttobetrag und Gebühr werden separat kaufmännisch auf Cent gerundet, der Stückpreis auf bis zu 18 Nachkommastellen. Der Kurs der Abrechnung bleibt unabhängig von späteren Marktkurskorrekturen. Das System führt ein EUR-Verrechnungskonto je Depot.

**Bewertung.** `POST /catalog/fx-rates` akzeptiert bis zu 5.000 verschiedene Tage je Anfrage, zum Beispiel `{"currency":"USD","source":"MANUAL","rates":[{"date":"2025-01-06","eurPerUnit":"0.92"}]}`. GET liefert maximal 500 Zeilen mit optionalen Filtern `currency` und `to`. Der jüngste Wechselkurs vom Handelstag oder aus den vier vorangegangenen Kalendertagen gilt. Bei gleichem Datum hat MANUAL Vorrang, danach entscheidet der Quellenname. GBP und GBX benötigen eigene Reihen. Spätere Kurstage sind ausgeschlossen. Ein direkter EUR-Kurs hat am selben Tag Vorrang. Bei Umrechnung enthält `valuation.fx` den Originalkurs, die Währung, den Wechselkurs, seinen Tag und seine Quelle. Die Stichtagsansicht kann auf den letzten Buchungskurs zurückgreifen. Die Zeitreihe markiert Tage ohne verwendbaren Marktkurs als unvollständig.

### Stammdaten und Kurswahl

Die API verwendet `issuerId` für die öffentliche UUID. So bleibt ein umbenannter Emittent mit allen Aktienklassen verknüpft. Eine SEC-CIK identifiziert genau eine Gesellschaft. Bei einem Konflikt mit einer bestehenden Kennung wird der Schreibvorgang abgebrochen. Für unzugeordnete Aktien bleiben Berichte vorläufig beim Instrument. Das erstmalige Verknüpfen übernimmt ihre Historie, sofern Perioden und gemeinsame Werte zusammenpassen. Das Entfernen oder Wechseln einer Gesellschaft mit bestehenden Berichten erfordert eine gezielte Datenmigration.

Neue Länder und Währungen müssen im jeweiligen Stamm vorhanden sein. Bereits erfasste freie Ländernamen bleiben gültig. `SELECT * FROM catalog_review ORDER BY category,name` zeigt Länder ohne Code, Branchen ohne Sektor und individuelle Sektoren zur Nachpflege.

Kurse folgen der Kette `instrument → market_listing → market_price_feed → market_price`. Jeder Feed verweist auf eine Quelle. Katalog, Research, Depot und Jahres-KGV verwenden die Priorität aus `instrument_price`. Für die benötigte Währung zählt zuerst der jüngste zulässige Handelstag, am gleichen Tag zuerst MANUAL, danach der konfigurierte Feed, danach die kleinste Feed-ID. `preferred_instrument_price` liefert je Instrument, Währung und Tag einen solchen Schlusskurs. Für einen Zweitagesvergleich kommen nur Feeds mit beiden Beobachtungen infrage.

### Berichte schreiben und lesen

Die Berichtsmaske sendet für eine Änderung genau eine Periode, `scope` mit `COMPANY` oder `SHARE` und die zugehörige `companyRevision` oder `shareRevision` als `expectedRevision`. Der Wert `0` erwartet einen bisher fehlenden Teil. Veraltete Versionen und widersprüchliche Periodengrenzen ergeben HTTP 409. Bestehende Clients können weiterhin vollständige Berichte ohne Versionsprüfung senden. Leere Berichtsteile bleiben dabei erhalten.

`record_report` schreibt gemeinsame Beträge und aktienspezifische Werte getrennt. EPS, Buchwert und Dividende je Aktie sowie bisher je Aktie erfasste Verhältniskennzahlen bleiben der jeweiligen Klasse zugeordnet. Korrekturen von Anbieterdaten erhalten eine eigene Revision mit den abweichenden Werten. Nachfolgeimporte ergänzen oder ändern den Anbieterstand. Leeren eines korrigierten Felds stellt den Anbieterwert oder die Berechnung wieder her. Identische Wiederholungen erzeugen keine weitere Fassung.

`current_report` verbindet die jüngste Basis mit der jüngsten Korrektur. `report_values_at(timestamptz)` berücksichtigt nur bis zum Stichtag erfasste und, soweit das Datum bekannt ist, veröffentlichte Fassungen. Die Veröffentlichung wird auf UTC-Tagesbasis geprüft. Der V14-Stand ist ab Migration verfügbar. Die Abfrage rekonstruiert frühere Kennzahlen innerhalb der heutigen Reihenzuordnung. Historische Emittentenzuordnungen und damalige Feed-Einstellungen sind davon ausgenommen.

### Ergebnis des Schema-Audits (V14)

| Bereich | Befund und Entscheidung |
| --- | --- |
| Referenzschlüssel | Währung, Land, Sektor und Branche besitzen je eine lokale numerische ID als Primärschlüssel. Der Code ist ein eindeutiger Austauschwert, der Anzeigename kann sich ändern. Historisch unbekannte Länder behalten ihren Namen ohne erfundenen Ländercode. |
| Währung | V13 speicherte in fünf Fachtabellen gleichzeitig Code und ID. V14 entfernt die Codespalten und die Synchronisierungstrigger. Listings und Berichte bleiben pro Währung eindeutig. Die Basiswährung des Depots ist EUR. V19 bewahrt zusätzlich die ursprüngliche Abrechnung. |
| Konten und Depots | Das Standarddepot eines Kontos und der Eigentümer eines Depots beschreiben verschiedene Beziehungen. Der neue zusammengesetzte Fremdschlüssel stellt sicher, dass das Standarddepot dem Konto gehört. Bei widersprüchlichen Bestandsdaten bricht die Migration ab. |
| Instrument und Emittent | Domizil eines Instruments und Sitz seines Emittenten dürfen voneinander abweichen. Beide verwenden den Länderstamm. Der Verweis auf den Emittenten erhält einen Index für die Suche nach seinen Anteilsklassen. |
| Marktkurse und Auswertungen | Ein Tageskurs verweist auf seinen Feed, der Feed auf das Listing. Die Notierungswährung steht am Listing und kann von der Berichtswährung abweichen. Die SQL-Sichten liefern die Codes für Auswertungen. |
| Sektor und Branche | Der Katalog verwendet den Sektor der Branche und ersatzweise den direkt am Instrument erfassten Sektor. Widersprüchliche Zuordnungen lassen sich mit der folgenden Abfrage prüfen. Ein Löschen des Ersatzwerts würde auch spätere Umklassifizierungen beeinflussen. |
| Weitere Prüfpunkte | Für freie Branchen und historische Länder sind fachlich kuratierte Zuordnungen nötig. Die Original-CSV und offene Buchungen in Importläufen erfüllen unterschiedliche Zwecke. Eine Aufbewahrungsfrist für Originaldateien ist eine separate Produktentscheidung. |

```sql
SELECT i.id, fallback.code AS instrument_sector, parent.code AS industry_sector
FROM instrument i
JOIN organization o ON o.id = i.issuer_id
JOIN industry b ON b.id = o.industry_id
JOIN sector parent ON parent.id = b.sector_id
JOIN sector fallback ON fallback.id = i.sector_id
WHERE fallback.id <> parent.id;
```

### Gemeinsame Fachdaten und SQL

Ein historisches TTM-KGV wird mit tatsächlichem Bewertungsdatum und Quelle in `instrument_valuation` gespeichert. Der bestehende EODHD-Abruf importiert Jahreszahlen. Die Berichts-API liefert zusätzlich das rückblickende Jahres-KGV aus positivem Jahres-EPS und dem letzten gleichwährenden Schlusskurs innerhalb einer Woche vor oder am Periodenende.

Die SQL-Funktion vergleicht die Beobachtungen an zwei exakten Stichtagen. Der letzte Parameter wählt gehandelte Schlusskurse (`false`) oder anbieterbereinigte Schlusskurse (`true`). Beide Beobachtungen müssen aus demselben Feed stammen. Bei mehreren vollständigen Reihen gilt dieselbe Priorität wie bei der Tagesbewertung. Altkurse ohne Bereinigungswert bleiben bei bereinigten Vergleichen außen vor.

```sql
SELECT i.name, c.currency, c.pe_before, c.pe_after, c.close_before, c.close_after
FROM "user" u
CROSS JOIN LATERAL stocks_with_falling_pe(
    u.id, u.portfolio_id, DATE '2025-03-31', DATE '2025-06-30', 'MANUAL', false
) c
JOIN instrument i ON i.id = c.instrument_id
WHERE u.email = 'nutzer@example.org'
ORDER BY i.name;
```

Der API-Endpunkt `GET /portfolios/{portfolioId}/stock-comparison` verwendet dieselbe Funktion mit der authentifizierten Benutzer-ID. Schreibzugriffe auf `/catalog/instruments/{id}`, Bewertungen und Zuordnungen verlangen eine Admin-Sitzung. SQL-Direktzugriffe benötigen eine separat berechtigte Datenbankverbindung.

## Unternehmensberichte per API importieren

Unter **Admin → Instrumentenkatalog → Unternehmensberichte** die Datenquelle wählen, **Berichte per API laden** anklicken und die angezeigten Berichte auswählen. Erst **Berichte speichern** übernimmt die Auswahl. Fehlende Anbieterwerte bleiben leer oder behalten bereits gespeicherte Werte derselben Quelle. Manuelle Berichte haben eine eigene Quelle. Die Vorschau gilt 15 Minuten.

- **SEC EDGAR** liefert verfügbare Jahres- und Quartalskennzahlen der letzten fünf Jahre aus strukturierten SEC-Berichten. Setze `STOCKIFY_MARKET_SEC_CONTACT` in der lokalen `.env` auf eine Kontakt-E-Mail und starte das Backend neu. Stockify sendet diese Adresse im von der SEC verlangten `User-Agent`. Ein API-Key ist nicht erforderlich. US-ISIN und Ticker ermöglichen die automatische Zuordnung. Alternativ lässt sich die SEC-CIK eingeben. Die Vorschau zeigt den Namen des SEC-Emittenten zur Kontrolle. [SEC API](https://www.sec.gov/search-filings/edgar-application-programming-interfaces) · [SEC-Zugangsregeln](https://www.sec.gov/search-filings/edgar-search-assistance/accessing-edgar-data)
- **EODHD** verwendet `STOCKIFY_MARKET_EODHD_API_TOKEN` und das im Instrument gespeicherte EODHD-Symbol. Der manuelle Berichtsimport lädt Jahreszahlen ohne zusätzlichen Kursabruf. Der Token muss zum Abruf von Fundamentaldaten berechtigen. [EODHD-Fundamentaldaten](https://eodhd.com/financial-apis/stock-etfs-fundamental-data-feeds)

SEC-Quartale folgen dem Geschäftsjahr des Emittenten. Wenn das einzelne Quartal fehlt, leitet Stockify additive Werte wie Umsatz oder Cashflow aus zusammenpassenden kumulierten Perioden ab. Gewinn je Aktie wird aus dem berichteten Zeitraum übernommen und bleibt bei fehlenden Einzelquartalswerten leer. Deutsche und andere ausländische Aktien können über SEC EDGAR weniger Berichte liefern.

SEC-Berichte können den Buchwert je Aktie aus Eigenkapital und ausstehenden Stammaktien zum gleichen Stichtag ergänzen. Unter **Bewertung, Wachstum und Margen** zeigt die Berichtsmaske berechnete Kennzahlen an. Gespeicherte Eingaben haben in Research Vorrang. Wer wieder die Berechnung verwenden möchte, leert das Feld und speichert den Bericht.

## Datenabrufe im Admin-Bereich

Unter **Admin → Datenabrufe** lassen sich Tageskurse von EODHD und Unternehmensberichte von SEC EDGAR oder EODHD getrennt starten. Eine Auswahl kann aus einzelnen Instrumenten oder allen sichtbaren, zugeordneten Instrumenten bestehen. Der Abruf speichert Anbieterwerte direkt und läuft auch beim Verlassen der Seite weiter. Die Statusansicht zeigt den letzten Lauf des aktiven Backends. Ein Backend-Neustart beendet laufende Abrufe. Bereits gespeicherte Kurse und Berichte bleiben erhalten.

Ein EODHD-Symbol genügt für den manuellen Kursabruf. Der Zeitplan wird in den Instrument-Stammdaten separat aktiviert. Für SEC EDGAR verwendet der Sammelabruf zuerst die CIK der Gesellschaft. Fehlt sie, kann Stockify eine eindeutige SEC-Quelle aus gespeicherten Berichten verwenden. Bei widersprüchlichen Quellen ist die CIK in den Stammdaten erforderlich. Ohne bisherige SEC-Berichte kann Stockify die CIK bei einer US-ISIN über den Ticker suchen.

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
| `STOCKIFY_MARKET_SEC_REPORT_CRON` | Optionaler SEC-Zeitplan in UTC (Standard `off`). Verwendet die CIK aus den Unternehmensstammdaten, auch ohne Kursfeed. Erfolgreich gespeicherte Berichte werden frühestens nach sieben Tagen erneut angefordert. Der letzte Import je Instrument und Quelle steht in `api_report_sync`. |
| `STOCKIFY_MARKET_SYNC_CRON` | Quarkus-Cron-Ausdruck in UTC, beispielsweise `0 30 22 * * ?`. Standard ist täglich 22:30 UTC. `off` deaktiviert automatische Abfragen. |

Verwende die tatsächliche Handelswährung der Anbieterreihe. Für Pence ist `GBX` möglich. Der Abgleich speichert die gehandelten Kurse im Original. Fremdwährungskurse erscheinen in Research. Für Depotwerte in EUR kann Stockify ab V19 einen passenden Wechselkurs verwenden. Wechselkurse werden manuell oder über die API gepflegt.

Unter Swagger kann der manuelle Abgleich einen Zeitraum von bis zu 730 Tagen über `from` und `to` anfordern. Bei `"fundamentals": true` und passender Zuordnung werden zusätzlich verfügbare Jahreswerte geladen. Ohne Zeitraum lädt der erste Lauf bis zu ein Jahr, spätere Läufe aktualisieren ab dem letzten gespeicherten Datum mit Überlappung. Der letzte Abgleichstatus ist bis zum Neustart abrufbar. Zugriff auf einzelne Datensätze hängt vom Anbieterzugang ab. [EODHD-Tageskurse](https://eodhd.com/financial-apis/api-for-historical-data-and-volumes) · [EODHD-Fundamentaldaten](https://eodhd.com/financial-apis/stock-etfs-fundamental-data-feeds)

## Backup und Wiederherstellung

Im Projektordner mit laufendem PostgreSQL-Container:

```bash
mkdir -p backups
sh backend/scripts/backup.sh "backups/stockify-$(date +%F-%H%M%S).dump"
sh backend/scripts/restore-check.sh backups/DATEINAME.dump stockify_restore_probe
```

Die Wiederherstellungsprobe legt eine neue Datenbank an, lädt den Dump transaktional und zählt Depots, Buchungen und Kurse. Ab V18 prüft sie zusätzlich die Kurszuordnung, die Eigentümer der Berichtsreihen und die Zuordnung jeder Revision zum richtigen Kennzahlensatz. Wähle pro Probe einen frischen Namen mit Präfix `stockify_restore_`. Das Volume und die Dumps enthalten echte Finanzdaten. Bewahre die Sicherung getrennt vom Docker-Volume auf. Ein anschließender Umstieg kann über eine neue Instanz mit `STOCKIFY_JDBC_URL` auf die geprüfte Datenbank erfolgen.

Ab V19 prüft die Wiederherstellungsprobe auch die Stückzahl gebuchter Splits und das Zeitfenster der Wechselkurse. Mit `STOCKIFY_NATIVE_PG=1` verwenden Sicherung und Wiederherstellung lokale PostgreSQL-Programme und die üblichen PG-Verbindungsvariablen. Für die Sicherung ist `PGDATABASE` erforderlich. Das Restore-Ziel muss ein neuer Name mit dem Präfix `stockify_restore_` sein.

## Tests

Die Unit-Tests benötigen Java 25 und Maven. Verwende für den API-Test eine separate Docker-Testdatenbank und synthetische Anmeldedaten.

```bash
mvn -f backend/pom.xml verify
sh backend/scripts/check-catalog-migration.sh
export STOCKIFY_SMOKE_EMAIL=ci-admin@example.test STOCKIFY_SMOKE_PASSWORD=stockify-smoke-password
node backend/scripts/smoke-test.mjs
python3 backend/scripts/check-catalog-exchange.py
```

Für einen direkten Lauf ohne Docker kann `STOCKIFY_TEST_DB=stockify_test_migration` auf eine bereits angelegte isolierte PostgreSQL-Datenbank zeigen. Der Migrationstest baut darin ein eigenes Schema mit befüllten Altversionen auf und rollt die Transaktion zurück. Die HTTP-Tests akzeptieren `STOCKIFY_API_URL` für einen lokalen Quarkus-Server, etwa `http://127.0.0.1:18086`. Dafür eine eigene leere Testdatenbank mit `STOCKIFY_JDBC_URL` konfigurieren. Die HTTP-Tests ändern auch gemeinsame Katalogdaten.

Der API-Test legt separate Depots mit synthetischen Testbuchungen an und ruft `check-market-events.mjs` für Fremdwährungsabrechnung, Stichtagsbewertung, Splitkonkurrenz, Reverse Splits und Brokerduplikate auf. Der enthaltene GitHub-Actions-Workflow führt Frontend- und Backend-Prüfungen, Docker-Smoke-Test und Wiederherstellungsprobe in einer temporären Umgebung aus.

## Katalog zwischen Instanzen übertragen

Alle Austauschendpunkte erfordern eine Admin-Sitzung. POST-Anfragen unter `/api/v1` benötigen zusätzlich `X-Stockify-Request: 1`. Der Pfad über Nuxt beginnt mit `/backend/api/v1`. Die Vorlagen unter `GET /api/v1/catalog/exchange/templates.zip` werden aus denselben Spaltendefinitionen wie der Export erzeugt.

### Marktdatenformat

Eine einzelne CSV wird an der Kopfzeile erkannt. Im ZIP liegen die Dateien auf oberster Ebene oder im Verzeichnis `stockify-data/`. Jede Datei beginnt mit ihrer eigenen Kopfzeile. Die Reihenfolge der Spalten ist frei. UTF-8 mit optionalem BOM, Komma oder Semikolon als Trennzeichen, Dezimalpunkt, Datumsangaben als `YYYY-MM-DD` und Zeitstempel mit UTC-Offset verwenden. Anführungszeichen in zitierten Feldern verdoppeln. Leere Felder stehen für fehlende Werte. Der Import weist doppelte oder unbekannte Spalten zurück.

| Inhalt | Datei | Erforderliche Spalten |
| --- | --- | --- |
| `CATALOG` | `catalog.csv` | `id,name,kind,symbol,currency` |
| `PRICES` | `prices.csv`, `prices-0001.csv` usw. | `instrument_id` oder `isin` und `currency,source,quote_date,close_price` |
| `REPORTS` | `reports.csv` | `instrument_id` oder `issuer` und `fiscal_year,fiscal_period,source,currency,period_end`. Kennzahlen je nach Eigentümer ergänzen. |
| `VALUATIONS` | `valuations.csv` | `instrument_id,source,as_of_date,pe_ttm` |
| `SPLITS` | `splits.csv` | `instrument_id,ex_date,new_units,old_units,source` |
| `FX_RATES` | `fx_rates.csv` | `currency,rate_date,eur_per_unit,source` |

In `catalog.csv` enthalten `sector`, `industry`, `country` und `issuer_country` ausschließlich Codes. Fehlt ein allgemein verwendbarer Code, steht die Bezeichnung in `sector_name`, `industry_name`, `country_name` oder `issuer_country_name`. Pro Wertepaar darf nur eine Spalte befüllt sein. Die internen `CUSTOM_`-Kennungen bleiben lokal. Der Import akzeptiert auch ältere Dateien mit Namen in den Code-Spalten.

Alle exportierten Kursdateien enthalten dieselben Spalten in derselben Reihenfolge, einschließlich `instrument_id` und `isin`. Das gilt für einzelne CSV-Dateien und alle ZIP-Teildateien mit oder ohne Katalog. Fehlt die ISIN, bleibt das Feld leer. Die ISIN ermöglicht den Abgleich bei abweichenden lokalen IDs. Instrumente ohne ISIN benötigen eine passende ID. Verweisen beide Kennungen auf unterschiedliche Instrumente, bricht der Import ab.

`POST /catalog/exchange/export/zip` nimmt eine JSON-Auswahl entgegen. Eine leere ID-Liste umfasst den gesamten Katalog, fehlende `parts` alle Datenarten. Wechselkurse gelten global. Für `export/csv` genau eine Datenart angeben.

```json
{
  "ids": ["example-stock"],
  "parts": ["CATALOG", "PRICES", "REPORTS", "VALUATIONS", "SPLITS", "FX_RATES"]
}
```

Der ZIP-Export beginnt mit `prices.csv` und setzt mit `prices-0002.csv` fort. Jede Kursdatei umfasst vor der Komprimierung höchstens 256 MiB einschließlich Kopfzeile. Stockify teilt nur zwischen vollständigen Datensätzen. Eine einzelne CSV bleibt ungeteilt. Pro Übertragung gelten maximal 512 MiB, bei ZIP zusätzlich 4 GiB entpackt und 1.024 Einträge. Reverse Proxy und temporärer Speicher müssen für den Upload und die Bearbeitungsdauer ausgelegt sein.

### Beispiel für einen Kursdienst

Die folgenden Beispieldaten verwenden eine fiktive Gesellschaft. Für einen ersten Import beide Dateien zusammen als ZIP senden. Spätere Lieferungen können einzelne CSV-Dateien mit abweichenden Dateinamen sein.

`catalog.csv`

```csv
id,name,kind,symbol,currency,isin,country,issuer
example-stock,Example AG,STOCK,EX,EUR,DE0000000001,DE,Example AG
```

`prices.csv`

```csv
isin,currency,source,quote_date,close_price,venue,symbol,volume
DE0000000001,EUR,EXAMPLE.XETRA,2025-01-02,101.25,XETRA,EX,5042
DE0000000001,EUR,EXAMPLE.XETRA,2025-01-03,101.375,XETRA,EX,6125
```

Sende die unveränderten Dateibytes an `POST /catalog/exchange/import/csv?preview=true` oder `POST /catalog/exchange/import/zip?preview=true`. Der Medientyp ist `application/octet-stream`, alternativ `text/csv` oder `application/zip`. Die Vorschau führt die Prüfungen in einer zurückgerollten Transaktion aus. Nach Prüfung dieselben Bytes mit `preview=false` senden. Ohne Parameter wird direkt importiert. Das Ergebnis enthält `added` und `existing` je Datenart. Zwischenzeitliche Änderungen werden beim Speichern berücksichtigt. Die Schnittstelle benötigt eine aktive Admin-Sitzung und akzeptiert keinen Marktdaten-Sync-Schlüssel.

- Gültige Instrumenttypen sind `STOCK`, `ETF`, `BOND_ETF`, `FUND`, `ETC` und `CRYPTO`. Die ID beginnt mit einem Kleinbuchstaben oder einer Ziffer. Danach sind auch Punkt, Bindestrich und Unterstrich zulässig. Verwende einen bekannten dreistelligen Währungscode. Der Import ergänzt leere Profilfelder und gleicht ISIN und lokale IDs ab.
- Die Quelle enthält bis zu 64 Großbuchstaben, Ziffern, Punkte, Binde- oder Unterstriche und beginnt alphanumerisch. `venue` und `symbol` gemeinsam angeben. Ohne beide verwendet Stockify `UNSPECIFIED` und die lokale Instrumenten-ID. `open_price,high_price,low_price` bilden eine Gruppe. `volume` und `adjusted_close` sind optional. `recorded_at` ist für manuelle Kurse reserviert. Keine Gleitkommarundung vor dem Export. Marktwerte unterstützen bis zu 20 Vor- und 18 Nachkommastellen.
- Ein Kursschlüssel umfasst Instrument, Handelsplatz, Symbol, Währung, Quelle und Datum. Ein lokaler Wert bleibt bestehen. Widersprüchliche Kurse innerhalb einer Lieferung, auch über Dateigrenzen hinweg, brechen den Import ab. Bei einem Konflikt wird das gesamte Paket zurückgerollt.
- `issuer_uid` bezeichnet die Gesellschaft über Instanzgrenzen hinweg. Der Import prüft UUID, SEC-CIK und Namen auf Widersprüche. Eine neue UUID bei gleichem Namen benötigt eine übereinstimmende CIK. Der Berichtsexport enthält den wirksamen Stand einschließlich Korrekturen und optionalem `period_start`. `fiscal_period` ist `FY`, `Q1`, `Q2`, `Q3` oder `Q4`. Unternehmenszahlen gehören zum Emittenten, Kennzahlen je Aktie zur jeweiligen Klasse.
- Splits geben das Verhältnis neuer zu alten Anteilen an. Ein abweichendes Verhältnis zum selben Ex-Tag ist ein Konflikt. Wechselkurse sind Euro je Einheit der Fremdwährung. Für diese beiden Datenarten wird der importierende Admin als Bearbeiter eingetragen. Persönliche Depotbuchungen, Passwort-Hashes und Abrufkonfigurationen sind vom Marktdatenexport ausgeschlossen.
