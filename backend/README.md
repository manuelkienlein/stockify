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

Die [OpenAPI-Beschreibung](src/main/resources/META-INF/openapi.json) definiert die Schnittstelle unter `/api/v1`. Der [Leitfaden für externe Systeme](../docs/api.md) zeigt Anmeldung, Token-Ausstellung, Abfragen und Buchungen. Die folgenden Pfade sind relativ zu `/api/v1`. Für `{portfolioId}` liefert `GET /users/me` das Standarddepot.

| Methode und Pfad | Funktion |
|---|---|
| `POST /registrations`, `POST /sessions` | Eigenes Konto registrieren oder anmelden |
| `GET`, `POST /users`, `GET`, `PUT`, `DELETE /users/{userId}` | Als Admin Nutzer verwalten, ohne die eigene Sitzung zu wechseln. Tokens benötigen dafür die Rolle `ADMIN`. |
| `GET /users/me`, `DELETE /sessions/current` | Angemeldetes Konto lesen oder Sitzung beenden |
| `PUT /users/me/password` | Mit aktuellem Passwort das eigene Passwort ändern. Ersetzt alle Sitzungen durch eine neue Sitzung. Persönliche Tokens bleiben gültig. |
| `GET`, `POST /users/me/access-tokens`, `GET`, `DELETE /users/me/access-tokens/{tokenId}` | In der Kontositzung persönliche Tokens ausstellen und widerrufen sowie aktive und abgelaufene Tokens auflisten, abrufen und entfernen |
| `GET`, `POST /portfolios` | Depots auflisten oder anlegen |
| `GET /portfolios/{portfolioId}` | Depot und Basiswährung lesen |
| `GET`, `POST /portfolios/{portfolioId}/transactions` | Buchungen filtern oder manuell erfassen. `GET` unterstützt `from`, `to`, `type`, `instrumentId`, `q`, `limit`, `offset` und `newestFirst` (Standard `false`). |
| `GET /portfolios/{portfolioId}/transactions/overview` | Anzahl, Volumina, Erträge, früheste Buchung, Jahre und Instrument-IDs aller aktiven Buchungen im Depot |
| `POST /portfolios/{portfolioId}/foreign-transactions` | Fremdwährungsbuchung mit Originalwerten und verbindlichem Abrechnungskurs anlegen |
| `GET /portfolios/{portfolioId}/corporate-actions` | Splitvorschläge, Vorbestand, Zielbestand und Buchungsstatus lesen |
| `PUT /portfolios/{portfolioId}/corporate-actions/{actionId}/booking` | Split mit geprüftem Vorbestand buchen |
| `GET`, `POST /catalog/corporate-actions`, `DELETE /catalog/corporate-actions/{id}` | Splits lesen, als Admin anlegen oder ungenutzte Einträge entfernen |
| `GET`, `POST /catalog/fx-rates` | Wechselkurse lesen und als Admin pro Währung, Datum und Quelle pflegen |
| `GET /portfolios/{portfolioId}/transactions/{id}` | Aktive Buchung lesen |
| `POST /portfolios/{portfolioId}/transactions/{id}/cancellations` | Buchung stornieren, optional mit `{"reason":"Doppelte Erfassung"}` bis 500 Zeichen |
| `POST /portfolios/{portfolioId}/import-previews` | Normalisierte Buchungen prüfen |
| `GET`, `POST /portfolios/{portfolioId}/imports` | Importläufe abrufen oder einen Import speichern |
| `GET /portfolios/{portfolioId}/imports/{id}`, `POST /portfolios/{portfolioId}/imports/{id}/attempts` | Status prüfen oder nach einer Zuordnung ausstehende Buchungen übernehmen |
| `GET /portfolios/{portfolioId}/summary` | Cash, Positionen, FIFO-Ergebnisse und Bewertung zum Stichtag |
| `GET /portfolios/{portfolioId}/history?from=2025-12-31&to=2026-03-31` | Tägliche Depotwerte mit Rendite, Drawdown und Kennzeichnung von Datenlücken |
| `GET /portfolios/{portfolioId}/reports` | Jahresvergleich mit Stichtagsvermögen, Wertänderung, Ein- und Auszahlungen, Kursgewinn/-verlust, Rendite und Steuern |
| `GET /portfolios/{portfolioId}/reports/{year}` | Gebuchte Jahres- und Monatsergebnisse mit realisierten Trades |
| `GET /instruments` | Instrumente mit Kurs und prozentualer Tagesänderung abfragen |
| `POST /instruments/lookup` | Katalogeinträge für 1 bis 500 exakte IDs als JSON-Array lesen. Bei Cookie-Anmeldung benötigt die Abfrage den Header `X-Stockify-Request: 1`. |
| `GET`, `POST /catalog/instruments`, `GET`, `PUT`, `DELETE /catalog/instruments/{id}` | Vollständige Instrumentenprofile suchen und pflegen |
| `GET`, `POST /catalog/organizations`, `GET`, `PUT`, `DELETE /catalog/organizations/{id}` | Gesellschaften über eine öffentliche UUID verwalten |
| `GET`, `POST /catalog/{sammlung}`, `GET`, `PUT`, `DELETE /catalog/{sammlung}/{code}` | [Katalog pflegen](../docs/api.md#katalog-pflegen) für `currencies`, `countries`, `sectors`, `industries`, `providers` und `exchanges` |
| `POST /catalog/instruments/{id}/identifier-mappings` | Brokerkennung zuordnen |
| `GET`, `POST /catalog/instruments/{id}/sync-runs` | Als Admin die Feed-Konfiguration und den letzten Lauf lesen oder einen Abruf starten |
| `GET /instruments/{id}` | Instrument lesen |
| `GET`, `POST /instruments/{id}/prices` | Gemeinsame Kursreihen lesen. Mit `preferred=true` je Währung und Tag den bevorzugten Feed wählen. Admins können manuelle und Anbieterkurse speichern. |
| `GET`, `POST /instruments/{id}/fundamentals` | Jahres- und Quartalskennzahlen lesen oder als Admin speichern |
| `GET /instruments/{id}/fundamentals/history?year=2024&period=FY&currency=EUR&source=MANUAL` | Als Admin die Fassungen beider Berichtsteile mit Herkunft und Belegen abrufen |
| `POST /instruments/{id}/fundamentals/import-previews` | Unternehmenszahlen vom Anbieter abrufen und als Admin prüfen |
| `POST /instruments/{id}/fundamentals/imports` | Als Admin ausgewählte Berichte aus der Vorschau speichern |
| `GET /catalog/exchange/templates.zip` | CSV-Vorlagen für alle Marktdatenarten |
| `POST /catalog/exchange/export/{format}` | Auswahl als `zip` oder `csv` herunterladen |
| `POST /catalog/exchange/import/{format}` | Marktdaten als `zip` oder `csv` einlesen. `?preview=true` prüft ohne Übernahme. |
| `GET /admin/market-data`, `GET`, `POST /admin/market-data/runs`, `GET /admin/market-data/runs/{runId}` | Als Admin Datenstand und Historie prüfen, Sammelabruf starten und verfolgen |
| `GET /admin/metrics` | Als Admin Betriebsmetriken im Prometheus-Textformat abrufen |
| `GET /portfolios/{portfolioId}/watchlist` | Beobachtete Instrumente abrufen |
| `PUT`, `DELETE /portfolios/{portfolioId}/watchlist/{instrumentId}` | Instrument auf die Watchlist setzen oder entfernen |

Geldbeträge, Kurse und Stückzahlen werden als Dezimalstrings übertragen, etwa `"123.45"`. Die Buchungsbeträge sind positiv und der Buchungstyp bestimmt das Vorzeichen. Beim Split beschreibt die Stückzahl eine vorzeichenbehaftete Bestandsänderung. Gebühren sind eigene Buchungen oder Teil einer Handelsbuchung. Die Weboberfläche archiviert die Originaldatei nach Bestätigung über `POST /portfolios/{portfolioId}/uploads?filename=…` als Binärdaten. Beim Buchen übergibt sie normalisierte JSON-Daten und die erhaltene `uploadId`.

## Datenmodell und Berechnung

- `portfolio` bestimmt die Basiswährung. `instrument` verwaltet Stammdaten mit eindeutiger ISIN, soweit vorhanden.
- `ledger_entry` ist die Quelle für den Buchungsbestand, mit stabiler Sequenz, Buchungsdatum, optionaler Uhrzeit, Referenz, Quelle und Importherkunft. Stornos erhalten den Datensatz mit `voided_at`, dem ausführenden Konto in `voided_by` und dem optionalen Grund in `void_reason`.
- Bei Käufen und Verkäufen ohne übermittelten Bruttobetrag multipliziert das Backend Stückzahl und Stückpreis und rundet kaufmännisch auf Cent. Ein angegebener Abrechnungsbetrag behält seine Genauigkeit.
- Bei CSV-Zeilen ohne Referenz oder Buchungs-ID erzeugt der Client `csv:sha256:<Hash>:<Nummer>`. Der Hash enthält Datum, UTC-Zeitstempel in Mikrosekunden, Buchungstyp, Instrument und exakte Dezimalwerte. Die Nummer unterscheidet identische Buchungen derselben Datei.
- `import_batch` protokolliert jeden abgeschlossenen Import. Ein Fremdschlüssel bindet Buchungen an Depot, Import-ID und Quelle. Aktive Importreferenzen mit `tr:` und `stockify:` sind je Depot quellenübergreifend eindeutig. Ein Import prüft Referenzen beim Speichern erneut und legt neue Buchungen in einer Transaktion an. Ein widersprüchlicher Trade sperrt auch seine zugehörige Steuerbuchung im selben Importlauf.
- `market_price` speichert eine Beobachtung je Feed und Tag. Die Notierung bestimmt Handelsplatz und Währung. `watchlist_entry` verbindet Depots mit beobachteten Instrumenten.
- `financial_report_export` liefert die aktuellen Berichte einschließlich wirksamer Korrekturen getrennt nach Eigentümer. Der CSV-Export nutzt `instrument_report` für die zusammengeführten Werte je Aktie. Das KGV ist ein dimensionsloser Faktor und EPS wird je Aktie angegeben.
- Für die Stichtagsansicht verwendet die Portfolio-Logik den jüngsten verfügbaren EUR-Marktkurs oder Buchungskurs. Die Position liefert Bewertungsquelle und Datum. Bei fehlendem Anfangsbestand bleiben Gesamtwert und unbekannte Einstandswerte offen. Belegte Teilergebnisse sind weiterhin abrufbar.
- Manuelle Kurse werden mit Quelle `MANUAL` gespeichert. Je Instrument, Datum und Währung gilt der jeweils zuletzt gespeicherte manuelle Kurs. Ein optionaler Zeitpunkt wird als Offset-Zeitstempel übergeben, etwa `2026-03-02T18:20:00+01:00`. Die Tagesbewertung verwendet das übergebene Kalenderdatum.
- Für jeden Tag im Verlauf gilt pro Instrument der letzte bis dahin in EUR bewertbare Schlusskurs. Der Kurs kann vor dem Zeitraum liegen. Splits nach dem Kurstag passen den Stückpreis an. Ab dem fünften Kalendertag meldet die API `STALE_MARKET_PRICE`, der Jahresvergleich kennzeichnet betroffene Jahre über `staleMarketPrice`. Die Bewertung läuft weiter. Bei der Stichtagsansicht gilt der Hinweis auch für einen verwendeten Buchungskurs.
- Ohne vorherigen Kurs oder bei ungeklärtem Bestand bleibt der Tageswert leer. Bei einer Lücke ohne externe Geldflüsse lässt sich die zeitgewichtete Rendite vom letzten bekannten Depotwert aus fortführen. Fehlt die Basis oder fällt eine Nettoein- oder -auszahlung in die Lücke, kennzeichnet `RETURN_RESTART` den Beginn eines neuen Abschnitts. Rendite und maximaler Drawdown für den gesamten Zeitraum bleiben dann leer. Die Volatilität berücksichtigt vollständige Kalendermonate aus allen Abschnitten. Der Jahresvergleich verwendet den Schlusswert des Vorjahres als Basis.
- Der Kursgewinn im Jahresvergleich ist die Änderung des Wertpapierbestandswerts plus Bruttoverkaufserlöse abzüglich Bruttokaufbeträge. Ein- und Auszahlungen, Zinsen, Dividenden, Gebühren und Steuern werden getrennt erfasst. Der Kursgewinn bleibt ohne belastbare Bewertung an einem der beiden Stichtage offen.

V13 übernimmt bekannte Namen und Codes wie Deutschland und DE in denselben Länderdatensatz. Für nicht zuordenbare Länder bleibt der Code offen. Das ZIP enthält portable Codes, für individuelle Freitexte bleibt der ursprüngliche Name erhalten. Ab V14 speichern Fachtabellen nur die Währungs-ID. API und ZIP lesen den Code aus dem Währungsstamm.

Das [Schema-PDF](../docs/Stockify-Datenbankschema.pdf) und der [Schema-Audit](../docs/Stockify-Schema-Audit.pdf) beschreiben den Ausgangsstand V14. Die folgende Übersicht berücksichtigt die Migrationen bis V31.

| Tabellen | Aufgabe |
| --- | --- |
| `"user"`, `sessions` | Konto, Standarddepot und Anmeldesitzungen |
| `access_token` | Persönliche API-Zugänge mit Name, Inhaber, Rolle, Hash und optionaler Ablaufzeit |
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
| `api_report_sync`, `api_eodhd_feed` | Letzter erfolgreicher Berichtsimport je Instrument und Quelle sowie Feed-Konfiguration. |
| `api_provider_usage` | Tagesverbrauch und vom Anbieter vorgegebene Sperrfrist je Anbieter. |
| `market_sync_run`, `market_sync_item` | Status und Fortschritt manueller und geplanter Sammelabrufe mit Ergebnissen je Instrument. |
| `instrument_sync_status` | Letzter Kursabgleich je Instrument einschließlich Teilfehlern. |

### Upgrade auf V31

1. Vor dem Versionswechsel alle schreibenden Instanzen einschließlich Zeitplänen anhalten. [Dump erstellen und Wiederherstellung testen](#backup-und-wiederherstellung). Vor dem Wechsel von V11 auf V12 müssen die privaten Altkurse in der bisherigen Admin-Oberfläche geprüft sein.
2. Auf einer V14-Kopie die [zehn Bestandsprüfungen](../docs/Stockify-V14-Pruefungen.sql) ausführen. Die Datei erwartet die V14-Spalten. Unvereinbare Periodenenden, abweichende Importquellen und doppelte aktive Importreferenzen vor dem Upgrade klären. Bei mehrfach belegten CIKs vor dem Upgrade festhalten, zu welcher Gesellschaft die jeweilige Kennung gehört. Ältere Depots ohne Eigentümer gezielt zuordnen. Danach lässt sich die zunächst nur für neue oder geänderte Zeilen geltende Regel mit `ALTER TABLE portfolio VALIDATE CONSTRAINT portfolio_owner_required` validieren.
3. Das Backend zuerst auf der Testkopie starten. Flyway aktiviert mit V15 Journalregeln und geprüfte Referenzen, mit V16 die Emittentenkennung und mit V17 Anbieter und Handelsplätze. V18 verwendet diese Quellen für die Berichtsrevisionen. Für V17 und V18 ein Wartungsfenster und Platz für Archiv, neue Tabellen und Abgleich einplanen.
4. V18 vergleicht den alten und neuen Bestand in beide Richtungen mit `EXCEPT ALL`, einmal je Eigentümer und einmal je Aktie. Bei Abweichungen bricht die Migration ab. Bereits abgeschlossene Flyway-Versionen können dann noch aktiv sein. Vor Freigabe zusätzlich Bestände, Cash und ausgewählte Kursbewertungen vergleichen. Bei mehreren Feeds kann sich der gewählte Kurs beabsichtigt ändern.
5. V19 ergänzt die Katalogtabellen und optionale Journalspalten. Bestandsbuchungen behalten ihre Werte. Aus alten EUR-Beträgen werden keine Fremdwährungsdaten rekonstruiert.
6. V20 entfernt die Hilfstabelle `organization_cik_review` aus V16. Bestätigte CIKs, Gesellschaften und Berichte bleiben erhalten. Bei noch offenen Altfällen protokolliert Flyway die Anzahl und verwirft die unbestätigten Vorschläge. Die CIK der betroffenen Gesellschaft bleibt leer und lässt sich im Instrumentenkatalog ergänzen.
7. V21 gibt der schreibgeschützten Archivtabelle den Namen `financial_report`. Eigene SQL-Abfragen, die ab V18 über `financial_report` aktuelle Berichte gelesen haben, müssen nun `financial_report_export` verwenden.
8. V22 ergänzt die Sektoren „Zyklischer Konsum“ (`CONSUMER_DISCRETIONARY`) und „Nichtzyklischer Konsum“ (`CONSUMER_STAPLES`). Bereits automatisch angelegte Einträge erhalten ihren Code bzw. Anzeigenamen unter derselben ID. Falls Code und Name schon zu verschiedenen Einträgen gehören, bleiben beide erhalten. Der allgemeine Sektor `CONSUMER` bleibt unverändert.
9. V23 führte portable Kennungen für den damaligen Katalogaustausch ein.
10. V24 legt die Tabelle `access_token` an. Bestehende Sitzungen und Konten bleiben unverändert. Es werden keine Tokens automatisch ausgestellt.
11. V25 erweitert die damaligen Token-Berechtigungen um die Benutzerverwaltung.
12. V26 führt die Rollen `USER` und `ADMIN` für persönliche Tokens ein. Neue Tokens erhalten standardmäßig `USER`. Nur Admins können `ADMIN` ausdrücklich anfordern.
13. V27 entfernt die Spalte `access_token.scope`. Falls in einer Installation noch aktive Schlüssel mit alten Einschränkungen existieren, laufen sie bei der Umstellung ab. Schlüssel ohne diese Einschränkungen und alle bereits abgelaufenen Einträge bleiben unverändert.
14. V28 erlaubt persönliche Tokens ohne Ablaufdatum. Nur ein ausdrücklich unbegrenzter Schlüssel hat `expires_at IS NULL`. Ohne Laufzeit gilt der Standard von 30 Tagen. Vorhandene Ablaufdaten bleiben erhalten.
15. V29 ergänzt `instrument_catalog` um `daily_change_pct`. Die Änderung bezieht sich auf den vorherigen verfügbaren Schlusskurs in derselben Währung. Bei fehlendem Vergleich oder einem Split zwischen beiden Kursdaten bleibt der Wert leer.
16. V30 entfernt `instrument_alias` und `instrument.public_id`, sofern die Aliastabelle leer ist. Bei vorhandenen Zuordnungen bleiben beide erhalten und Flyway gibt eine Warnung aus. `instrument_broker_alias` und `organization.public_id` bleiben unverändert.
17. V31 stellt automatisch erzeugte CSV-Referenzen im Journal und in offenen Importen einmalig auf einen exakten Hash um. Originaldateien und Buchungs-IDs bleiben erhalten. Erstelle für spätere Übertragungen einen neuen Export.
18. Die Anwendung erst nach erfolgreicher Probe mit der neuen Version produktiv starten und Schreibzugriffe wieder öffnen. Für den Rückweg vor Freigabe den geprüften Dump mit der dazu passenden Backend-Version verwenden. Nach neuen Buchungen oder Revisionen zunächst die neuen Daten sichern und die zwischenzeitlichen Änderungen abgleichen. Eine ältere Sicherung allein enthält diese Änderungen nicht.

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

**Bewertung.** `POST /catalog/fx-rates` akzeptiert bis zu 5.000 verschiedene Tage je Anfrage, zum Beispiel `{"currency":"USD","source":"MANUAL","rates":[{"date":"2025-01-06","eurPerUnit":"0.92"}]}`. GET liefert maximal 500 Zeilen mit optionalen Filtern `currency` und `to`. Ab V32 gilt der jüngste Wechselkurs vom Handelstag oder einem beliebigen früheren Tag. Ist er am Handelstag älter als vier Kalendertage, melden Stichtagsansicht und Verlauf `STALE_FX_RATE`. Der Verlauf meldet pro Instrument nur den ersten betroffenen Tag. Die Berechnung läuft weiter. Im Jahresvergleich kennzeichnet `staleFx` die betroffenen Jahre. Bei gleichem Datum hat MANUAL Vorrang, danach entscheidet der Quellenname. GBP und GBX benötigen eigene Reihen. Spätere Kurstage sind ausgeschlossen. Ein direkter EUR-Kurs hat am selben Tag Vorrang. Bei Umrechnung enthält `valuation.fx` den Originalkurs, die Währung, den Wechselkurs, seinen Tag und seine Quelle. Die Stichtagsansicht kann auf den letzten Buchungskurs zurückgreifen. Die Zeitreihe markiert Tage ohne verwendbaren Marktkurs als unvollständig.

### Stammdaten und Kurswahl

Die API verwendet `issuerId` für die öffentliche UUID. So bleibt ein umbenannter Emittent mit allen Aktienklassen verknüpft. Eine SEC-CIK identifiziert genau eine Gesellschaft. Bei einem Konflikt mit einer bestehenden Kennung wird der Schreibvorgang abgebrochen. Für unzugeordnete Aktien bleiben Berichte vorläufig beim Instrument. Das erstmalige Verknüpfen übernimmt ihre Historie, sofern Perioden und gemeinsame Werte zusammenpassen. Das Entfernen oder Wechseln einer Gesellschaft mit bestehenden Berichten erfordert eine gezielte Datenmigration.

Neue Länder und Währungen müssen im jeweiligen Stamm vorhanden sein. Bereits erfasste freie Ländernamen bleiben gültig. `SELECT * FROM catalog_review ORDER BY category,name` zeigt Länder ohne Code, Branchen ohne Sektor und individuelle Sektoren zur Nachpflege.

Kurse folgen der Kette `instrument → market_listing → market_price_feed → market_price`. Jeder Feed verweist auf eine Quelle. Katalog, Research, Depot und Jahres-KGV verwenden die Priorität aus `instrument_price`. Für die benötigte Währung zählt zuerst der jüngste zulässige Handelstag, am gleichen Tag zuerst MANUAL, danach der konfigurierte Feed, danach die kleinste Feed-ID. `preferred_instrument_price` liefert je Instrument, Währung und Tag einen solchen Schlusskurs. Für einen Zweitagesvergleich kommen nur Feeds mit beiden Beobachtungen infrage.

### Berichte schreiben und lesen

Die Berichtsmaske sendet für eine Änderung genau eine Periode, `scope` mit `COMPANY` oder `SHARE` und die zugehörige `companyRevision` oder `shareRevision` als `expectedRevision`. Der Wert `0` erwartet einen bisher fehlenden Teil. Veraltete Versionen und widersprüchliche Periodengrenzen ergeben HTTP 409. Die API verlangt bei jeder manuellen Eingabe genau eine Periode und eine erwartete Revision. Bei einem neuen Bericht dürfen beide Teile zusammen mit Revision `0` angelegt werden. Anbieterimporte können mehrere Perioden verarbeiten.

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

Der API-Endpunkt `GET /portfolios/{portfolioId}/stock-comparison` verwendet dieselbe Funktion mit der authentifizierten Benutzer-ID. Schreibzugriffe auf `/catalog/instruments/{id}`, Bewertungen und Zuordnungen verlangen eine Admin-Sitzung oder ein Admin-Token. SQL-Direktzugriffe benötigen eine separat berechtigte Datenbankverbindung.

## Unternehmensberichte per API importieren

Unter **Einstellungen → Admin → Instrumentenkatalog → Unternehmensberichte** die Datenquelle wählen, **Berichte per API laden** anklicken und die angezeigten Berichte auswählen. Erst **Berichte speichern** übernimmt die Auswahl. Fehlende Anbieterwerte bleiben leer oder behalten bereits gespeicherte Werte derselben Quelle. Manuelle Berichte haben eine eigene Quelle. Die Vorschau gilt 15 Minuten.

- **SEC EDGAR** liefert verfügbare Jahres- und Quartalskennzahlen der letzten fünf Jahre aus strukturierten SEC-Berichten. Setze `STOCKIFY_MARKET_SEC_CONTACT` in der lokalen `.env` auf eine Kontakt-E-Mail und starte das Backend neu. Stockify sendet diese Adresse im von der SEC verlangten `User-Agent`. Ein API-Key ist nicht erforderlich. US-ISIN und Ticker ermöglichen die automatische Zuordnung. Alternativ lässt sich die SEC-CIK eingeben. Die Vorschau zeigt den Namen des SEC-Emittenten zur Kontrolle. [SEC API](https://www.sec.gov/search-filings/edgar-application-programming-interfaces) · [SEC-Zugangsregeln](https://www.sec.gov/search-filings/edgar-search-assistance/accessing-edgar-data)
- **EODHD** verwendet `STOCKIFY_MARKET_EODHD_API_TOKEN` und das im Instrument gespeicherte EODHD-Symbol. Der manuelle Berichtsimport lädt Jahreszahlen ohne zusätzlichen Kursabruf. Der Token muss zum Abruf von Fundamentaldaten berechtigen. [EODHD-Fundamentaldaten](https://eodhd.com/financial-apis/stock-etfs-fundamental-data-feeds)

SEC-Quartale folgen dem Geschäftsjahr des Emittenten. Wenn das einzelne Quartal fehlt, leitet Stockify additive Werte wie Umsatz oder Cashflow aus zusammenpassenden kumulierten Perioden ab. Gewinn je Aktie wird aus dem berichteten Zeitraum übernommen und bleibt bei fehlenden Einzelquartalswerten leer. Deutsche und andere ausländische Aktien können über SEC EDGAR weniger Berichte liefern.

SEC-Berichte können den Buchwert je Aktie aus Eigenkapital und ausstehenden Stammaktien zum gleichen Stichtag ergänzen. Unter **Bewertung, Wachstum und Margen** zeigt die Berichtsmaske berechnete Kennzahlen an. Gespeicherte Eingaben haben in Research Vorrang. Wer wieder die Berechnung verwenden möchte, leert das Feld und speichert den Bericht.

## Datenabrufe im Admin-Bereich

Unter **Einstellungen → Admin → Datenabrufe** lassen sich Tageskurse von EODHD und Unternehmensberichte von SEC EDGAR oder EODHD getrennt starten. Eine Auswahl kann aus einzelnen Instrumenten oder allen sichtbaren, zugeordneten Instrumenten bestehen. Der Abruf speichert Anbieterwerte direkt und läuft auch beim Verlassen der Seite weiter. Unter **Letzte Abrufe** sind die zehn jüngsten manuellen und geplanten Läufe sichtbar. `GET /api/v1/admin/market-data/runs?limit=10` liefert bis zu 100 Einträge. Die Ergebnisse pro Instrument bleiben über die Lauf-ID abrufbar.

Pro Datenbank ist ein Sammelabruf gleichzeitig möglich. Ein weiterer manueller Start liefert HTTP 409. Überschneidet sich ein Zeitplan mit einem laufenden Abruf, entfällt dieser Termin mit einer Warnung im Log. Plane die beiden Zeitpläne deshalb zeitversetzt.

Ein Worker prüft alle drei Sekunden, ob Arbeit ansteht. PostgreSQL reserviert jeweils das nächste offene Instrument für 150 Sekunden. Während des HTTP-Aufrufs bleibt keine Datenbanktransaktion offen. Nach einem Neustart läuft der Auftrag nach Ablauf der Reservierung weiter. Abgeschlossene Instrumente werden übersprungen. Eine inzwischen geänderte oder fehlende Zuordnung ergibt einen Fehler für das betroffene Instrument. Nach drei unterbrochenen Versuchen für dasselbe Instrument stoppt der Lauf.

Ein Absturz zwischen Anbieteraufruf und gespeichertem Ergebnis kann einen erneuten Abruf und weitere Kosten auslösen. Die Speicherung verwendet die bestehenden Regeln zum Aktualisieren von Kursen und Berichten. Eine reguläre Wartezeit am Minutenlimit speichert auch den Fortschritt zwischen Kursen und Berichten.

Ein EODHD-Symbol genügt für den manuellen Kursabruf. Der Zeitplan wird in den Instrument-Stammdaten separat aktiviert. Für SEC EDGAR verwendet der Sammelabruf zuerst die CIK der Gesellschaft. Fehlt sie, kann Stockify eine eindeutige SEC-Quelle aus gespeicherten Berichten verwenden. Bei widersprüchlichen Quellen ist die CIK in den Stammdaten erforderlich. Ohne bisherige SEC-Berichte kann Stockify die CIK bei einer US-ISIN über den Ticker suchen.

### EODHD-Kontingent

Setze die Werte passend zu deinem Tarif in der lokalen `.env` und starte das Backend mit der aktualisierten Konfiguration. Einzelabrufe, Sammelabrufe und Zeitpläne teilen ein Tagesbudget für ein EODHD-Konto pro Datenbank. Die Reservierung erfolgt vor dem HTTP-Aufruf und zählt auch bei einem Übertragungsfehler. Alle Instanzen müssen denselben Tarif verwenden. Beim Schlüsselwechsel bleibt der bisherige Tagesverbrauch erhalten.

Flyway V33 übernimmt den Tagesverbrauch und die Sperrfrist aus `api_eodhd_quota` und entfernt die alte Tabelle. Die neue Tabelle enthält weder Schlüssel noch Tarifwerte oder einzelne Anfragezeitpunkte. Das gleitende Minutenlimit gilt pro Backend-Prozess und beginnt nach einem Neustart mit einem leeren Zeitfenster. Bei mehreren Instanzen das Minutenbudget auf die Instanzen aufteilen. V34 ergänzt Laufhistorie und Fortschritt. Beende vor dem Upgrade alte Backend-Instanzen und lasse laufende Abrufe abschließen.

Andere Anwendungen mit demselben API-Konto sind in diesem Zähler nicht enthalten. Bei einer Tarifgrenze von EODHD pausiert Stockify weitere Abrufe. [EODHD-Tarifgrenzen und Kosten](https://eodhd.com/financial-apis/api-limits)

| Variable | Standard | Bedeutung |
|---|---:|---|
| `STOCKIFY_MARKET_EODHD_DAILY_CALLS` | 20 | Credits pro UTC-Tag. Stockify reserviert 1 für Tageskurse und 10 für Berichte. |
| `STOCKIFY_MARKET_EODHD_REQUESTS_PER_MINUTE` | 20 | HTTP-Anfragen pro Prozess im gleitenden 60-Sekunden-Fenster (1 bis 1.000). |

Der Sammelabruf wartet am lokalen Minutenlimit und setzt seine Arbeit fort. Am Tageslimit endet der Lauf mit den bis dahin gespeicherten Ergebnissen. Offene Instrumente lassen sich für einen neuen Abruf auswählen. SEC EDGAR arbeitet mit einem eigenen Mindestabstand zwischen Anfragen. [SEC-Zugangsregeln](https://www.sec.gov/search-filings/edgar-search-assistance/accessing-edgar-data)

## Optionaler EODHD-Abgleich

Hinterlege den API-Schlüssel lokal in der nicht versionierten `.env` oder stelle ihn dem Backend über die Laufzeitumgebung bereit. Der Instrumentenkatalog ist die einzige Quelle für Symbole, Handelswährungen, SEC-CIK und Feed-Aktivierung. `STOCKIFY_MARKET_SYNC_MAPPINGS` entfällt. Schon angelegte Feeds bleiben erhalten. Nur in der alten ENV-Datei vorhandene Zuordnungen müssen einmalig in den Katalog übernommen werden.

Depotbuchungen bleiben in PostgreSQL. EODHD erhält die konfigurierten Anbietersymbole und Datumsbereiche zur Abfrage von Tageskursen und Finanzberichten.

| Variable | Wert |
|---|---|
| `STOCKIFY_MARKET_EODHD_API_TOKEN` | API-Token des gewählten EODHD-Zugangs |
| `STOCKIFY_MARKET_SEC_REPORT_CRON` | Optionaler SEC-Zeitplan in UTC (Standard `off`). Verwendet die CIK aus den Unternehmensstammdaten, auch ohne Kursfeed. Erfolgreich gespeicherte Berichte werden frühestens nach sieben Tagen erneut angefordert. Der letzte Import je Instrument und Quelle steht in `api_report_sync`. |
| `STOCKIFY_MARKET_SYNC_CRON` | Quarkus-Cron-Ausdruck in UTC, beispielsweise `0 30 22 * * ?`. Standard ist täglich 22:30 UTC. `off` deaktiviert automatische Abfragen. |

Verwende die tatsächliche Handelswährung der Anbieterreihe. Für Pence ist `GBX` möglich. Der Abgleich speichert die gehandelten Kurse im Original. Fremdwährungskurse erscheinen in Research. Für Depotwerte in EUR kann Stockify ab V19 einen passenden Wechselkurs verwenden. Wechselkurse werden manuell oder über die API gepflegt.

Der manuelle Abgleich verwendet eine Admin-Sitzung oder ein persönliches `ADMIN`-Token. Über `POST /catalog/instruments/{id}/sync-runs` kannst du einen Zeitraum von bis zu 730 Tagen über `from` und `to` anfordern. Ohne `fundamentals` gilt die Einstellung des aktivierten Feeds. Bei `"fundamentals": true` und passender Zuordnung werden zusätzlich verfügbare Jahreswerte geladen. Ohne Zeitraum lädt der erste Lauf bis zu ein Jahr, spätere Läufe aktualisieren ab dem letzten gespeicherten Datum mit Überlappung. Der letzte Abgleichstatus übersteht einen Neustart. Ein abgebrochener synchroner Einzelabruf wird nach zwei Minuten beim nächsten Prüfzyklus als fehlgeschlagen markiert. Geplante Berichte sind sieben Tage nach dem letzten erfolgreichen Import für die Quelle wieder fällig. Zugriff auf einzelne Datensätze hängt vom Anbieterzugang ab. [EODHD-Tageskurse](https://eodhd.com/financial-apis/api-for-historical-data-and-volumes) · [EODHD-Fundamentaldaten](https://eodhd.com/financial-apis/stock-etfs-fundamental-data-feeds)

## Betriebsmetriken

`GET /api/v1/admin/metrics` liefert Prometheus-Text mit einer Admin-Sitzung oder einem persönlichen `ADMIN`-Bearer-Token. Verwende für den Abruf über das Netzwerk HTTPS und hinterlege den Token außerhalb der Konfigurationsdatei. Ein solches Token hat auch die übrigen Adminrechte. Für die Verfügbarkeit des Dienstes gibt es weiterhin `/q/health/ready` und `/q/health/live`.

| Messwerte | Bedeutung |
|---|---|
| `stockify_http_requests_total`, `stockify_http_request_duration_seconds_sum` und `_count` | REST- und Anbieteranfragen je Prozess, aufgeschlüsselt nach Ziel (`api`, `eodhd`, `sec`). Der Anfragezähler unterscheidet HTTP-Statusgruppen und Transportfehler. |
| `stockify_jvm_uptime_seconds`, `stockify_jvm_heap_used_bytes` | Laufzeit und Heap-Belegung des Backends |
| `stockify_eodhd_*` | Tagesbudget und Restcredits, Minutenlimit und aktuelle Anfragen sowie Ende der Anbietersperre als Unix-Zeit oder 0 |
| `stockify_sync_running`, `stockify_sync_pending_items`, `stockify_sync_expired_leases` | Laufende Aufträge, offene Instrumente und abgelaufene Reservierungen |
| `stockify_sync_stopped_last_day`, `stockify_sync_failed_items_last_day` | Gestoppte Läufe und fehlerhafte Instrumente in den während der letzten 24 Stunden beendeten Läufen |
| `stockify_sync_last_success_timestamp_seconds` | Unix-Zeit des letzten abgeschlossenen Sammelabrufs ohne Fehler oder 0 |

HTTP-Zähler starten nach einem Neustart bei null. Die Datenbankwerte zu Jobs und Tagesbudget sind für alle Instanzen identisch und dürfen beim Monitoring nur einmal gezählt werden. Labels enthalten keine URLs, Instrumente, Konten oder Zugangsdaten.

## Backup und Wiederherstellung

Im Projektordner mit laufendem PostgreSQL-Container:

```bash
mkdir -p backups
sh backend/scripts/backup.sh "backups/stockify-$(date +%F-%H%M%S).dump"
sh backend/scripts/restore-check.sh backups/DATEINAME.dump stockify_restore_probe
```

Die Wiederherstellungsprobe legt eine neue Datenbank an, lädt den Dump transaktional und zählt Depots, Buchungen und Kurse. Ab V18 prüft sie zusätzlich die Kurszuordnung, die Eigentümer der Berichtsreihen und die Zuordnung jeder Revision zum richtigen Kennzahlensatz. Wähle pro Probe einen frischen Namen mit Präfix `stockify_restore_`. Das Volume und die Dumps enthalten echte Finanzdaten. Bewahre die Sicherung getrennt vom Docker-Volume auf. Ein anschließender Umstieg kann über eine neue Instanz mit `STOCKIFY_JDBC_URL` auf die geprüfte Datenbank erfolgen.

Ab V19 prüft die Wiederherstellungsprobe auch die Stückzahl gebuchter Splits und den Ausschluss zukünftiger Wechselkurse. Mit `STOCKIFY_NATIVE_PG=1` verwenden Sicherung und Wiederherstellung lokale PostgreSQL-Programme und die üblichen PG-Verbindungsvariablen. Für die Sicherung ist `PGDATABASE` erforderlich. Das Restore-Ziel muss ein neuer Name mit dem Präfix `stockify_restore_` sein.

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

Der [Wiederaufnahmetest](scripts/check-sync-recovery.sh) benötigt ein laufendes Backend und dieselbe isolierte `STOCKIFY_TEST_DB`. Er legt einen unterbrochenen Testlauf an und prüft, dass der Worker nur die offenen Instrumente bearbeitet. Die Test-IDs haben keine Zuordnung und lösen keine Anbieteranfragen aus. Der Lauf bleibt für den anschließenden API-Test in der Testdatenbank.

Der [Verwaltungstest](scripts/check-administration.mjs) prüft Nutzer- und Katalogpflege, abgewiesene Löschungen und den Widerruf von Zugängen. Der API-Test vergleicht den veröffentlichten OpenAPI-Vertrag mit der Projektdatei und prüft Ausstellung, Berechtigungen und Widerruf von Tokens. Er legt separate Depots mit synthetischen Testbuchungen an und ruft `check-market-events.mjs` für Fremdwährungsabrechnung, Stichtagsbewertung, Splitkonkurrenz, Reverse Splits und Brokerduplikate auf. Der enthaltene GitHub-Actions-Workflow führt Frontend- und Backend-Prüfungen, Docker-Smoke-Test und Wiederherstellungsprobe in einer temporären Umgebung aus.

## Katalog zwischen Instanzen übertragen

Einzelne CSVs sind unabhängig vom Dateinamen verwendbar. Das ZIP bündelt dieselben CSVs unter `stockify-data/` oder direkt im Archiv. Alte Pakete mit `catalog.csv` oder ID-Spalten bitte neu exportieren.

### Tageskurse

Für ein bekanntes Wertpapier reichen vier Spalten. Die Beispiele verwenden fiktive Daten.

```csv
isin,quote_date,currency,close_price
DE0000000001,2025-01-02,EUR,101.25
```

Mehrere Anbieter oder Handelsplätze lassen sich mit zusätzlichen Spalten unterscheiden.

```csv
isin,symbol,quote_date,currency,close_price,source,venue,listing_symbol,volume
DE0000000001,EX,2025-01-03,EUR,101.375,EXAMPLE,XETRA,EX,5042
```

- Eine angegebene ISIN ist maßgeblich. Eine unbekannte ISIN führt auch bei bekanntem Symbol zum Abbruch. Ohne ISIN ist ein im Zielkatalog eindeutiges `symbol` erforderlich. Groß- und Kleinschreibung des Symbols spielen für den Abgleich keine Rolle.
- `symbol` bezeichnet das Wertpapier. `listing_symbol` ist sein Kürzel am jeweiligen Handelsplatz. Ohne `venue` und `listing_symbol` verwendet Stockify die Standardnotierung. Der Export lässt ihre internen Ersatzwerte leer.
- Die optionale `source` unterscheidet Kursreihen. Sie besteht aus bis zu 64 Großbuchstaben, Ziffern, Punkten, Binde- und Unterstrichen und beginnt alphanumerisch. Der Teil vor dem ersten Punkt kennzeichnet den Anbieter. Fehlt die Quelle, gilt `CSV`.
- `open_price,high_price,low_price` gemeinsam befüllen oder leer lassen. `volume` und `adjusted_close` sind optional. `recorded_at` ist für manuelle Kurse mit Quelle `MANUAL` reserviert.
- Ein Kurs ist über Instrument, Handelsplatz, Börsensymbol, Währung, Quelle und Datum bestimmt. Vorhandene Werte bleiben erhalten. Widersprüchliche Kurse für denselben Schlüssel innerhalb einer Lieferung führen zum Abbruch.

### Instrumente und Berichte

Bei einer neuen Aktie kann das ZIP die Stammdaten in `instruments.csv` enthalten. Ein neues Unternehmen lässt sich direkt über den Namen anlegen. Für weitere Unternehmensdaten gibt es `organizations.csv`. Eine bekannte SEC-CIK erkennt ein Unternehmen auch bei abweichender Schreibweise. Andernfalls gilt der exakte Unternehmensname. Widersprüche zwischen Name und CIK stoppen den Import.

```csv
isin,symbol,name,kind,currency,organization_name,sec_cik,country_code,sector_code
DE0000000001,EX,Example AG,STOCK,EUR,Example AG,0000123456,DE,TECHNOLOGY
```

In `reports.csv` stehen die wirksamen Unternehmens- und Aktienkennzahlen einschließlich Korrekturen gemeinsam je Instrument, Geschäftsjahr, Periode, Quelle und Währung. Bei mehreren Aktienklassen können sich die Unternehmenszahlen wiederholen. Summen über Unternehmen dürfen jede Gesellschaft nur einmal zählen. Intern speichert Stockify gemeinsame Kennzahlen einmal. Für ein Unternehmen ohne zugeordnete Aktie bleibt ein eigenständiger Bericht über `organization_name` möglich.

```csv
isin,symbol,organization_name,sec_cik,fiscal_year,fiscal_period,period_end,currency,source,revenue,eps
DE0000000001,EX,Example AG,0000123456,2024,FY,2024-12-31,EUR,EXAMPLE,1500000,3.75
```

### CSV-Vorlagen

UTF-8 mit optionalem BOM, Komma oder Semikolon als Trennzeichen, Dezimalpunkt und Datum als `YYYY-MM-DD` verwenden. Die Reihenfolge der Spalten ist frei. Optionale Spalten dürfen fehlen. Leere Felder stehen für fehlende Werte. Der Import weist doppelte oder unbekannte Spalten zurück. Die vollständigen Kopfzeilen liefert `GET /api/v1/catalog/exchange/templates.zip`.

| Datei | Erforderliche Spalten | Hinweise |
| --- | --- | --- |
| `prices.csv` | `isin` oder `symbol`, `quote_date,currency,close_price` | [Kursvorlage](../public-assets/prices.csv) |
| `instruments.csv` | `symbol,name,kind,currency` | Möglichst die ISIN ergänzen. Typen sind `STOCK`, `ETF`, `BOND_ETF`, `FUND`, `ETC` und `CRYPTO`. |
| `reports.csv` | `isin`, `symbol` oder `organization_name` sowie `fiscal_year,fiscal_period,period_end,currency` | Kennzahlen je nach Eigentümer, Perioden `FY`, `Q1` bis `Q4` |
| `valuations.csv` | `isin` oder `symbol`, `as_of_date,pe_ttm` | Historisches KGV |
| `splits.csv` | `isin` oder `symbol`, `ex_date,new_units,old_units` | Abweichende Splitverhältnisse werden abgewiesen. |
| `fx_rates.csv` | `currency,rate_date,eur_per_unit` | Wechselkurse gelten global. |
| `organizations.csv` | `organization_name` | Optional `sec_cik,country_code,industry_code,description` |
| `countries.csv` | `country_code,country_name` | Zweistelliger Code, bei historischen Freitexten ggf. leer |
| `currencies.csv` | `currency_code,currency_name` | Dreistelliger Code, optional `symbol` |
| `sectors.csv` | `sector_code,sector_name` | Etwa `TECHNOLOGY,Technologie` |
| `industries.csv` | `industry_name` | Optional `sector_name`, `industry_code` und `sector_code` |
| `exchanges.csv` | `venue,venue_name` | Optional `mic` |
| `providers.csv` | `provider_code,provider_name` | Ohne Zugangsdaten |

In `organizations.csv` und `instruments.csv` werden Länder, Branchen und Sektoren über die Spalte mit Endung `_code` oder alternativ über `_name` referenziert. Eigene Branchen und Sektoren können dabei entstehen. Unbekannte Währungen und Länder benötigen die zugehörige Stammdatendatei. Alle Datenarten lassen sich separat importieren.

### Branchen und Sektoren

`industries.csv` enthält den Branchennamen und bei jeder zugeordneten Branche den Sektornamen. Öffentliche Codes ergänzen die Namen, interne Kennungen bleiben leer.

```csv
industry_code,industry_name,sector_code,sector_name
SEMICONDUCTORS,Halbleiter,TECHNOLOGY,Technologie
,Quantencomputer,TECHNOLOGY,Technologie
```

Beim Import genügen `industry_name,sector_name`. Beide Codes dürfen auch als Spalten entfallen. Neue Sektoren können direkt mit ihrem Namen und optionalem Code angelegt werden. Ein allein angegebener Sektorcode muss bereits bekannt oder in `sectors.csv` enthalten sein. Ohne Sektorangabe bleibt eine bestehende Zuordnung erhalten. Eine abweichende Zuordnung stoppt den Import.

### API

Alle Endpunkte erfordern eine Admin-Sitzung oder ein Admin-Token. POST-Anfragen mit Sitzungscookie benötigen zusätzlich `X-Stockify-Request: 1`. Über Nuxt beginnt der Pfad mit `/backend/api/v1`.

`POST /catalog/exchange/export/csv` exportiert eine Datenart. Für ein Paket mit mehreren Datenarten unterstützt `POST /catalog/exchange/export/zip` beispielsweise diese Auswahl.

```json
{"ids": [], "parts": ["PRICES", "REPORTS"], "includeDependencies": true}
```

Die lokalen Katalogkennungen in `ids` dienen nur dem Auswahlfilter. Eine leere Liste wählt den gesamten Katalog. ZIP ergänzt standardmäßig die benötigten Stammdaten. Mit `includeDependencies: false` werden ausschließlich die gewählten Dateien exportiert. Bei 256 MiB einschließlich Kopfzeile setzt der Export `prices.csv` in `prices-0002.csv` usw. fort. Eine einzelne CSV bleibt ungeteilt. Pro Übertragung gelten maximal 512 MiB, bei ZIP zusätzlich 4 GiB entpackt und 1.024 Einträge.

Sende die Dateibytes an `POST /catalog/exchange/import/csv?preview=true` oder `POST /catalog/exchange/import/zip?preview=true`. Der Medientyp ist `application/octet-stream`, alternativ `text/csv` oder `application/zip`. Die Vorschau führt die Prüfungen in einer zurückgerollten Transaktion aus. Die Antwort ist eine Liste mit `dataset`, `added`, `updated` und `skipped` je Dateiart. Fehlende Stammdatenfelder werden ergänzt, bestehende Werte bleiben erhalten. Zur Übernahme dieselben Bytes ohne `preview=true` senden. Bei einem Fehler wird die gesamte Lieferung zurückgerollt.
