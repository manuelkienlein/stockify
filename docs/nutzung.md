# Stockify verwenden

## Funktionen

- **Übersicht** mit Depotwert, Nettoeinzahlungen, Cash, Vermögensverlauf und Allokation.
- **Positionen** mit Stückzahl, FIFO-Einstand, Marktwert und Gewicht. Das Ergebnis je Wertpapier enthält realisierte und unrealisierte Beträge, Dividenden, Steuern und sonstige Kosten. Geschlossene Positionen bleiben auswertbar.
- **Transaktionen** mit manueller Eingabe, Suche, Filtern, CSV-Export und Importvorschau. Stockify erkennt Trade-Republic- und Stockify-Exporte.
- **Performance** mit gebuchter Cash-Entwicklung und, soweit Kursdaten vorliegen, zeitgewichteter Rendite und Drawdown.
- **Jahresberichte** mit auswählbarem Kalenderjahr, Vermögensverlauf, Ein- und Auszahlungen sowie Ranglisten geschlossener Trades. Bei vollständigen Bewertungen kommen Anfangs- und Endwert, Jahresrendite, Drawdown und annualisierte Volatilität hinzu. Die Druckansicht lässt sich als PDF speichern.
- **Research** mit markierbaren Zeiträumen im Linien- oder Kerzenchart, gebuchtem Bestandsverlauf und Dividenden nach Monat oder Jahr. Bei verfügbaren Kursen lässt sich der Bestand mit dem Kurs vergleichen. Dazu kommen Drawdown, Jahreskennzahlen und Transaktionen.
- **Steuern** mit Jahresfilter, gebuchten Steuerzahlungen und einer getrennten Modellrechnung für Verlustverkauf und Rückkauf. Die Rechnung verwendet offene Kauflose und manuell eingegebene verrechenbare Gewinne.

## Depotdaten und Bewertungen

Quarkus liefert Depotwerte, Positionen, FIFO-Ergebnisse und Kauflose aus PostgreSQL. Fehlende Anfangsbestände werden bei der Bewertung und im Steuerbereich kenntlich gemacht. Research zeigt gespeicherte Kursreihen in ihrer Währung sowie historische Unternehmenskennzahlen. Die Depotbewertung verwendet direkte oder umgerechnete EUR-Kurse und weist Quelle und Stichtag je Position aus.

Übersicht, Performance und Jahresberichte zeigen den gebuchten Cash-Saldo und die Nettoeinzahlungen. Mit historischen EUR-Kursen kommt der Depotwert hinzu. Bewertungslücken bleiben sichtbar. Für Administratoren öffnet **Kurs eintragen** auf der Bearbeitungsseite eines Kataloginstruments die manuelle Erfassung von Datum, optionaler Uhrzeit, Kurs und Währung. Mit Quarkus wird der Kurs in PostgreSQL gespeichert.

Der angebundene EODHD-Gratis-Tarif eignet sich zum Einstieg mit Tageskursen für bis zu ein Jahr und 20 API-Aufrufen pro Tag. Den optionalen Abgleich sowie Backup und Wiederherstellung beschreibt das [Backend-README](../backend/README.md). [EODHD-Tarife](https://eodhd.com/pricing/)

Quarkus ordnet Käufe und Verkäufe nach FIFO zu. Handelsgebühren sind in Anschaffungskosten und Verkaufserlösen enthalten. Die Gesamtperformance je Position ist der realisierte plus unrealisierte Ertrag zuzüglich Dividenden und abzüglich zugeordneter Steuern und sonstiger Gebühren. Die Prozentzahl verwendet die kumulierten Kaufkosten als Basis. Die Szenariorechnung verwendet manuelle Angaben zu verrechenbaren Gewinnen.

## Aktiensplits und Reverse Splits

Unter **Admin → Splits & Wechselkurse** erfasst ein Admin das Wertpapier, den Ex-Tag und das Verhältnis. Bei zwei neuen Anteilen für einen bisherigen verdoppelt sich die Stückzahl. Bei einem neuen Anteil für zwei bisherige halbiert sie sich.

Unter **Transaktionen** siehst du den Bestand vor und nach dem Split. Prüfe den Vorschlag und wähle **Split buchen**. Die Buchung gilt zu Tagesbeginn und erhält die gesamten Anschaffungskosten. Wenn dein Broker den Split bereits für diesen Tag gemeldet hat, entfällt der Vorschlag. Bei unklaren Beständen oder Bruchstücken verwende den tatsächlichen Brokerimport. Muss eine ältere Buchung korrigiert werden, storniere zuerst die betroffenen Katalogsplits vom jüngsten zum ältesten. Buche sie danach in zeitlicher Reihenfolge neu.

## Fremdwährungen

- Bei der manuellen Buchung wählst du die Abrechnungswährung. Gib Betrag, Stückpreis und Gebühren in dieser Währung ein. Den Kurs übernimmst du aus der Abrechnung. Bei 0,92 EUR je USD ergeben 100 USD einen Bruttobetrag von 92 EUR. Das Verrechnungskonto bleibt in EUR.
- Für die Depotbewertung erfasst ein Admin unter **Splits & Wechselkurse** die Anzahl EUR je Einheit der Fremdwährung. Für britische Pence wählst du GBX. Ein Kurs darf am Tag der Wertpapiernotierung bis zu vier Kalendertage alt sein. Bei gleichem Kurstag hat die direkte EUR-Notierung Vorrang.
- Unter **Positionen** siehst du zur Umrechnung den Originalkurs und die Quelle des Wechselkurses. Eine Marktkurskorrektur kann historische Depotwerte ändern. Die abgerechneten EUR-Beträge bleiben erhalten.
- Der CSV-Import und -Export verwendet EUR-Buchungen. Für eine vollständige Sicherung einschließlich Originalbeträgen, Abrechnungskursen und Splitverknüpfungen verwende das [PostgreSQL-Backup](../backend/README.md#backup-und-wiederherstellung).

## Buchung stornieren

Wähle bei der Buchung das Papierkorbsymbol. Du kannst einen Stornogrund mit bis zu 500 Zeichen angeben. Nach der Bestätigung berechnet Stockify das Depot neu. Die Buchung bleibt mit Zeitpunkt, Konto und gegebenenfalls Grund im Journal erhalten.

## Gemeinsamer Instrumentenkatalog

Unter **Admin → Instrumentenkatalog** öffnen Admins ein Instrument aus der Tabelle oder wählen **Instrument anlegen**. Auf der Detailseite bearbeiten sie Emittent, Branche, Beschreibungen, Fondsprofil und EODHD-Zuordnung. Bei Aktien erfassen Admins Jahres- und Quartalsberichte. Research berechnet das historische Jahres-KGV aus Schlusskurs und Jahresgewinn je Aktie. Auch Wertpapiere außerhalb des eigenen Depots lassen sich in Research öffnen und beobachten.

Wähle bei mehreren Aktienklassen unter **Gesellschaft zuordnen** dieselbe Gesellschaft. Um sie umzubenennen, ändere bei einer schon verknüpften Aktie den **Namen der Gesellschaft**. Das wirkt sich auf alle verknüpften Instrumente aus. Bei vorhandenen Berichten schützt Stockify die Zuordnung vor einem versehentlichen Wechsel.

Bei Aktien kannst du die **SEC-CIK des Unternehmens** in den Stammdaten eintragen. Sie gilt für alle Aktienklassen derselben Gesellschaft. Stockify verhindert, dass du dieselbe CIK einer zweiten Gesellschaft zuweist. Unter **Admin → Datenabrufe** kannst du auch nach der CIK suchen.

Wähle beim Bearbeiten eines Berichts zwischen **Unternehmenszahlen** und **Aktienwerte und Kennzahlen**. Umsatz oder Gewinn gelten für die gesamte Gesellschaft. Eine Änderung am Gewinn je Aktie gilt nur für die gewählte Klasse. Unter **Änderungsverlauf und Quellen** siehst du die einzelnen Fassungen und verfügbare SEC-Belege. Eigene Korrekturen bleiben beim erneuten Abruf erhalten. Leere das korrigierte Feld und speichere, um wieder den Anbieterwert zu verwenden. Bei einer zwischenzeitlichen Änderung lade den Bericht neu und prüfe den aktuellen Stand.

Unter **Unternehmensberichte → Berichte per API laden** können Admins die verfügbaren Zahlen von SEC EDGAR oder EODHD prüfen und ausgewählte Berichte speichern. Die Zugangseinstellungen stehen im [Backend-README](../backend/README.md#unternehmensberichte-per-api-importieren).

Unter **Admin → Datenabrufe** sehen Admins je Instrument den letzten gespeicherten Kurs, die EODHD-Zuordnung und die letzten Berichtsperioden. Sie können Kurs- oder Berichtsabrufe einzeln oder für eine Auswahl starten. Die Seite zeigt Fortschritt, Ergebnis und das verbleibende EODHD-Kontingent. [Kontingent einstellen](../backend/README.md#eodhd-kontingent)

Bei gleicher Handelswährung zählt der jüngste verfügbare Handelstag bis zum Stichtag. Liegen dafür mehrere Kurse vor, hat ein manueller Kurs Vorrang. Danach folgt der im Katalog zugeordnete Feed. Für den Vergleich zweier Stichtage muss derselbe Feed beide Kurse liefern.

## Trade Republic regelmäßig importieren

Unter **Transaktionen → CSV importieren** den unveränderten Export auswählen, die Vorschau prüfen und neue Buchungen übernehmen. Auch überlappende Exporte lassen sich wiederholt einlesen. Die Buchungsreferenz bestimmt, ob eine Buchung bereits vorhanden ist. Abweichende Buchungen mit einer bekannten Referenz meldet die Vorschau als Konflikt.

Fehlt ein Instrument, speichert der Import die betroffenen Buchungen samt zugehöriger Steuerzeile zur Zuordnung. Bekannte Vorgänge werden direkt verarbeitet. Admins können das Instrument anlegen oder zuordnen. Anschließend lässt sich der vorgemerkte Teil unter **Transaktionen → Import fortsetzen** ohne erneuten Upload verbuchen.

Quarkus prüft die Importvorschau und speichert die normalisierten Buchungen in PostgreSQL. Historische Daten aus dem früheren Browserbetrieb lassen sich über den ursprünglichen Export oder einen gespeicherten Stockify-Export übernehmen. Unterstützt sind EUR-Zahlungen, Aktien-, Fonds- und Kryptohandel, Dividenden, Zinsen, Gebühren, Steuerabzüge, Steuererstattungen und Stückzahländerungen durch Splits.

**CSV exportieren** erzeugt `stockify-transactions.csv` für alle Buchungen des aktuellen Filters. Sie verwendet englische Spaltennamen, ein Komma als Trennzeichen und den Dezimalpunkt. Die Buchungs-IDs ermöglichen den Abgleich beim Reimport ins selbe Depot. Prüfe bei alten Exporten manuell erfasste Buchungen ohne Referenz in der Vorschau. Deren Identität lässt sich nur mit einer ursprünglichen Buchungs-ID eindeutig feststellen.

Stockify liest die Datei im Browser und sendet die erkannten Buchungen zur Vorschau ans Backend. Erst beim Bestätigen lädt es die vollständige Originaldatei ins private Depot hoch. Angaben wie IBAN und Verwendungszweck bleiben dadurch in der Originaldatei enthalten. Nuxt stellt nur `public-assets/` statisch bereit. Private Brokerexporte gehören außerhalb der statisch bereitgestellten Dateien.

## Marktdaten teilen

1. Gehe zu **Admin → Import & Export → Exportieren**. Wähle ZIP für mehrere Datenarten oder CSV für eine einzelne Tabelle.
2. Lass beim ersten Austausch die **Stammdaten** aktiviert. So kann Stockify fehlende Instrumente anlegen. Jede exportierte Kursdatei enthält die Spalten `instrument_id` und `isin`. Die ISIN hilft bei der Zuordnung, wenn sich die lokalen IDs unterscheiden. Ohne ISIN bleibt das Feld leer. Finanzberichte enthalten die aktuell wirksamen Zahlen einschließlich Korrekturen.
3. Verwende **Gesamter Katalog** oder **Auswahl**. In der Auswahl markiert **Alle Treffer** auch die weiteren Seiten des aktuellen Suchergebnisses. Die Auswahl bleibt bei einer neuen Suche erhalten. Wechselkurse gelten immer für alle Währungen der Instanz.
4. Lade die Datei herunter. Im ZIP liegen die CSV-Dateien im Ordner `stockify-data/`. Stockify teilt große Kursreihen automatisch in Dateien mit jeweils höchstens 256 MiB vor der Komprimierung auf. Der Marktdatenexport enthält weder private Depots noch Benutzerkonten. Prüfe vor dem Teilen selbst verfasste Beschreibungen auf persönliche Angaben.
5. Der Empfänger öffnet **Importieren**, wählt die CSV oder das ZIP aus und klickt auf **Datei prüfen**. **Jetzt importieren** prüft die Daten erneut und übernimmt alle gültigen Änderungen zusammen. Vorhandene Werte haben Vorrang. Neue Splits erscheinen als Vorschläge und lösen keine Depotbuchung aus.

Eigene Kursdateien lassen sich mit der [CSV-Vorlage](../public-assets/prices.csv) erstellen. Die ISIN muss bereits im Katalog stehen. Bei Kryptowährungen ohne ISIN verwende die Spalte `instrument_id` mit der Stockify-ID. [Spalten und Beispiele für Batch-Importe](../backend/README.md#katalog-zwischen-instanzen-übertragen)
