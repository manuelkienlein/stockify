# Stockify-Dokumentation

[Zum Projekt](../README.md) · [Erste Schritte](getting-started.md) · [Fehlersuche](troubleshooting.md)

Wenn du schon eine Stockify-Adresse hast, beginne mit deinem [ersten Depot](getting-started.md). Für eine eigene Installation kannst du [lokal aus dem Quellcode starten](../README.md#lokal-ausprobieren) oder [veröffentlichte Images verwenden](installation.md#neue-installation).

## Depot und Auswertungen

| Ich möchte … | Anleitung |
| --- | --- |
| Instrument, Listing und Kursquelle auseinanderhalten | [Von der Firma zum Tageskurs](data-model.md#von-der-firma-zum-tageskurs) · [ISIN, MIC und Ticker](data-model.md#welche-kennung-brauche-ich) |
| Stockify ohne eigene Finanzdaten kennenlernen | [Einzahlung oder Beispieldepot](getting-started.md) |
| Meinen Brokerexport einlesen und später ergänzen | [Trade Republic importieren](usage.md#trade-republic-regelmäßig-importieren) · [Fehlende Zuordnung](administration.md#offene-zuordnungen) |
| Ein weiteres Depot führen oder eine Buchung korrigieren | [Depot und Währung wählen](usage.md#depots-und-währungen) · [Stornieren](usage.md#buchung-stornieren) |
| Gewinn, Kurslücken und Rendite verstehen | [Bewertung und FIFO](usage.md#depotdaten-und-bewertungen) · [Splits](usage.md#aktiensplits-und-reverse-splits) · [Fremdwährungen](usage.md#fremdwährungen) |
| Passwort ändern oder einen Zugang für ein Skript erstellen | [Konto und API-Schlüssel](usage.md#einstellungen) |

## Installation und Administration

| Aufgabe | Anleitung |
| --- | --- |
| Server einrichten | [Installation und HTTPS](installation.md) · [Ports und Umgebungsvariablen](configuration.md#startart-und-ports) |
| Benutzer und gemeinsame Daten verwalten | [Administration](administration.md) · [Kursquelle wählen](administration.md#bevorzugte-kursquelle) |
| Marktdaten ohne Anbieterzugang einlesen | [CSV und ZIP in Stockify](administration.md#marktdaten-teilen) · [Eigene Daten in Market Data](../market-data/README.md#csv-import-in-market-data) |
| Regelmäßige Abrufe einrichten | [Datenquelle auswählen](architecture.md#woher-kommen-die-marktdaten) · [Core verbinden](installation.md#core-mit-market-data-verbinden) · [Zeitpläne](configuration.md#zeitpläne-in-core) |
| Einen fehlenden Kurs in Market Data suchen | [Von der ISIN zum Kurs per API](../market-data/docs/trace-a-price.md) · [Typische Ursachen](../market-data/docs/trace-a-price.md#wenn-ein-kurs-fehlt) |
| Den Betrieb überwachen | [Status und Metriken](administration.md#betrieb-prüfen) · [Fehlersuche nach Symptom](troubleshooting.md) |
| Eine neue Version einspielen | [Backup prüfen](backup.md) · [Update durchführen](installation.md#updates) · [Wiederherstellung übernehmen](backup.md#eine-wiederherstellung-übernehmen) |

## Entwicklung und Schnittstellen

- **[Mitwirken](../CONTRIBUTING.md)** führt vom reproduzierbaren Fehlerbericht bis zum Pull Request.
- **[Architektur und Datenfluss](architecture.md)** zeigt am Beispiel eines Imports, wo Stockify prüft, speichert und rechnet.
- **[Datenmodell und Beziehungen](data-model.md)** erklärt den gemeinsamen Katalog, private Depotdaten und die Zuordnung zwischen Core und Market Data.
- **[Lokal entwickeln](development.md)** beschreibt die Werkzeuge, den Start einzelner Dienste, Tests und den Release-Ablauf.

| Komponente | Technische Referenz | Schnittstelle |
| --- | --- | --- |
| Web | [Nuxt, Navigation und Datenzugriff](../web/README.md) | [Generierter TypeScript-Client](development.md#api-vertrag-ändern) |
| Core | [Datenmodell, Berechnungen und Dateiformate](../core/README.md) | [Beispiele mit curl](api.md) · [OpenAPI JSON](../core/src/main/resources/META-INF/openapi.json) |
| Market Data | [Startdaten, Anbieter und Betrieb](../market-data/README.md) · [Tabellen und Beziehungen](../market-data/docs/schema.md) | [API und Aufträge](../market-data/README.md#rest-api) · [OpenAPI YAML](../market-data/openapi.yaml) |

## Häufige Begriffe

- Ein **Instrument** ist zum Beispiel eine Aktie, ein ETF oder ein Coin. Die **ISIN** identifiziert ein Wertpapier. Native Coins wie BTC verwenden ein Kürzel.
- Ein **Listing** (Notierung) verbindet das Instrument mit einem Handelsplatz, einem Symbol und einer Währung. Ein **Feed** ist die Kursreihe einer Quelle für diese Notierung. [Beispiel mit zwei Börsenplätzen](data-model.md#von-der-firma-zum-tageskurs)
- Das **Verrechnungskonto** zeigt das Geld im Depot. Für den **Depotwert** kommen die bewerteten offenen Positionen hinzu.
- Ein **Kauflos** ist die Stückzahl eines einzelnen Kaufs mit ihren Anschaffungskosten. Bei **FIFO** verbraucht ein Verkauf die ältesten offenen Stücke zuerst.
