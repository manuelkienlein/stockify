# Architektur und Datenfluss

[Dokumentation](README.md) · [Datenmodell](data-model.md) · [Lokal entwickeln](development.md) · [API verwenden](api.md)

Stockify kann mit drei Diensten ein Depot verwalten. **Web** zeigt die Oberfläche und leitet Anfragen weiter. **Core** prüft Rechte, verbucht Transaktionen und berechnet das Depot. **PostgreSQL** speichert die Daten. Der optionale Dienst **Market Data** sammelt Marktdaten unabhängig von Nutzerkonten und Depots.

## Welche Komponenten sprechen miteinander?

Die Pfeile zeigen, wer die Verbindung aufbaut. Die gestrichelten Wege sind optional. Core verwendet je nach [Konfiguration](configuration.md#market-data) den Direktzugriff oder die Verbindung zu Market Data.

```mermaid
flowchart TD
    browser["Browser oder API-Client"] --> web["Web · Nuxt"]
    web --> core["Core · Quarkus"]
    core --> db[("PostgreSQL · stockify")]
    core -. "Direktabruf" .-> providers["EODHD und SEC EDGAR"]
    core -. "Lesezugriff, optional Verwaltung" .-> md["Market Data · Go"]
    md --> marketdb[("PostgreSQL · marketdata")]
    md --> providers
    md --> ecb["EZB"]
```

Der Browser ruft etwa `/backend/api/v1/portfolios` auf. Die [Nuxt-Serverroute](../web/server/routes/backend/) entfernt `/backend` und leitet `/api/v1/portfolios` an Core weiter. Sie lässt die API unter `/api/v1/` sowie die Bereitschaftsprüfung `/q/health/ready` durch. Der interne Hostname `core` muss nur für den Webserver erreichbar sein.

Im gemeinsamen [Compose-Projekt](../compose.yaml) laufen beide Datenbanken auf demselben PostgreSQL-Server und liegen im selben Volume. Jede Anwendung verwaltet ihr eigenes Schema und ihre eigenen Migrationen. Core übernimmt Marktdaten über HTTP und speichert sie lokal. Darum kann die Depotbewertung bei einem Ausfall des Go-Dienstes mit dem bisherigen Stand weiterarbeiten. [Beide Datenbanken getrennt sichern](backup.md)

## Wem gehören die Daten?

| Bereich | Beispiele | Zugriff |
| --- | --- | --- |
| Konto und Depot in Core | Einstellungen, Watchlist, Buchungen, Originaldateien und Importstatus | Jeweils eigenes Konto. Auch für Admins prüft Core die Eigentümerschaft bei Depotpfaden. |
| Gemeinsamer Katalog in Core | Instrumente, Gesellschaften, Notierungen, Kurspräferenzen, Berichte, Splits und Wechselkurse | Angemeldete Nutzer können die Daten verwenden. Admins pflegen sie für die Installation. |
| Market Data | Eigener Katalog, Kursquellen, Anbieterdaten, Budgets und Aufträge | Eigene Lese- und Admin-Schlüssel. Der Dienst benötigt keine Depotbuchungen oder Stockify-Konten. |

[ApiAccess](../core/src/main/java/de/stockify/auth/ApiAccess.java) prüft in Core Sitzung oder Token und den Pfadparameter `portfolioId`. Ein vorhandener Authorization-Header hat Vorrang. Bei Anfragen mit Sitzung brauchen schreibende Methoden zusätzlich `X-Stockify-Request: 1`. Für persönliche Tokens muss die Ressource oder Methode `@TokenAccess` erlauben. Admin-Funktionen prüfen separat die Rolle.

## Vom Brokerexport zur Position

1. **Datei lesen.** Der [CSV-Parser](../web/app/features/transactions/utils/transaction-csv.ts) im Browser erkennt das Format, prüft Währung und Beträge und merkt sich die Zeilennummern. Die Vorschau schickt die erkannten Daten an `POST /portfolios/{portfolioId}/import-previews` in Core. Alle Pfade in diesem Abschnitt sind relativ zu `/api/v1`.
2. **Mit dem Depot vergleichen.** Der [Importdienst](../core/src/main/java/de/stockify/ledger/TransactionImportService.java) trennt neue Buchungen, Duplikate, Konflikte und offene Zuordnungen. Die Vorschau bucht noch nichts.
3. **Bestätigen.** Der [Importdialog](../web/app/features/transactions/components/TransactionsImport.vue) speichert die Originaldatei über `/uploads` und übergibt die Upload-ID mit den Buchungen an `/imports`. Core prüft den Stapel beim Speichern erneut. Die getrennten Schritte erklären, warum eine Datei nach einem Abbruch bereits gespeichert sein kann, obwohl noch keine Buchung vorliegt.
4. **Offene Fälle nachholen.** Bei unbekannten Brokerkennungen bleiben die betroffenen Vorgänge einschließlich zugehöriger Steuern vorgemerkt. Nach der [Zuordnung](administration.md#offene-zuordnungen) verarbeitet Core auf Anfrage den offenen Teil.
5. **Depot berechnen.** Beim Lesen der Zusammenfassung verarbeitet die [PortfolioEngine](../core/src/main/java/de/stockify/portfolio/PortfolioEngine.java) die wirksamen Buchungen chronologisch. Käufe eröffnen Lose, Verkäufe verbrauchen die ältesten Stücke. Die [Beispielrechnung](usage.md#wie-fifo-den-verkaufsgewinn-bestimmt) zeigt den Effekt der Gebühren.

### Warum Depotwert und Kursdiagramm voneinander abweichen können

- Die Abrechnung einer Buchung behält den damals erfassten Geldbetrag und Wechselkurs. Für den Marktwert wählt Core dagegen einen Kurs bis zum Stichtag und rechnet ihn bei Bedarf zum Kurstag um. Die SQL-Funktion [portfolio_prices](../core/src/main/resources/db/migration/V1__init.sql) berücksichtigt dafür die Depotwährung und die bevorzugte Kursreihe.
- Für eine einzelne Bewertung kann der letzte Handelspreis aus dem Depot aushelfen. Der [historische Verlauf](../core/src/main/java/de/stockify/portfolio/PortfolioHistory.java) braucht verwendbare Marktpreise. Fehlende Werte bleiben als Lücken sichtbar.
- Ein [Split](../core/src/main/resources/db/migration/V1__init.sql) ändert ab dem Ex-Tag die rechnerische Stückzahl bei gleichbleibendem Einstand des gesamten Loses. Eine aktive Brokerbuchung für Instrument und Ex-Tag ersetzt das berechnete Ereignis. Research stellt ältere Kurse und Bestände in heutiger Stückelung dar. Der ursprüngliche Buchungsbeleg bleibt erhalten.

## Woher kommen die Marktdaten?

| Betriebsart | Wer ruft externe Daten ab? | Wie kommen sie in Core? |
| --- | --- | --- |
| Ohne Anbieterzugang | Niemand, wenn nur der Basis-Stack läuft | Admin gibt Werte ein oder [importiert CSV oder ZIP](administration.md#marktdaten-teilen). |
| [Direktbetrieb](configuration.md#direkte-anbieter-in-core) | Core fragt EODHD für Kurse, Splits und ggf. Berichte sowie SEC EDGAR für Berichte ab. | Core speichert die Ergebnisse direkt. Wechselkurse lassen sich separat eintragen oder importieren. |
| [Verbundenes Market Data](installation.md#core-mit-market-data-verbinden) | Der Go-Dienst fragt die eingestellten Anbieter ab, einschließlich der EZB für Wechselkurse. | Core liest standardmäßig gespeicherte Daten über die API. Nur bei ausdrücklicher Auswahl fragt Core EODHD oder SEC EDGAR direkt ab. |
| [Eigenständiges Market Data](../market-data/README.md#eigenständiger-betrieb) | Der Go-Dienst hat eigene Zugänge und Zeitpläne. Er kann auch nur mit Dateien arbeiten. | Optional per [manuellem ZIP-Import](../market-data/README.md#manueller-import-in-stockify) oder über eine explizit eingerichtete API-Verbindung. |

**Das Compose-Profil startet einen Dienst.** Erst URL und Leseschlüssel schalten Core auf diesen Dienst um. Verwenden beide denselben Anbieterzugang, führen sie trotzdem getrennte Verbrauchszähler.

### Zwei Zeitpläne, zwei Datenstände

Mit den Standardzeiten startet Market Data den Kursabruf um **22:30 UTC**. Um **23:30 UTC** übernimmt Core die für den automatischen Abgleich freigegebenen Daten. Das ist ein eigener Termin. Läuft ein Anbieterabruf noch, können spätere Änderungen erst beim nächsten Abgleich erscheinen.

| Aktion | Was passiert? |
| --- | --- |
| Anbieterabruf in Market Data | Der Dienst lädt Daten gemäß [Intervallen und Kontingent](../market-data/README.md#eodhd-kontingent). Ein Eintrag im Katalog allein garantiert keinen aktuellen Kurs. |
| **Market Data** unter **Datenabrufe** | [MarketDataPull](../core/src/main/java/de/stockify/synchronization/MarketDataPull.java) fordert per REST eine Auswahl oder den gesamten Katalog an. Der Dienst filtert vor dem Versand. Das ZIP enthält die Daten samt benötigter Stammdaten. Der automatische Abgleich verwendet nach der ersten Übernahme Änderungen mit einer Stunde Überlappung. |
| **Abrufen** für ein Instrument in Core | Der [Leser](../core/src/main/java/de/stockify/synchronization/MarketDataReader.java) sucht standardmäßig nach ISIN oder Krypto-Kürzel. Für Direktabrufe nutzt Core bei EODHD das gespeicherte Symbol und bei SEC EDGAR die CIK oder die US-Tickersuche. Der Zeitstempel des gesamten Katalogs bleibt gleich. |

[MarketDataImport](../core/src/main/java/de/stockify/synchronization/MarketDataImport.java) speichert Katalogänderungen und den neuen Datenstand in derselben Transaktion. Bei einem Fehler bleibt der vorige Stand gültig. Beim automatischen Import werden Löschungen ausgelassen. Manuelle Splits kommen mit, manuelle Kurse, Wechselkurse und Berichte lassen sich über die [ZIP-Vorschau](../market-data/README.md#manueller-import-in-stockify) übernehmen.

Das [Datenmodell beider Dienste](data-model.md#wie-gelangen-die-daten-nach-core) ordnet die Tabellen einander zu. Mit dem [Rundgang durch die Market-Data-API](../market-data/docs/trace-a-price.md) kannst du vor dem Abgleich prüfen, welche Kurse in der Quelle vorliegen.

## Im Code weitergehen

| Fragestellung | Einstieg | Passende Prüfung |
| --- | --- | --- |
| Woher kommen die Daten einer Seite? | [Seiten](../web/app/pages/) und [usePortfolio](../web/app/features/portfolio/composables/usePortfolio.ts) | [Web-Tests](../web/tests/) |
| Wer darf eine Buchung ändern? | [Authentifizierung](../core/src/main/java/de/stockify/auth/) und [Buchungsjournal](../core/src/main/java/de/stockify/ledger/) | [API-Tests](../tests/integration/check-api.mjs) |
| Wie wird ein Depot bewertet? | [Portfolio](../core/src/main/java/de/stockify/portfolio/) und [Core-Migrationen](../core/src/main/resources/db/migration/) | [Kurstest](../tests/integration/portfolio-prices.sql) und [Marktereignisse](../tests/integration/check-market-events.mjs) |
| Wie kommen Änderungen von einem Dienst zum anderen? | [Go-Export](../market-data/internal/export/), [Core-Synchronisation](../core/src/main/java/de/stockify/synchronization/) und [Katalogimport](../core/src/main/java/de/stockify/exchange/) | [Deployment-Tests](../tests/integration/test_deployment.py) |
| Wer plant und startet Anbieterabrufe? | [Go-Zeitplanung](../market-data/internal/scheduler/), [Aufträge](../market-data/internal/jobs/) und [Datensammlung](../market-data/internal/collector/) | [Go-Tests mit PostgreSQL](../market-data/README.md#entwicklung-und-tests) |
