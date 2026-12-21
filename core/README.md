# Stockify Core

Quarkus mit Java 25, PostgreSQL 17 und Flyway. Core verwaltet private Depots pro Konto und den gemeinsamen Katalog. Die erste Registrierung erhält die Rolle `ADMIN`, weitere Konten erhalten `USER`.

[Dokumentation](../docs/README.md) · [Architektur](../docs/architecture.md) · [Lokale Entwicklung](../docs/development.md#core-starten) · [API-Beispiele](../docs/api.md)

## Wegweiser

| Thema | Referenz |
| --- | --- |
| Anwendung starten | [Konfiguration](#start-und-konfiguration) · [REST-Endpunkte](#rest-api) |
| Depot verstehen | [Datenmodell und Berechnung](#datenmodell-und-berechnung) · [Splits und Währungen](#splits-und-wechselkurse-ab-v19) · [Kurswahl](#stammdaten-und-kurswahl) |
| Unternehmen auswerten | [Berichtsmodell](#berichte-schreiben-und-lesen) · [Import per API](#unternehmensberichte-per-api-importieren) |
| Daten aktualisieren | [Market Data anbinden](#abruf-über-market-data) · [Direktabruf](#optionaler-eodhd-abgleich) · [Kontingent](#eodhd-kontingent) |
| Betrieb und Austausch | [Hintergrundaufträge](#datenabrufe-im-admin-bereich) · [Metriken](#betriebsmetriken) · [CSV und ZIP](#katalog-zwischen-instanzen-übertragen) |

## Start und Konfiguration

Starte PostgreSQL wie unter [Lokale Entwicklung](../docs/development.md) beschrieben. Mit einer passenden Datenbankverbindung startet `mvn quarkus:dev` aus `core/` den Entwicklungsserver. `mvn verify` baut und testet Core ohne laufenden Webserver. `docker build .` erzeugt das Image aus diesem Verzeichnis.

Im Entwicklungsbetrieb erreichst du [Swagger UI](http://127.0.0.1:8080/q/swagger-ui/), [OpenAPI](http://127.0.0.1:8080/q/openapi) und [Bereitschaft](http://127.0.0.1:8080/q/health/ready) auf dem lokalen API-Port. Im normalen [Compose-Betrieb](../docs/installation.md) bleibt dieser Port intern. Die [Konfiguration](../docs/configuration.md) beschreibt die Compose-Variablen. Für den [direkten Start](../docs/development.md#einzelne-dienste-ohne-compose) stehen die Standardwerte in [application.properties](src/main/resources/application.properties).

## REST-API

Die [OpenAPI-Beschreibung](src/main/resources/META-INF/openapi.json) definiert die Schnittstelle unter `/api/v1`. Der [Leitfaden für externe Systeme](../docs/api.md) zeigt Anmeldung, Token-Ausstellung, Abfragen und Buchungen. Die folgenden Pfade sind relativ zu `/api/v1`. Für `{portfolioId}` liefert `GET /users/me` das aktuell ausgewählte Depot.

### Konten und Zugänge

| Methode und Pfad | Funktion |
|---|---|
| `POST /registrations`, `POST /sessions` | Eigenes Konto registrieren oder anmelden |
| `GET`, `POST /users`, `GET`, `PUT`, `DELETE /users/{userId}` | Als Admin Nutzer verwalten, ohne die eigene Sitzung zu wechseln. Tokens benötigen dafür die Rolle `ADMIN`. |
| `GET /users/me`, `GET`, `DELETE /sessions/current` | Angemeldetes Konto lesen, Sitzung prüfen oder beenden |
| `PUT /users/me/password` | Mit aktuellem Passwort das eigene Passwort ändern. Ersetzt alle Sitzungen durch eine neue Sitzung. Persönliche Tokens bleiben gültig. |
| `GET`, `POST /users/me/access-tokens`, `GET`, `DELETE /users/me/access-tokens/{tokenId}` | In der Kontositzung persönliche Tokens ausstellen und widerrufen sowie aktive und abgelaufene Tokens auflisten, abrufen und entfernen |
| `GET`, `PUT /users/me/portfolio` | Aktives Depot und zusätzliche Anzeigewährung in einer Sitzung lesen oder ändern |

### Postfach

Die [Postfach-API](../docs/api.md#postfach) trennt den Versand durch Admins vom Lesen und Ändern eigener Nachrichten. Die Tabelle `notification` gehört zum Konto. Beim Löschen des Kontos entfernt PostgreSQL dessen Nachrichten.

Core-Funktionen können den [NotificationPublisher](src/main/java/de/stockify/notification/NotificationPublisher.java) per CDI injizieren. Das folgende Beispiel zeigt den Aufruf für einen einfachen Kurshinweis.

```java
@Inject NotificationPublisher notifications;

void notifyPriceReached(UUID userId, String symbol, String formattedPrice) {
    notifications.publish(userId, new NotificationPublisher.Draft(
            NotificationPublisher.Type.PRICE_ALERT,
            symbol + " hat das Kursziel erreicht",
            "Aktueller Kurs: " + formattedPrice));
}
```

Die aufrufende Funktion bestimmt den Empfänger aus dem zugehörigen Konto und entscheidet, wann ein Ereignis erstmals eintritt. Jeder Aufruf erzeugt eine eigene Nachricht. `publish` nimmt an einer laufenden Transaktion teil oder startet eine neue. Nach dem Einfügen löst es das CDI-Ereignis `NotificationPublisher.Published` mit Konto-ID und Nachricht aus. Änderungen am Lesestatus lösen kein Ereignis aus.

Für spätere E-Mail- oder Push-Zustellung kann ein Beobachter anhand von Konto und Typ die Kanalwahl prüfen und in derselben Transaktion einen Versandauftrag speichern. Ein Worker kann diese Aufträge nach dem Commit abarbeiten. Das CDI-Ereignis selbst ist keine dauerhafte Warteschlange.

Neue Typen ergänzt du in `NotificationPublisher.Type` und `NotificationType` im [OpenAPI-Vertrag](src/main/resources/META-INF/openapi.json). Erzeuge danach über `npm --prefix web run api:generate` im Projektstamm den Client neu und ergänze [Beschriftung und Symbol](../web/app/features/notifications/utils/types.ts). Wenn ein weiteres Core-Modul den Publisher verwendet, trage seine Abhängigkeit von `notification` in [ModuleDependenciesTest](src/test/java/de/stockify/ModuleDependenciesTest.java) ein.

### Kursalarme

[Bedienung](../docs/usage.md#kursalarme) · [API](../docs/api.md#kursalarme) · [Implementierung](src/main/java/de/stockify/pricealert/) · [Datenbank](src/main/resources/db/migration/V47__price_alerts.sql)

`PriceAlertWorker` prüft alle 15 Sekunden die neuesten lokalen Kurse für aktive Kombinationen aus Instrument und Währung. Bei einem neuen Kurstag oder einer Korrektur des letzten Schlusskurses wertet `PriceAlertService` alle betroffenen Alarme aus. Für Drawdowns erfolgt spätestens beim nächsten stündlichen Prüflauf auch eine Neuberechnung des Hochs, wenn bei unverändertem Schlusskurs ältere Kurse ergänzt wurden.

Bei Neuanlage, Änderung und erstmalig verfügbarer Historie zählt nur der letzte Schlusskurs. Danach berücksichtigt der Dienst alle seit dem letzten geprüften Kurstag gespeicherten Tageswerte in zeitlicher Reihenfolge, einschließlich Korrekturen am letzten geprüften Tag. Die erste passende Beobachtung beendet den Alarm. Die Auswertung verwendet die bevorzugte Kursreihe pro Tag und Währung und die Splitfaktoren des gemeinsamen Katalogs. Splits nach dem Setzen eines festen Zielkurses passen dessen Stückelung ebenfalls an.

Pro Kursreihe sperrt der Worker aktive Alarme mit `FOR UPDATE SKIP LOCKED`. Die Fortschreibung des Prüfstands, der Auslösezeitpunkt und die Zustellung über `NotificationPublisher` liegen in derselben Transaktion. Bei einem Fehler kann der nächste Lauf erneut prüfen. Bereits ausgelöste Alarme bleiben als Verlauf erhalten.

### Depots und Buchungen

| Methode und Pfad | Funktion |
|---|---|
| `GET`, `POST /portfolios` | Depots auflisten oder anlegen |
| `GET /portfolios/{portfolioId}` | Depot und Basiswährung lesen |
| `PUT /portfolios/{portfolioId}` | Eigenes Depot mit `{"name":"Sparpläne"}` umbenennen |
| `DELETE /portfolios/{portfolioId}` | Leeres, inaktives Depot löschen. Buchungen, Importe oder Watchlist-Einträge verhindern das Löschen. |
| `GET`, `POST /portfolios/{portfolioId}/transactions` | Buchungen filtern oder manuell erfassen. `GET` unterstützt `from`, `to`, `type`, `instrumentId`, `q`, `limit`, `offset` und `newestFirst` (Standard `false`). |
| `GET /portfolios/{portfolioId}/transactions/overview` | Anzahl, Volumina, Erträge, früheste Buchung, Jahre und Instrument-IDs aller aktiven Buchungen im Depot |
| `POST /portfolios/{portfolioId}/foreign-transactions` | Fremdwährungsbuchung mit Originalwerten und verbindlichem Abrechnungskurs anlegen |
| `GET /portfolios/{portfolioId}/corporate-actions` | Splitvorschläge, Vorbestand, Zielbestand und Buchungsstatus lesen |
| `PUT /portfolios/{portfolioId}/corporate-actions/{actionId}/booking` | Split mit geprüftem Vorbestand buchen |
| `GET /portfolios/{portfolioId}/transactions/{transactionId}` | Aktive Buchung lesen |
| `POST /portfolios/{portfolioId}/transactions/{transactionId}/cancellations` | Buchung stornieren, optional mit `{"reason":"Doppelte Erfassung"}` bis 500 Zeichen |
| `POST /portfolios/{portfolioId}/uploads` | Originaldatei mit dem Abfrageparameter `filename` speichern und Upload-ID erhalten |
| `POST /portfolios/{portfolioId}/import-previews` | Normalisierte Buchungen prüfen |
| `GET`, `POST /portfolios/{portfolioId}/imports` | Importläufe abrufen oder einen Import speichern |
| `GET /portfolios/{portfolioId}/imports/{id}`, `POST /portfolios/{portfolioId}/imports/{id}/attempts` | Status prüfen oder nach einer Zuordnung ausstehende Buchungen übernehmen |
| `GET /portfolios/{portfolioId}/pending-imports` | Vorgemerkte Buchungen und offene Zuordnungen je Datei prüfen |
| `GET /portfolios/{portfolioId}/summary` | Cash, Positionen, FIFO-Ergebnisse und Bewertung zum Stichtag |
| `GET /portfolios/{portfolioId}/stock-comparison` | Depotpositionen und gemeinsame Bewertungsdaten vergleichen |
| `GET /portfolios/{portfolioId}/history?from=2025-12-31&to=2026-03-31` | Tägliche Depotwerte mit Rendite, Drawdown und Kennzeichnung von Datenlücken |
| `GET /portfolios/{portfolioId}/reports` | Jahresvergleich mit Stichtagsvermögen, Wertänderung, Ein- und Auszahlungen, Kursgewinn/-verlust, Rendite und Steuern |
| `GET /portfolios/{portfolioId}/reports/{year}` | Gebuchte Jahres- und Monatsergebnisse mit realisierten Trades |
| `GET /portfolios/{portfolioId}/watchlist` | Beobachtete Instrumente abrufen |
| `PUT`, `DELETE /portfolios/{portfolioId}/watchlist/{instrumentId}` | Instrument auf die Watchlist setzen oder entfernen |

### Katalog und Instrumente

| Methode und Pfad | Funktion |
|---|---|
| `GET`, `POST /catalog/corporate-actions`, `DELETE /catalog/corporate-actions/{id}` | Splits lesen, als Admin anlegen oder ungenutzte Einträge entfernen |
| `GET`, `POST /catalog/fx-rates` | Wechselkurse lesen und als Admin pro Währung, Datum und Quelle pflegen |
| `GET /instruments` | Instrumente mit Kurs und prozentualer Tagesänderung abfragen |
| `POST /instruments/lookup` | Katalogeinträge für 1 bis 500 exakte IDs als JSON-Array lesen. Bei Cookie-Anmeldung benötigt die Abfrage den Header `X-Stockify-Request: 1`. |
| `GET /catalog/references` | Auswahllisten für die Stammdatenpflege lesen |
| `GET`, `POST /catalog/instruments`, `GET`, `PUT`, `DELETE /catalog/instruments/{id}` | Vollständige Instrumentenprofile suchen und pflegen |
| `GET`, `POST /catalog/organizations`, `GET`, `PUT`, `DELETE /catalog/organizations/{id}` | Gesellschaften über eine öffentliche UUID verwalten |
| `GET`, `POST /catalog/{sammlung}`, `GET`, `PUT`, `DELETE /catalog/{sammlung}/{code}` | [Katalog pflegen](../docs/api.md#katalog-pflegen) für `currencies`, `countries`, `sectors`, `industries`, `providers` und `exchanges` |
| `GET /catalog/pending-identifiers` | Als Admin die offenen Zuordnungen aus Importen auflisten |
| `POST /catalog/instruments/{id}/identifier-mappings` | Brokerkennung zuordnen |
| `GET`, `POST /catalog/instruments/{id}/valuations` | Bewertungen eines Instruments lesen oder als Admin speichern |
| `GET /catalog/instruments/{id}/price-feeds` | Lokale Notierungen mit Handelsplatz, Währung, Quelle, Anbietersymbol, letztem Kurstag und Auswahl lesen |
| `PUT`, `DELETE /catalog/instruments/{id}/preferred-price-feed` | Als Admin die bevorzugte Kursreihe festlegen oder zur [automatischen Auswahl](../docs/api.md#kursquelle-auswählen) zurückkehren |
| `GET`, `POST /catalog/instruments/{id}/sync-runs` | Als Admin die Feed-Konfiguration und den letzten Lauf lesen oder einen Abruf starten |
| `GET /instruments/{instrumentId}` | Instrument lesen |
| `GET`, `POST /instruments/{instrumentId}/prices` | Gemeinsame Kursreihen lesen. Mit `preferred=true` je Währung und Tag den bevorzugten Feed wählen. Admins können manuelle und Anbieterkurse speichern. |
| `GET`, `POST /instruments/{instrumentId}/fundamentals` | Jahres- und Quartalskennzahlen lesen oder als Admin speichern |
| `GET /instruments/{instrumentId}/fundamentals/history?year=2024&period=FY&currency=EUR&source=MANUAL` | Als Admin die Fassungen beider Berichtsteile mit Herkunft und Belegen abrufen |
| `POST /instruments/{instrumentId}/fundamentals/import-previews` | Unternehmenszahlen vom Anbieter abrufen und als Admin prüfen |
| `POST /instruments/{instrumentId}/fundamentals/imports` | Als Admin ausgewählte Berichte aus der Vorschau speichern |
| `GET /catalog/exchange/templates.zip` | CSV-Vorlagen für alle Marktdatenarten |
| `POST /catalog/exchange/export/{format}` | Auswahl als `zip` oder `csv` herunterladen |
| `POST /catalog/exchange/import/{format}` | Marktdaten als `zip` oder `csv` einlesen. `?preview=true` prüft ohne Übernahme. |

### Administration und Abrufe

| Methode und Pfad | Funktion |
|---|---|
| `GET /admin/market-data`, `GET`, `POST /admin/market-data/runs`, `GET /admin/market-data/runs/{runId}` | Als Admin Datenstand und Historie prüfen, Sammelabruf starten und verfolgen |
| `GET /admin/market-data/status` | Als Admin den Anbieterstatus aus dem verbundenen Market Data lesen |
| `GET`, `POST /admin/market-data/pull` | Als Admin den [Katalogabgleich](../docs/api.md#katalogabgleich-mit-market-data) prüfen oder starten |
| `GET /admin/metrics` | Als Admin Betriebsmetriken im Prometheus-Textformat abrufen |

### Beträge und Dateiuploads

Geldbeträge, Kurse und Stückzahlen werden als Dezimalstrings übertragen, etwa `"123.45"`. Die Buchungsbeträge sind positiv und der Buchungstyp bestimmt das Vorzeichen. Beim Split beschreibt die Stückzahl eine vorzeichenbehaftete Bestandsänderung. Gebühren sind eigene Buchungen oder Teil einer Handelsbuchung. Die Weboberfläche archiviert die Originaldatei nach Bestätigung über `POST /portfolios/{portfolioId}/uploads?filename=…` als Binärdaten. Beim Buchen übergibt sie normalisierte JSON-Daten und die erhaltene `uploadId`.

## Datenmodell und Berechnung

### Buchungen und Bewertung

- `portfolio` bestimmt die Basiswährung. `instrument` verwaltet Stammdaten mit eindeutiger ISIN, soweit vorhanden.
- `ledger_entry` ist die Quelle für den Buchungsbestand, mit stabiler Sequenz, Buchungsdatum, optionaler Uhrzeit, Referenz, Quelle und Importherkunft. Stornos erhalten den Datensatz mit `voided_at`, dem ausführenden Konto in `voided_by` und dem optionalen Grund in `void_reason`.
- Bei Käufen und Verkäufen ohne übermittelten Bruttobetrag multipliziert das Backend Stückzahl und Stückpreis und rundet kaufmännisch auf die Nachkommastellen der Depotwährung. Ein angegebener Abrechnungsbetrag behält seine Genauigkeit.
- Bei CSV-Zeilen ohne Referenz oder Buchungs-ID erzeugt der Client `csv:sha256:<Hash>:<Nummer>`. Der Hash enthält Datum, UTC-Zeitstempel in Mikrosekunden, Buchungstyp, Instrument und exakte Dezimalwerte. Die Nummer unterscheidet identische Buchungen derselben Datei.
- `import_batch` protokolliert jeden abgeschlossenen Import. Ein Fremdschlüssel bindet Buchungen an Depot, Import-ID und Quelle. Aktive Importreferenzen mit `tr:` und `stockify:` sind je Depot quellenübergreifend eindeutig. Ein Import prüft Referenzen beim Speichern erneut und legt neue Buchungen in einer Transaktion an. Ein widersprüchlicher Trade sperrt auch seine zugehörige Steuerbuchung im selben Importlauf.
- `market_price` speichert eine Beobachtung je Feed und Tag. Die Notierung bestimmt Handelsplatz und Währung. `watchlist_entry` verbindet Depots mit beobachteten Instrumenten.
- `financial_report_export` liefert die aktuellen Berichte einschließlich wirksamer Korrekturen getrennt nach Eigentümer. Der CSV-Export nutzt `instrument_report` für die zusammengeführten Werte je Aktie. Das KGV ist ein dimensionsloser Faktor und EPS wird je Aktie angegeben.
- Für die Stichtagsansicht verwendet die Portfolio-Logik den jüngsten verfügbaren Markt- oder Buchungskurs in Depotwährung. Die Position liefert Bewertungsquelle und Datum. Bei fehlendem Anfangsbestand bleiben Gesamtwert und unbekannte Einstandswerte offen. Belegte Teilergebnisse sind weiterhin abrufbar.
- Manuelle Kurse werden mit Quelle `MANUAL` gespeichert. Je Instrument, Datum und Währung gilt der jeweils zuletzt gespeicherte manuelle Kurs. Ein optionaler Zeitpunkt wird als Offset-Zeitstempel übergeben, etwa `2026-03-02T18:20:00+01:00`. Die Tagesbewertung verwendet das übergebene Kalenderdatum.
- Für jeden Tag im Verlauf gilt pro Instrument der letzte bis dahin in Depotwährung bewertbare Schlusskurs. Der Kurs kann vor dem Zeitraum liegen. Splits nach dem Kurstag passen den Stückpreis an. Ab dem fünften Kalendertag meldet die API `STALE_MARKET_PRICE`, der Jahresvergleich kennzeichnet betroffene Jahre über `staleMarketPrice`. Die Bewertung läuft weiter. Bei der Stichtagsansicht gilt der Hinweis auch für einen verwendeten Buchungskurs.
- Ohne vorherigen Kurs oder bei ungeklärtem Bestand bleibt der Tageswert leer. Bei einer Lücke ohne externe Geldflüsse lässt sich die zeitgewichtete Rendite vom letzten bekannten Depotwert aus fortführen. Fehlt die Basis oder fällt eine Nettoein- oder -auszahlung in die Lücke, kennzeichnet `RETURN_RESTART` den Beginn eines neuen Abschnitts. Rendite und maximaler Drawdown für den gesamten Zeitraum bleiben dann leer. Die Volatilität berücksichtigt vollständige Kalendermonate aus allen Abschnitten. Der Jahresvergleich verwendet den Schlusswert des Vorjahres als Basis.
- Der Kursgewinn im Jahresvergleich ist die Änderung des Wertpapierbestandswerts plus Bruttoverkaufserlöse abzüglich Bruttokaufbeträge. Ein- und Auszahlungen, Zinsen, Dividenden, Gebühren und Steuern werden getrennt erfasst. Der Kursgewinn bleibt ohne belastbare Bewertung an einem der beiden Stichtage offen.

V13 übernimmt bekannte Namen und Codes wie Deutschland und DE in denselben Länderdatensatz. Für nicht zuordenbare Länder bleibt der Code offen. Das ZIP enthält portable Codes, für individuelle Freitexte bleibt der ursprüngliche Name erhalten. Ab V14 speichern Fachtabellen nur die Währungs-ID. API und ZIP lesen den Code aus dem Währungsstamm.

### Tabellen und Sichten

Die [Flyway-Migrationen](src/main/resources/db/migration/) definieren das Datenmodell. Erstelle vor einem Upgrade eine [geprüfte Sicherung](../docs/backup.md).

| Tabellen | Aufgabe |
| --- | --- |
| `"user"`, `sessions` | Konto, aktives Depot und Anmeldesitzungen |
| `access_token` | Persönliche API-Zugänge mit Name, Inhaber, Rolle, Hash und optionaler Ablaufzeit |
| `import_batch` | Ein Datensatz je Depot-Upload mit Eingangszeit, Originaldatei (`bytea`), Status und Ergebniszählern. Offene Buchungen bleiben bis zum Fortsetzen in `pending_payload`. Alte und reine JSON-Importe haben keine Originaldatei. |
| `import_instrument_match` | Zuordnung eines im konkreten Import fehlenden Wertpapiers. Die Import-ID bindet sie an das Depot. |
| `instrument_broker_alias` | Dauerhafte Übersetzung einer Brokerkennung ohne ISIN in ein Kataloginstrument. Weitere Importe verwenden die bereits bestätigte Zuordnung. |
| `currency`, `country`, `sector`, `industry` | Lokale numerische Primärschlüssel. Währungen haben Code, Namen und Symbol. Länder haben Namen und Ländercode. Sektoren und Branchen haben eigene Codes, die Branche verweist über `sector_id` auf ihren Sektor. |
| `organization`, `organization_identifier` | Interne ID, öffentliche UUID und eindeutige externe Kennungen wie SEC-CIK. Die Sicht `organization_profile` ergänzt die CIK zum Profil. |
| `exchange`, `market_listing` | Handelsplatz, lokales Symbol und Handelswährung. Bei Anbieterkürzeln wie US bleibt der MIC bis zur fachlichen Zuordnung offen. |
| `instrument`, `fund_profile` | Wertpapier oder Coin, optionaler Verweis auf den Emittenten und zusätzliche Angaben für Fonds. |
| `market_price_feed`, `market_price` | Quelle einer Notierung und Tageskurse je Feed. Die Sicht `instrument_price` ergänzt Währung, Instrument, Quelle und Priorität. |
| `watchlist_entry`, `ledger_entry` | Beobachtete Instrumente und einzelne Buchungen eines Depots. Der Bestand ergibt sich aus den Buchungen und wirksamen Splits. |
| `data_provider`, `data_source` | Anbieter und optionaler externer Schlüssel einer Reihe. `source_catalog` liefert das bisherige API-Format, etwa `EODHD.EX.XETRA`. |
| `corporate_action` | Ein Splitverhältnis pro Instrument und Ex-Tag. Core berücksichtigt den Split automatisch. Eine Brokerbuchung am selben Tag hat Vorrang. |
| `fx_rate`, `fx_conversion` | Währungspaare und stichtagsbezogene Umrechnung in die Depotwährung. |
| `report_period`, `report_series` | Eigentümer, Geschäftsjahr, Periode, Enddatum und gegebenenfalls Beginn. Eine Reihe ergänzt Quelle, Währung und bei Aktienwerten die Anteilsklasse. |
| `report_revision`, `company_figures`, `share_figures` | Fortlaufende Fassungen, Veröffentlichungs- und Erfassungszeit, Herkunft, Bearbeiter bei manuellen Änderungen sowie verfügbare Belege. Die Beträge bleiben exakte Dezimalwerte. |
| `instrument_price_preference` | Optionale bevorzugte Kursreihe je Instrument für alle Nutzer der Instanz |
| `api_report_sync`, `api_eodhd_feed` | Letzter erfolgreicher Berichtsimport je Instrument und Quelle sowie Feed-Konfiguration. |
| `api_provider_usage` | Tagesverbrauch und vom Anbieter vorgegebene Sperrfrist je Anbieter. |
| `market_sync_run`, `market_sync_item` | Status und Fortschritt manueller und geplanter Sammelabrufe mit Ergebnissen je Instrument. |
| `instrument_sync_status` | Letzter Kursabgleich je Instrument einschließlich Teilfehlern. |

Die Sicht `reported_fundamentals` liefert die aktuellen Werte je Aktie. `financial_report_export` stellt die wirksamen Berichte für den Export zusammen. Die Historie mit früheren Werten ist in `report_history` abrufbar. Migration V41 prüft die ursprünglichen Kennzahlen und die Zuordnung zu den historischen Revisionen vor der Archivlöschung. Bei einer Abweichung bricht sie ab. Das frühere technische Erstellungsdatum der Archivzeile entfällt.

### Splits und Wechselkurse ab V19

**Kapitalmaßnahmen.** Core übernimmt Splits beim direkten Kursabruf oder aus Market Data. Ein Admin kann fehlende Ereignisse mit `{"instrumentId":"acme","exDate":"2025-01-07","newUnits":2,"oldUnits":1,"source":"MANUAL"}` ergänzen. Für einen Reverse Split steht die kleinere Zahl in `newUnits`. Die API vergleicht Verhältnisse als Brüche.

Ab V44 berechnet `portfolio_splits` für jedes Depot die Stückzahländerungen chronologisch aus dem Vorbestand. Depot, FIFO, Verlauf und Jahresberichte verwenden diese Änderungen zu Tagesbeginn. Die ursprünglichen Buchungen und der gesamte Einstand bleiben erhalten. Eine aktive Splitbuchung für dasselbe Instrument am Ex-Tag ersetzt das berechnete Ereignis. Eine Stornierung aktiviert die Berechnung wieder. Ein unbekannter Vorbestand oder eine nicht mit 18 Nachkommastellen darstellbare Stückzahl macht die Bewertung unvollständig, bis die tatsächliche Brokerbuchung vorliegt.

Der Buchungsendpunkt bleibt für vorhandene Clients verfügbar. Er prüft `expectedUnits` und liefert bei Wiederholung dieselbe aktive Buchung. Die folgenden Status beschreiben die Möglichkeit zur expliziten Buchung.

| Status | Bedeutung |
| --- | --- |
| `AVAILABLE` | Automatisch berücksichtigt, optional explizit buchbar |
| `UPCOMING` | Der Ex-Tag liegt in der Zukunft |
| `WAITING` | Automatisch berücksichtigt, explizite Buchung erst nach der vorigen Maßnahme möglich |
| `REVIEW` | Verlauf oder Stückzahl manuell prüfen, etwa bei nicht exakt darstellbaren Bruchstücken |
| `BOOKED` | Bereits durch eine Journalbuchung am Ex-Tag erfasst |
| `APPLIED` | Im Depot mit der Katalogmaßnahme verknüpft |

Ändert eine Korrektur den Vorbestand, müssen betroffene explizit gebuchte Katalogsplits zuerst in umgekehrter Zeitfolge storniert werden. Nach der Korrektur lassen sie sich chronologisch neu buchen. Bei explizit gebuchten Katalogsplits zählt eine deckungsgleiche Brokerbuchung für Instrument und Ex-Tag als Duplikat. Abweichende Stückzahlen führen zu einem Konflikt.

**Depotwahl.** Ein Depot hat eine feste `baseCurrency`. V39 übernimmt für bisherige Depots EUR und erhält die Abrechnungen. Im Web wählt ein Nutzer über `GET` und `PUT /users/me/portfolio` das aktive eigene Depot und optional eine zusätzliche Anzeigewährung für den aktuellen Gesamtwert. Jahresberichte und historische Reihen bleiben in Depotwährung.

**Abrechnung.** `POST /portfolios/{portfolioId}/foreign-transactions` erwartet einen Abrechnungskurs in Depotwährung je Einheit der Originalwährung. Für ein EUR-Depot ergibt `{"booking":{"type":"DEPOSIT","date":"2025-01-06","currency":"USD","amount":"100"},"exchangeRate":"0.92"}` eine Gutschrift von 92 EUR. Die Originaldaten stehen in `settlement`. Betrag und Gebühr werden getrennt auf die Nachkommastellen der Depotwährung gerundet, etwa 0 für JPY, 2 für EUR oder 3 für KWD. Für eigene Währungscodes gelten 2 Stellen. Der Stückpreis behält bis zu 18 Stellen. Jede Abrechnung speichert ihre Rundungsgenauigkeit. Spätere Marktdaten ändern den gebuchten Kurs nicht.

**Bewertung.** `POST /catalog/fx-rates` akzeptiert bis zu 5.000 verschiedene Tage je Anfrage, etwa `{"baseCurrency":"USD","quoteCurrency":"EUR","source":"MANUAL","rates":[{"date":"2025-01-06","rate":"0.92"}]}`. GET liefert maximal 500 Zeilen mit optionalen Filtern `baseCurrency`, `quoteCurrency` und `to`. Für jedes Paar, jede Quelle und jeden Tag darf nur eine Richtung vorliegen. EZB-Reihen verwenden EUR als Basis. Der Gegenkurs wird bei der Bewertung berechnet.

Die Funktion `portfolio_prices` liest für den Stichtag den letzten Kurs je Kursquelle. Für Zeitreihen ermittelt sie den Wechselkurs einmal pro Währungspaar und Kurstag. Die gemeinsame Kurspräferenz je Instrument gilt bei gleichem Kurstag.

Die Funktion `fx_conversion` vergleicht direkte Kurse, Kehrwerte und Kreuzkurse über EUR oder USD bis einschließlich Handelstag. Der ältere Teilkurs bestimmt das Datum eines Kreuzkurses. Das aktuellste Datum gewinnt, bei Gleichstand die direkte Verbindung. Innerhalb eines Paars hat MANUAL am selben Tag Vorrang. GBP und GBX benötigen eigene Reihen. Für mehr als vier Kalendertage alte Wechselkurse melden Stichtag und Verlauf `STALE_FX_RATE`, der Jahresvergleich `staleFx`. Die Berechnung läuft weiter. Bei Umrechnung enthält `valuation.fx` Originalkurs, Währung, Wechselkurs, Datum und Quelle. Die Stichtagsansicht kann auf den letzten Buchungskurs zurückgreifen. Die Zeitreihe markiert Tage ohne verwendbaren Marktkurs als unvollständig.

### Stammdaten und Kurswahl

Die API verwendet `issuerId` für die öffentliche UUID. So bleibt ein umbenannter Emittent mit allen Aktienklassen verknüpft. Eine SEC-CIK identifiziert genau eine Gesellschaft. Bei einem Konflikt mit einer bestehenden Kennung wird der Schreibvorgang abgebrochen. Für unzugeordnete Aktien bleiben Berichte vorläufig beim Instrument. Das erstmalige Verknüpfen übernimmt ihre Historie, sofern Perioden und gemeinsame Werte zusammenpassen. Das Entfernen oder Wechseln einer Gesellschaft mit bestehenden Berichten erfordert eine gezielte Datenmigration.

Neue Länder und Währungen müssen im jeweiligen Stamm vorhanden sein. Bereits erfasste freie Ländernamen bleiben gültig. `SELECT * FROM catalog_review ORDER BY category,name` zeigt Länder ohne Code, Branchen ohne Sektor und individuelle Sektoren zur Nachpflege.

Kurse folgen der Kette `instrument → market_listing → market_price_feed → market_price`. Jeder Feed verweist auf eine Quelle. Katalog, Research, Depot und Jahres-KGV verwenden die Priorität aus `instrument_price`. Für die benötigte Währung zählt zuerst der jüngste zulässige Handelstag, am gleichen Tag zuerst MANUAL, danach die bevorzugte Kursreihe, danach die kleinste Feed-ID. `preferred_instrument_price` liefert je Instrument, Währung und Tag einen solchen Schlusskurs. Für einen Zweitagesvergleich kommen nur Feeds mit beiden Beobachtungen infrage.

V35 übernimmt die bisherige EODHD-Zuordnung einmalig als Kurspräferenz, auch bei deaktiviertem Zeitplan. Spätere Änderungen an `api_eodhd_feed` haben keinen Einfluss auf die Auswahl. Die Präferenz ist lokal und wird beim CSV- oder ZIP-Austausch nicht übertragen. Der Direktabruf verwendet für dasselbe Instrument, Anbietersymbol und dieselbe Währung eine bereits zugeordnete oder eindeutig vorhandene Kursreihe. Ein Kürzel wie `.US` allein bestimmt keinen Handelsplatz.

### Berichte schreiben und lesen

Die Berichtsmaske sendet für eine Änderung genau eine Periode, `scope` mit `COMPANY` oder `SHARE` und die zugehörige `companyRevision` oder `shareRevision` als `expectedRevision`. Der Wert `0` erwartet einen bisher fehlenden Teil. Veraltete Versionen und widersprüchliche Periodengrenzen ergeben HTTP 409. Die API verlangt bei jeder manuellen Eingabe genau eine Periode und eine erwartete Revision. Bei einem neuen Bericht dürfen beide Teile zusammen mit Revision `0` angelegt werden. Anbieterimporte können mehrere Perioden verarbeiten.

`record_report` schreibt gemeinsame Beträge und aktienspezifische Werte getrennt. EPS, Buchwert und Dividende je Aktie sowie bisher je Aktie erfasste Verhältniskennzahlen bleiben der jeweiligen Klasse zugeordnet. Korrekturen von Anbieterdaten erhalten eine eigene Revision mit den abweichenden Werten. Nachfolgeimporte ergänzen oder ändern den Anbieterstand. Leeren eines korrigierten Felds stellt den Anbieterwert oder die Berechnung wieder her. Identische Wiederholungen erzeugen keine weitere Fassung.

`current_report` verbindet die jüngste Basis mit der jüngsten Korrektur. `report_values_at(timestamptz)` berücksichtigt nur bis zum Stichtag erfasste und, soweit das Datum bekannt ist, veröffentlichte Fassungen. Die Veröffentlichung wird auf UTC-Tagesbasis geprüft. Der V14-Stand ist ab Migration verfügbar. Die Abfrage rekonstruiert frühere Kennzahlen innerhalb der heutigen Reihenzuordnung. Historische Emittentenzuordnungen und damalige Feed-Einstellungen sind davon ausgenommen.

### Sektoren und Branchen

Der Katalog bevorzugt den Sektor der Branche und verwendet ersatzweise den Sektor am Instrument. Diese Abfrage findet widersprüchliche Zuordnungen.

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

Die SQL-Funktion vergleicht die Beobachtungen an zwei exakten Stichtagen. Der letzte Parameter wählt splitbereinigte Schlusskurse (`false`) oder anbieterbereinigte Schlusskurse einschließlich Dividenden (`true`). Beide Beobachtungen müssen aus demselben Feed stammen. Bei mehreren vollständigen Reihen gilt dieselbe Priorität wie bei der Tagesbewertung. Altkurse ohne Bereinigungswert bleiben bei bereinigten Vergleichen außen vor.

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

Unter **Einstellungen → Admin → Instrumentenkatalog → Instrument bearbeiten → Berichte** die Abrufquelle wählen, **Vorschau laden** anklicken und die angezeigten Berichte auswählen. Erst **Berichte speichern** übernimmt die Auswahl. Fehlende Anbieterwerte bleiben leer oder behalten bereits gespeicherte Werte derselben Quelle. Manuelle Berichte haben eine eigene Quelle. Die Vorschau gilt 15 Minuten.

- **SEC EDGAR** liefert verfügbare Jahres- und Quartalskennzahlen der letzten fünf Jahre aus strukturierten SEC-Berichten. Für den Direktabruf setze `STOCKIFY_MARKET_SEC_CONTACT` in der `.env` im Hauptverzeichnis auf eine Kontakt-E-Mail und [übernimm die Änderung](../docs/configuration.md#prüfen-und-übernehmen). Stockify sendet diese Adresse im von der SEC verlangten `User-Agent`. Ein API-Key ist nicht erforderlich. US-ISIN und Ticker ermöglichen die automatische Zuordnung. Alternativ lässt sich die SEC-CIK unter **Stammdaten → Gesellschaft** hinterlegen. Die Vorschau zeigt den Namen des SEC-Emittenten zur Kontrolle. [SEC API](https://www.sec.gov/search-filings/edgar-application-programming-interfaces) · [SEC-Zugangsregeln](https://www.sec.gov/search-filings/edgar-search-assistance/accessing-edgar-data)
- **EODHD** verwendet `STOCKIFY_MARKET_EODHD_API_TOKEN` und das im Instrument gespeicherte EODHD-Symbol. Der manuelle Berichtsimport lädt Jahreszahlen ohne zusätzlichen Kursabruf. Der Token muss zum Abruf von Fundamentaldaten berechtigen. [EODHD-Fundamentaldaten](https://eodhd.com/financial-apis/stock-etfs-fundamental-data-feeds)

SEC-Quartale folgen dem Geschäftsjahr des Emittenten. Wenn das einzelne Quartal fehlt, leitet Stockify additive Werte wie Umsatz oder Cashflow aus zusammenpassenden kumulierten Perioden ab. Gewinn je Aktie wird aus dem berichteten Zeitraum übernommen und bleibt bei fehlenden Einzelquartalswerten leer. Deutsche und andere ausländische Aktien können über SEC EDGAR weniger Berichte liefern.

SEC-Berichte können den Buchwert je Aktie aus Eigenkapital und ausstehenden Stammaktien zum gleichen Stichtag ergänzen. Unter **Bewertung, Wachstum und Margen** zeigt die Berichtsmaske berechnete Kennzahlen an. Gespeicherte Eingaben haben in Research Vorrang. Wer wieder die Berechnung verwenden möchte, leert das Feld und speichert den Bericht.

## Abruf über Market Data

Ohne `STOCKIFY_MARKET_DATA_URL` und `STOCKIFY_MARKET_DATA_API_KEY` bleiben die direkten Anbieter aktiv. Mit [beiden Werten](../docs/installation.md#core-mit-market-data-verbinden) liest Core die gespeicherten Kurse, Splits und Berichte einschließlich Vorschau über die REST-API. Bei Wertpapieren verwendet Core die ISIN, bei nativen Coins ohne ISIN das Kürzel in `assetCode`. Core wechselt bei einem Ausfall niemals automatisch zum Direktabruf. Mit `"source":"DIRECT"` verwendet Core für SEC-Berichte und deren Vorschau die eigene Kontaktadresse aus `STOCKIFY_MARKET_SEC_CONTACT`. Für Kurse, Splits und EODHD-Berichte nutzt diese Option den EODHD-Zugang von Core. Ohne Angabe ist bei aktiver Verbindung `MARKET_DATA` voreingestellt.

Der Einzelabruf filtert nach `provider`. Für Berichte und Kryptowährungen kann zusätzlich `providerSymbol` gelten. Core prüft jede Antwort und folgt nur Cursor-Links derselben Abfrage. Für den Vergleich mit früheren Kursimporten zählt die Rohkursrevision `sourceUpdatedAt`. Eine Änderung der Splitbereinigung allein erhöht die Rohkursrevision nicht.

Core unterscheidet leere Ergebnisse von Fehlern bei der Anmeldung, fehlender Leseberechtigung und fehlerhaften Abfragen. Aus Problemantworten übernimmt Core nur bekannte Fehlercodes und verwendet eigene Meldungen. Bei HTTP 429 wiederholt Core die Anfrage einmal, wenn `Retry-After` eine Wartezeit von höchstens fünf Sekunden vorgibt. Längere Wartezeiten erscheinen in der Fehlermeldung.

Admins starten über `POST /api/v1/admin/market-data/pull` einen Katalogabgleich (202). Mit `?full=true` liest Core die gesamte verfügbare Historie erneut. Bei deaktivierter Anbindung oder laufendem Abgleich antwortet Core mit 409. `GET /api/v1/admin/market-data/pull` liefert den aktuellen Schritt, den letzten erfolgreichen Datenstand, die Zahl der Änderungen, mögliche Fehler und den nächsten geplanten Start. Die Übersicht unter `GET /api/v1/admin/market-data` enthält dieselben Angaben im Feld `marketData`. Im Direktbetrieb ist dieses Feld leer.

Jeder konfigurierte Zeitplan startet denselben Abgleich. Der erste Lauf pro Dienstadresse importiert den gesamten Katalog mit Kursen, Splits, Berichten und Wechselkursen. Folgeläufe verwenden standardmäßig `updatedSince` mit einer Stunde Überlappung. Mit `STOCKIFY_MARKET_DATA_FULL_SYNC=true` importiert jeder geplante Lauf die vollständige Historie. Core schreibt den Datenstand zusammen mit dem Import in einer Transaktion. Bei einem Abbruch kann ein Worker den Auftrag nach Ablauf der Reservierung wieder aufnehmen.

Für einen gezielten Kursabruf sendest du `{"mode":"PRICES","instrumentIds":["<Instrument-ID>"]}` an `POST /api/v1/admin/market-data/runs`. Mit `SEC_REPORTS` oder `EODHD_REPORTS` rufst du Berichte ab. Für die Kursauswahl gelten folgende Regeln.

- Bei Wertpapieren übernimmt Core Splits der Quellen `EODHD` und `MANUAL` von `/api/splits` für die ISIN, einschließlich älterer Ex-Tage außerhalb des Kursfensters. Kurse und Splits werden gemeinsam gespeichert. Ein Widerspruch zu einem vorhandenen Split stoppt die Übernahme. Der Einzelabruf zählt neue Ereignisse in `splitsUpserted`. Der Sammelabruf berücksichtigt diese bei `saved`. Es entstehen keine Depotbuchungen.
- Für Wertpapiere liest Core standardmäßig die letzten 365 Tage für die ISIN und speichert jede eindeutig nach Symbol und Währung unterscheidbare EODHD-Reihe getrennt. Die lokale Direktzuordnung schränkt diese Suche nicht ein.
- Bei nativen Coins berücksichtigt der Einzelabruf standardmäßig 365 Tage. Die lokale Zuordnung hat Vorrang, wenn Market Data dazu Kurse liefert. Andernfalls kann Core genau eine andere EODHD-Reihe desselben Coins übernehmen. So ergänzt etwa `BTC-USD.CC` eine vorhandene `BTC-EUR.CC`-Historie. Jede Reihe behält ihre eigene Währung, Quelle und Kursdaten. Die bevorzugte Reihe für die Depotbewertung bleibt unverändert.
- Bei nicht eindeutig trennbaren Notierungen fordert Core zum Katalogabgleich auf. Der Einzelabruf kombiniert keine Kurse verschiedener Notierungen.

Der gemeinsame Katalogzeitstempel bleibt bei Einzelabrufen unverändert. `NO_DATA` steht für fehlende Anbieterwerte, `SAVED` mit `saved: 0` für bereits vorhandene Daten ohne Änderungen.

Der automatische Import übernimmt keine Löschungen und überspringt Kurse, Wechselkurse und Berichte der Quelle `MANUAL`. Dafür bleibt der [manuelle ZIP-Import](../market-data/README.md#manueller-import-in-stockify) verfügbar. Neuere Anbieterstände korrigieren nur versionierte Kurse und Wechselkurse. Eigene Berichtskorrekturen bleiben erhalten.

## Datenabrufe im Admin-Bereich

Je nach [Datenquelle](../docs/architecture.md#woher-kommen-die-marktdaten) liest Core beim Anbieter oder aus dem verbundenen Go-Dienst. Unter **Einstellungen → Admin → Datenabrufe** lassen sich Tageskurse von EODHD und Unternehmensberichte von SEC EDGAR oder EODHD getrennt starten. Eine Auswahl kann aus einzelnen Instrumenten oder allen sichtbaren, zugeordneten Instrumenten bestehen. Der Abruf speichert Anbieterwerte direkt und läuft auch beim Verlassen der Seite weiter. Unter **Letzte Abrufe** sind die zehn jüngsten manuellen und geplanten Läufe sichtbar. `GET /api/v1/admin/market-data/runs?limit=10` liefert bis zu 100 Einträge. Die Ergebnisse pro Instrument bleiben über die Lauf-ID abrufbar.

Pro Datenbank ist ein Sammelabruf gleichzeitig möglich. Ein weiterer manueller Start liefert HTTP 409. Überschneidet sich ein Zeitplan mit einem laufenden Abruf, entfällt dieser Termin mit einer Warnung im Log. Plane die beiden Zeitpläne deshalb zeitversetzt.

Ein Worker prüft alle drei Sekunden, ob Arbeit ansteht. PostgreSQL reserviert jeweils das nächste offene Instrument für 150 Sekunden. Während des HTTP-Aufrufs bleibt keine Datenbanktransaktion offen. Nach einem Neustart läuft der Auftrag nach Ablauf der Reservierung weiter. Abgeschlossene Instrumente werden übersprungen. Eine inzwischen geänderte oder fehlende Zuordnung ergibt einen Fehler für das betroffene Instrument. Nach drei unterbrochenen Versuchen für dasselbe Instrument stoppt der Lauf.

Ein Absturz zwischen Anbieteraufruf und gespeichertem Ergebnis kann einen erneuten Abruf und weitere Kosten auslösen. Die Speicherung verwendet die bestehenden Regeln zum Aktualisieren von Kursen und Berichten. Eine reguläre Wartezeit am Minutenlimit speichert auch den Fortschritt zwischen Kursen, Splits und Berichten.

Ein EODHD-Symbol genügt für den manuellen Kursabruf. Der Zeitplan wird in den Instrument-Stammdaten separat aktiviert. Für SEC EDGAR verwendet der Sammelabruf zuerst die CIK der Gesellschaft. Fehlt sie, kann Stockify eine eindeutige SEC-Quelle aus gespeicherten Berichten verwenden. Bei widersprüchlichen Quellen ist die CIK in den Stammdaten erforderlich. Ohne bisherige SEC-Berichte kann Stockify die CIK bei einer US-ISIN über den Ticker suchen.

### EODHD-Kontingent

Passe die [Limits für den Direktabruf](../docs/configuration.md#direkte-anbieter-in-core) in der `.env` im Hauptverzeichnis an deinen Tarif an. Einzelabrufe, Sammelabrufe und Zeitpläne teilen ein Tagesbudget für ein EODHD-Konto pro Datenbank. Die Reservierung erfolgt vor dem HTTP-Aufruf und zählt auch bei einem Übertragungsfehler. Alle Instanzen müssen denselben Tarif verwenden. Beim Schlüsselwechsel bleibt der bisherige Tagesverbrauch erhalten.

Flyway V33 übernimmt den Tagesverbrauch und die Sperrfrist aus `api_eodhd_quota` und entfernt die alte Tabelle. Die neue Tabelle enthält weder Schlüssel noch Tarifwerte oder einzelne Anfragezeitpunkte. Das gleitende Minutenlimit gilt pro Backend-Prozess und beginnt nach einem Neustart mit einem leeren Zeitfenster. Bei mehreren Instanzen das Minutenbudget auf die Instanzen aufteilen. V34 ergänzt Laufhistorie und Fortschritt. V45 speichert die Quelle je Sammelabruf und das jüngste gelieferte Kursdatum je Instrument. Noch offene Altaufträge ohne gespeicherte Quelle stoppen nach dem Upgrade und müssen neu gestartet werden. Beende vor dem Upgrade alte Backend-Instanzen und lasse laufende Abrufe abschließen.

Andere Anwendungen mit demselben API-Konto sind in diesem Zähler nicht enthalten. Bei einer Tarifgrenze von EODHD pausiert Stockify weitere Abrufe. [EODHD-Tarifgrenzen und Kosten](https://eodhd.com/financial-apis/api-limits)

Der Sammelabruf wartet am lokalen Minutenlimit und setzt seine Arbeit fort. Am Tageslimit endet der Lauf mit den bis dahin gespeicherten Ergebnissen. Offene Instrumente lassen sich für einen neuen Abruf auswählen. SEC EDGAR arbeitet mit einem eigenen Mindestabstand zwischen Anfragen. [SEC-Zugangsregeln](https://www.sec.gov/search-filings/edgar-search-assistance/accessing-edgar-data)

## Optionaler EODHD-Abgleich

Für den Direktbetrieb hinterlege [Anbieterzugänge](../docs/configuration.md#direkte-anbieter-in-core) und [Zeitpläne](../docs/configuration.md#zeitpläne-in-core) in der `.env` im Hauptverzeichnis oder in der Laufzeitumgebung von Core. Symbole, Handelswährungen, SEC-CIK und aktive Feeds pflegst du im Instrumentenkatalog. Übertrage noch benötigte Zuordnungen aus einer früheren `STOCKIFY_MARKET_SYNC_MAPPINGS` einmalig dorthin. Schon angelegte Feeds bleiben erhalten.

Beim Kursabruf für Wertpapiere lädt Core die [Split-Historie](https://eodhd.com/financial-apis/api-splits-dividends) bis heute über das konfigurierte Symbol. Das gilt auch bei eingeschränktem Kurszeitraum oder fehlendem Depotbestand. Jeder Abruf benötigt eine Einheit für Kurse und eine weitere für Splits. Bei Krypto entfällt die Splitabfrage. Scheitert der zweite Schritt, bleiben gespeicherte Kurse erhalten und der Status meldet den Fehler für `SPLITS`. Depotbuchungen bleiben in PostgreSQL.

Verwende die tatsächliche Handelswährung der Anbieterreihe. Für Pence ist `GBX` möglich. Der Abgleich speichert die gehandelten Kurse im Original. Fremdwährungskurse erscheinen in Research. Für Depotwerte rechnet Stockify mit dem zum Handelstag verfügbaren Wechselkurs um. Wechselkurse werden manuell oder über die API gepflegt.

Der manuelle Abgleich verwendet eine Admin-Sitzung oder ein persönliches `ADMIN`-Token. Über `POST /catalog/instruments/{id}/sync-runs` kannst du einen Zeitraum von bis zu 730 Tagen über `from` und `to` anfordern. Ohne `fundamentals` gilt die Einstellung des gespeicherten Feeds. Der Zeitplan braucht dafür nicht aktiv zu sein. Bei `"fundamentals": true` und passender Zuordnung werden zusätzlich verfügbare Jahreswerte geladen. Ohne Zeitraum lädt der erste Lauf bis zu ein Jahr, spätere Läufe aktualisieren ab dem letzten gespeicherten Datum mit Überlappung. Der letzte Abgleichstatus übersteht einen Neustart. Ein abgebrochener synchroner Einzelabruf wird nach zwei Minuten beim nächsten Prüfzyklus als fehlgeschlagen markiert. Geplante Berichte sind sieben Tage nach dem letzten erfolgreichen Import für die Quelle wieder fällig. Zugriff auf einzelne Datensätze hängt vom Anbieterzugang ab. [EODHD-Tageskurse](https://eodhd.com/financial-apis/api-for-historical-data-and-volumes) · [EODHD-Fundamentaldaten](https://eodhd.com/financial-apis/stock-etfs-fundamental-data-feeds)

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

## Katalog zwischen Instanzen übertragen

Einzelne CSVs sind unabhängig vom Dateinamen verwendbar. Das ZIP bündelt dieselben CSVs unter `stockify-data/` oder direkt im Archiv. Alte Pakete mit `catalog.csv` oder ID-Spalten bitte neu exportieren.

### EODHD-Anschluss in instruments.csv

Die optionalen Spalten `eodhd_symbol` und `eodhd_currency` übertragen den Anschluss für manuelle Abrufe auch ohne Kursdaten. Beispielsweise steht `AAPL.US` für das Anbietersymbol und `USD` für die Kurswährung. Bei fehlender Kurswährung gilt `currency`. Ein vorhandener Anschluss bleibt erhalten. Der Import aktiviert weder geplante Abrufe noch Fundamentaldaten. Zugangsdaten, Zeitpläne und Kurspräferenzen bleiben lokal. Das Börsenkürzel des Anbieters ersetzt keinen MIC.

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
- Ein Kurs ist über Instrument, Handelsplatz, Börsensymbol, Währung, Quelle und Datum bestimmt. Ohne Versionsangabe bleiben vorhandene Werte erhalten. Widersprüchliche Kurse für denselben Schlüssel innerhalb einer Lieferung führen zum Abbruch.

### Korrekturen aus Market Data

Ab V36 können `prices.csv` für `EODHD.<Symbol>` und `fx_rates.csv` für `ECB` die optionale Spalte `source_updated_at` enthalten. Das kombinierte Market-Data-ZIP liefert den Änderungszeitpunkt in UTC. Ein späterer Stand aktualisiert dieselbe Kursreihe am selben Tag, wenn der bisherige Wert ebenfalls einen solchen Zeitstempel hat. Die Vorschau zählt diese Änderungen unter `updated`. Wiederholungen und ältere Versionen werden übersprungen.

Bei lokalen Änderungen über die Kurs- und Wechselkurs-API entfällt die importierte Versionsangabe. Damit bleiben diese Werte ebenso wie frühere Importe ohne Zeitstempel geschützt. Manuelle Kurse verwenden weiterhin `recorded_at`.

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
| `prices.csv` | `isin` oder `symbol`, `quote_date,currency,close_price` | [Kursvorlage](../web/public/prices.csv) |
| `instruments.csv` | `symbol,name,kind,currency` | Möglichst die ISIN ergänzen. Typen sind `STOCK`, `ETF`, `BOND_ETF`, `FUND`, `ETC` und `CRYPTO`. |
| `reports.csv` | `isin`, `symbol` oder `organization_name` sowie `fiscal_year,fiscal_period,period_end,currency` | Kennzahlen je nach Eigentümer, Perioden `FY`, `Q1` bis `Q4` |
| `valuations.csv` | `isin` oder `symbol`, `as_of_date,pe_ttm` | Historisches KGV |
| `splits.csv` | `isin` oder `symbol`, `ex_date,new_units,old_units` | Abweichende Splitverhältnisse werden abgewiesen. |
| `fx_rates.csv` | `base_currency,quote_currency,rate_date,rate` | Wechselkurse gelten global. Basis- und Zielwährung sind Pflicht. `rate` gibt die Zieleinheiten je Basiseinheit an. |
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
