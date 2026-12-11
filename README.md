# Stockify

Deutsche Portfolio- und Research-Oberfläche für dein Trade-Republic-Depot mit Nuxt, Vue, Nuxt UI und Apache ECharts. Ein Quarkus-Backend mit PostgreSQL speichert Buchungen, Instrumente, Marktdaten und Watchlists.

## Lokal starten

Für den lokalen Start brauchst du Docker Compose und Node.js 24 LTS (ab 24.15).

```bash
docker compose up -d --build
npm ci
npm run dev
```

Nuxt zeigt seine URL im Terminal. Die API hat eine [Swagger-Oberfläche](http://127.0.0.1:8080/q/swagger-ui/) und eine [OpenAPI-Spezifikation](http://127.0.0.1:8080/q/openapi). Das [Backend-README](backend/README.md) beschreibt den Datenaufbau und die API.

Bei einer neuen Installation legst du über **Konto erstellen** das erste Konto an. Es erhält die Rolle Administrator und ein eigenes leeres Depot. Weitere Konten starten ebenfalls mit einem eigenen leeren Depot und erhalten die Rolle Benutzer. Dein bereits zugeordnetes Depot öffnest du über die Anmeldung. Depotbuchungen und Watchlists sind privat. Instrumente, Kurse und Kennzahlen sind für alle angemeldeten Benutzer gemeinsam nutzbar.

Der Nuxt-Server leitet Anfragen unter `/backend` an Quarkus weiter. Mit `NUXT_BACKEND_BASE` änderst du das Standardziel `http://127.0.0.1:8080`. `npm test` prüft unter anderem die CSV-Aufbereitung. `npm run typecheck` prüft die Typen. `npm run build` erstellt den Produktionsbuild mit dem Nuxt-Server für die API-Weiterleitung.

## Funktionen

- **Übersicht** mit Depotwert, Nettoeinzahlungen, Cash, Vermögensverlauf und Allokation.
- **Positionen** mit Stückzahl, FIFO-Einstand, Marktwert und Gewicht. Das Ergebnis je Wertpapier enthält realisierte und unrealisierte Beträge, Dividenden, Steuern und sonstige Kosten. Geschlossene Positionen bleiben auswertbar.
- **Transaktionen** mit manueller Eingabe, Suche, Filtern, CSV-Export und Importvorschau. Stockify erkennt Trade-Republic- und Stockify-Exporte.
- **Performance** mit gebuchter Cash-Entwicklung und, soweit Kursdaten vorliegen, zeitgewichteter Rendite und Drawdown.
- **Jahresberichte** mit auswählbarem Kalenderjahr, Vermögensverlauf, Ein- und Auszahlungen sowie Ranglisten geschlossener Trades. Bei vollständigen Bewertungen kommen Anfangs- und Endwert, Jahresrendite, Drawdown und annualisierte Volatilität hinzu. Die Druckansicht lässt sich als PDF speichern.
- **Research** mit markierbaren Zeiträumen im Linien- oder Kerzenchart, gebuchtem Bestandsverlauf und Dividenden nach Monat oder Jahr. Bei verfügbaren Kursen lässt sich der Bestand mit dem Kurs vergleichen. Dazu kommen Drawdown, Jahreskennzahlen und Transaktionen.
- **Steuern** mit Jahresfilter, gebuchten Steuerzahlungen und einer getrennten Modellrechnung für Verlustverkauf und Rückkauf. Die Rechnung verwendet offene Kauflose und manuell eingegebene verrechenbare Gewinne.

## Depotdaten und Bewertungen

Quarkus liefert Depotwerte, Positionen, FIFO-Ergebnisse und Kauflose aus PostgreSQL. Fehlende Anfangsbestände werden bei der Bewertung und im Steuerbereich kenntlich gemacht. Research zeigt gespeicherte Kursreihen in ihrer Währung sowie historische Unternehmenskennzahlen. Die Depotbewertung verwendet EUR-Kurse und weist die Quelle und den Stichtag je Position aus.

Übersicht, Performance und Jahresberichte zeigen den gebuchten Cash-Saldo und die Nettoeinzahlungen. Mit historischen EUR-Kursen kommt der Depotwert hinzu. Bewertungslücken bleiben sichtbar. Für Administratoren öffnet **Kurs eintragen** auf der Bearbeitungsseite eines Kataloginstruments die manuelle Erfassung von Datum, optionaler Uhrzeit, Kurs und Währung. Mit Quarkus wird der Kurs in PostgreSQL gespeichert.

Der angebundene EODHD-Gratis-Tarif eignet sich zum Einstieg mit Tageskursen für bis zu ein Jahr und 20 API-Aufrufen pro Tag. Den optionalen Abgleich sowie Backup und Wiederherstellung beschreibt das [Backend-README](backend/README.md). [EODHD-Tarife](https://eodhd.com/pricing/)

Quarkus ordnet Käufe und Verkäufe nach FIFO zu. Handelsgebühren sind in Anschaffungskosten und Verkaufserlösen enthalten. Die Gesamtperformance je Position ist der realisierte plus unrealisierte Ertrag zuzüglich Dividenden und abzüglich zugeordneter Steuern und sonstiger Gebühren. Die Prozentzahl verwendet die kumulierten Kaufkosten als Basis. Die Szenariorechnung verwendet manuelle Angaben zu verrechenbaren Gewinnen.

## Gemeinsamer Instrumentenkatalog

Unter **Admin → Instrumentenkatalog** öffnen Admins ein Instrument aus der Tabelle oder wählen **Instrument anlegen**. Auf der Detailseite bearbeiten sie Emittent, Branche, Beschreibungen, Fondsprofil und EODHD-Zuordnung. Bei Aktien erfassen Admins Jahres- und Quartalsberichte. Research berechnet das historische Jahres-KGV aus Schlusskurs und Jahresgewinn je Aktie. Auch Wertpapiere außerhalb des eigenen Depots lassen sich in Research öffnen und beobachten.

Unter **Unternehmensberichte → Berichte per API laden** können Admins die verfügbaren Zahlen von SEC EDGAR oder EODHD prüfen und ausgewählte Berichte speichern. Die Zugangseinstellungen stehen im [Backend-README](backend/README.md#unternehmensberichte-per-api-importieren).

Unter **Admin → Datenabrufe** sehen Admins je Instrument den letzten gespeicherten Kurs, die EODHD-Zuordnung und die letzten Berichtsperioden. Sie können Kurs- oder Berichtsabrufe einzeln oder für eine Auswahl starten. Die Seite zeigt Fortschritt, Ergebnis und das verbleibende EODHD-Kontingent. [Kontingent einstellen](backend/README.md#eodhd-kontingent)

Manuelle Kurse werden nach der Migration V7 zentral gepflegt. Frühere manuelle Werte bleiben archiviert. Unter **Admin → Zuordnungen & Freigaben** kann ein Admin je Instrument, Währung und Tag einen Wert übernehmen. Bis zur Freigabe greift die Depotbewertung auf die übrigen verfügbaren Markt- und Buchungskurse zurück.

## Trade Republic regelmäßig importieren

Unter **Transaktionen → CSV importieren** den unveränderten Export auswählen, die Vorschau prüfen und neue Buchungen übernehmen. Auch überlappende Exporte lassen sich wiederholt einlesen. Die Buchungsreferenz bestimmt, ob eine Buchung bereits vorhanden ist. Abweichende Buchungen mit einer bekannten Referenz meldet die Vorschau als Konflikt.

Fehlt ein Instrument, speichert der Import die betroffenen Buchungen samt zugehöriger Steuerzeile zur Zuordnung. Bekannte Vorgänge werden direkt verarbeitet. Admins können das Instrument anlegen oder zuordnen. Anschließend lässt sich der vorgemerkte Teil unter **Transaktionen → Import fortsetzen** ohne erneuten Upload verbuchen.

Quarkus prüft die Importvorschau und speichert die normalisierten Buchungen in PostgreSQL. Historische Daten aus dem früheren Browserbetrieb lassen sich über den ursprünglichen Export oder einen gespeicherten Stockify-Export übernehmen. Unterstützt sind EUR-Zahlungen, Aktien-, Fonds- und Kryptohandel, Dividenden, Zinsen, Gebühren, Steuerabzüge, Steuererstattungen und Stückzahländerungen durch Splits.

Neue Stockify-Exporte enthalten die Buchungs-IDs für den verlustfreien Reimport ins selbe Depot. Prüfe bei alten Exporten manuell erfasste Buchungen ohne Referenz in der Vorschau. Deren Identität lässt sich nur mit einer ursprünglichen Buchungs-ID eindeutig feststellen.

Die CSV wird im Browser verarbeitet. Gegenpartei, IBAN und Verwendungszweck werden verworfen. Nuxt stellt nur `public-assets/` statisch bereit. Die vorliegende Exportdatei unter `public/` gehört weder zu den ausgelieferten Dateien noch in die Versionsverwaltung.
