# Stockify verwenden

## Funktionen

- **Übersicht** mit Depotwert, Ertrag seit Beginn und Verrechnungskonto. Die Nettoeinzahlungen stehen beim Ertrag. Der gewählte Zeitraum lässt sich in die Performance-Ansicht übernehmen.
- **Positionen** mit Stückzahl, FIFO-Einstand, Marktwert und Gewicht. Das Ergebnis je Wertpapier enthält realisierte und unrealisierte Beträge, Dividenden, Steuern und sonstige Kosten. Geschlossene Positionen bleiben auswertbar.
- **Transaktionen** mit manueller Eingabe, Suche, Filtern, CSV-Export und Importvorschau. Stockify erkennt Trade-Republic- und Stockify-Exporte.
- **Performance** mit gebuchter Cash-Entwicklung und, soweit Kursdaten vorliegen, zeitgewichteter Rendite und Drawdown.
- **Jahresberichte** mit auswählbarem Kalenderjahr, Vermögensverlauf, Ein- und Auszahlungen sowie Ranglisten geschlossener Trades. Bei vollständigen Bewertungen kommen Anfangs- und Endwert, Jahresrendite, Drawdown und annualisierte Volatilität hinzu. Die Druckansicht lässt sich als PDF speichern.
- **Research** mit markierbaren Zeiträumen im Linien- oder Kerzenchart, gebuchtem Bestandsverlauf und Dividenden nach Monat oder Jahr. Bei verfügbaren Kursen lässt sich der Bestand mit dem Kurs vergleichen. Dazu kommen Drawdown, Jahreskennzahlen und Transaktionen.
- **Steuern** mit Jahresfilter, gebuchten Steuerzahlungen und einer getrennten Modellrechnung für Verlustverkauf und Rückkauf. Die Rechnung verwendet offene Kauflose und manuell eingegebene verrechenbare Gewinne.

## Einstellungen

Öffne **Einstellungen** unten links über deinem Benutzerkonto. Auf kleinen Bildschirmen öffnest du dazu zuerst das Menü oben links. Mit **Zum Arbeitsbereich** kehrst du zur vorherigen Seite zurück.

### Konto und Sicherheit

Gib unter **Konto & Sicherheit** dein aktuelles Passwort ein und bestätige das neue Passwort mit 12 bis 128 Zeichen. Wähle **Passwort ändern**. Du bleibst in diesem Browser angemeldet. Andere Sitzungen enden und deine API-Schlüssel bleiben gültig.

### API-Schlüssel

1. Wähle **API-Schlüssel → Schlüssel erstellen**. Gib dem Schlüssel einen Namen, etwa „Monatsbericht“.
2. Wähle unter **Laufzeit** 7, 30 oder 90 Tage, 1, 3 oder 5 Jahre oder **Unbegrenzt**. Vorausgewählt sind 30 Tage. Unbegrenzte Schlüssel haben kein Ablaufdatum und lassen sich jederzeit widerrufen. Jeder neue Schlüssel erhält zunächst Benutzerrechte. Damit kann eine Anwendung deine Depots lesen und bearbeiten.
3. Nur als Admin kannst du **Adminrechte erteilen** aktivieren. Damit kann die Anwendung zusätzlich Benutzer, Rollen und gemeinsame Katalog- und Marktdaten verwalten.
4. Kopiere den Schlüssel vor dem Schließen des Dialogs. Stockify zeigt ihn nur einmal an. [So verwendest du ihn in einer externen Anwendung](api.md#depot-und-buchungen-abrufen).

Unter **Alle** siehst du aktive und abgelaufene Schlüssel mit Rolle, Erstellungsdatum und Ablaufzeit. Du kannst nach Name oder ID suchen und nach Status filtern.

**Widerrufen** sperrt einen aktiven Schlüssel nach Bestätigung sofort. Zum Wechseln erst einen neuen Schlüssel erstellen, die Anwendung umstellen und dann den alten widerrufen. Abgelaufene Schlüssel haben keinen Zugriff mehr. Mit **Entfernen** löschst du ihren Eintrag aus der Liste.

### Benutzer verwalten

Unter **Einstellungen → Admin → Benutzer** können Admins Konten anlegen, E-Mail-Adressen und Rollen anderer Benutzer ändern und ungenutzte Konten löschen. Eine Änderung der E-Mail-Adresse oder Rolle beendet alle Sitzungen des betroffenen Kontos und widerruft dessen API-Schlüssel. Konten mit Buchungen oder anderen verknüpften Daten bleiben geschützt.

## Depotdaten und Bewertungen

Quarkus liefert Depotwerte, Positionen, FIFO-Ergebnisse und Kauflose aus PostgreSQL. Fehlende Anfangsbestände werden bei der Bewertung und im Steuerbereich kenntlich gemacht. Research zeigt gespeicherte Kursreihen in ihrer Währung sowie historische Unternehmenskennzahlen. Die Depotbewertung verwendet direkte oder umgerechnete Kurse in der Depotwährung und weist Quelle und Stichtag je Position aus.

In Research und der Watchlist vergleicht **Zum Vorkurs** den angezeigten Schlusskurs mit dem vorherigen verfügbaren Schlusskurs derselben Währung. Das Kursdatum steht direkt unter dem Preis. Stockify rechnet beide Kurse auf dieselbe Stückelung um. Ein Strich bedeutet, dass der Vergleichskurs fehlt.

Unter **Jahresberichte** öffnet ein Klick auf die Jahreszahl den Bericht auf einer eigenen Seite. Den Link (z. B. `/analytics/annual-reports/2025`) kannst du als Lesezeichen speichern. Im Bericht kannst du das Jahr wechseln, den Bericht drucken oder über **Zum Jahresvergleich** zurückkehren.

Übersicht, Performance und Jahresberichte zeigen den Saldo des Verrechnungskontos und die Nettoeinzahlungen. Für den Depotwert gilt der letzte am jeweiligen Tag verfügbare Wertpapierkurs. Nach mehr als vier Kalendertagen erscheint ein Hinweis. Klappe ihn auf, um die betroffenen Positionen zu sehen. Bis ein neuer Kurs vorliegt, kann der Verlauf deshalb flach aussehen.

Fehlt für eine Position noch jeder Kurs oder ist der Bestand unklar, bleibt der Tag im Diagramm leer. Ohne Ein- oder Auszahlung in der Lücke setzt Stockify die Rendite vom letzten bekannten Depotwert aus fort. Fehlt die Berechnungsgrundlage, zeigt die Ansicht, wann Rendite und Drawdown neu beginnen. Für die Volatilität zählen nur vollständige Kalendermonate.

Für Administratoren öffnet **Kurs eintragen** auf der Bearbeitungsseite eines Kataloginstruments die manuelle Erfassung von Datum, optionaler Uhrzeit, Kurs und Währung. Mit Quarkus wird der Kurs in PostgreSQL gespeichert.

Der angebundene EODHD-Gratis-Tarif eignet sich zum Einstieg mit Tageskursen für bis zu ein Jahr und 20 API-Aufrufen pro Tag. Siehe [Abgleich](../core/README.md#optionaler-eodhd-abgleich) und [Datensicherung](backup.md). [EODHD-Tarife](https://eodhd.com/pricing/)

Quarkus ordnet Käufe und Verkäufe nach FIFO zu. Handelsgebühren sind in Anschaffungskosten und Verkaufserlösen enthalten. Die Gesamtperformance je Position ist der realisierte plus unrealisierte Ertrag zuzüglich Dividenden und abzüglich zugeordneter Steuern und sonstiger Gebühren. Die Prozentzahl verwendet die kumulierten Kaufkosten als Basis. Die Szenariorechnung verwendet manuelle Angaben zu verrechenbaren Gewinnen.

## Aktiensplits und Reverse Splits

Stockify berücksichtigt bekannte Splits ab dem Ex-Tag automatisch. Bei einem Split von 2 für 1 werden aus 10 Aktien zu 100 € rechnerisch 20 Aktien zu 50 €. Depotwert und gesamte Anschaffungskosten bleiben durch den Split unverändert. Research zeigt frühere Kurse und Bestände in heutigen Stückzahlen. Die Transaktionsliste und der CSV-Export behalten die tatsächlich gebuchten Beträge und Stückzahlen.

- **Ohne Market Data** lädt Core beim Kursabruf für Wertpapiere auch die verfügbare Split-Historie von EODHD. Eine Aktie muss dafür in keinem Depot liegen. Für regelmäßige Aktualisierungen aktiviere den Zeitplan für das Wertpapier.
- **Mit Market Data** übernehmen der Katalogabgleich und der Einzelabruf die dort gespeicherten Splits. Das umfasst auch in Market Data manuell eingetragene Ereignisse.
- **Mit Trade-Republic-CSV** gilt die gebuchte Stückzahländerung im jeweiligen Depot. Bei gleichem Wertpapier und Ex-Tag ersetzt sie die automatische Berechnung, auch wenn sie erst später eintrifft. Ist der Split nur im Brokerexport enthalten, verwendet Research das aus dem Depotbestand ermittelte Verhältnis nur für dieses Depot.

Unter **Transaktionen** siehst du die automatisch berücksichtigten Splits. Bei fehlendem Vorbestand oder nicht exakt darstellbaren Bruchstücken prüfe den Hinweis und importiere die tatsächliche Stückzahländerung des Brokers. Weicht das Buchungsdatum vom Ex-Tag ab, prüfe beide Daten vor dem Import. Unter **Einstellungen → Admin → Splits & Wechselkurse** kannst du fehlende Katalogsplits ergänzen.

## Depots und Währungen

Unter **Einstellungen → Konto → Depot & Währung** kannst du ein Depot anlegen und zwischen deinen Depots wechseln. Das erste Depot bleibt in EUR. Bei weiteren Depots wählst du die Währung beim Anlegen, etwa USD oder CHF. Sie gilt dauerhaft für Verrechnungskonto, Buchungen, Gewinn und Verlust sowie Jahresberichte.

Optional zeigt die Übersicht den aktuellen Depotwert in einer zweiten Währung an. Der Wechselkurs gilt für die gesamte Summe. Du siehst den Kursstand oder einen Hinweis auf den fehlenden Kurs. Diese persönliche Einstellung lässt Buchungen und historische Berichte unverändert.

### Fremdwährungen

- Bei manuellen Buchungen gibst du Betrag, Stückpreis und Gebühren in der Originalwährung ein. Übernimm den Kurs aus der Abrechnung in Einheiten der Depotwährung je Originaleinheit. In einem USD-Depot ergeben 100 EUR bei 1,20 USD je EUR einen Bruttobetrag von 120 USD. Die Abrechnung behält diesen Kurs auch nach einer Marktkorrektur.
- Unter **Splits & Wechselkurse** erfasst ein Admin ein Währungspaar und den Betrag in der Zielwährung für eine Einheit der Ausgangswährung. Für britische Pence gibt es GBX. Stockify verwendet den letzten verfügbaren Kurs bis einschließlich Handelstag und kann Gegenkurse sowie Kombinationen über EUR oder USD berechnen. Ist der Kurs älter als vier Kalendertage, erscheint ein Hinweis. Unter **Positionen** siehst du Originalkurs und Wechselkursquelle.
- Transaktions-CSV-Dateien benötigen für Geldbuchungen eine Spalte `Währung` oder `currency` mit der Depotwährung. Zusätze an Betrag, Gebühr und Stückpreis müssen dazu passen. Bei einem USD-Depot ist `100 USD` gültig, `100 EUR` wird abgewiesen. Stückzahlen und Wechselkurse enthalten keine Währungszeichen. Für eine vollständige Sicherung einschließlich Originalbeträgen, Abrechnungskursen und Splitverknüpfungen verwende das [PostgreSQL-Backup](backup.md).

### Bitcoin und Ether

Die [Startdaten von Market Data](../market-data/README.md#bitcoin-und-ether) enthalten BTC und ETH mit aktiven USD-Kursquellen. Bei konfiguriertem EODHD-Zugang ruft Market Data die Tageskurse standardmäßig täglich um 22:30 Uhr UTC ab. Für die Bewertung in einem EUR-Depot benötigt Stockify zusätzlich einen zum Handelstag passenden Wechselkurs. **Katalog abgleichen** übernimmt die Instrumente und vorhandene Anbieterkurse. **Abrufen** übernimmt für ein einzelnes Instrument gespeicherte Anbieterdaten aus dem verbundenen Dienst. Liegen dort keine Kurse vor, kann ein Admin den Anbieterabruf in Market Data aktivieren. Kurse der Quelle `MANUAL` übernimmst du über den ZIP-Import mit Vorschau.

## Buchung stornieren

Wähle bei der Buchung das Papierkorbsymbol. Du kannst einen Stornogrund mit bis zu 500 Zeichen angeben. Nach der Bestätigung berechnet Stockify das Depot neu. Die Buchung bleibt mit Zeitpunkt, Konto und gegebenenfalls Grund im Journal erhalten.

## Gemeinsamer Instrumentenkatalog

Unter **Einstellungen → Admin → Instrumentenkatalog** öffnen Admins ein Instrument aus der Tabelle oder wählen **Instrument anlegen**. Auf der Detailseite bearbeiten sie Emittent, Branche, Beschreibungen, Fondsprofil und EODHD-Zuordnung. Bei Aktien erfassen Admins Jahres- und Quartalsberichte. Research berechnet das historische Jahres-KGV aus Schlusskurs und Jahresgewinn je Aktie. Auch Wertpapiere außerhalb des eigenen Depots lassen sich in Research öffnen und beobachten.

Wähle bei mehreren Aktienklassen unter **Gesellschaft zuordnen** dieselbe Gesellschaft. Um sie umzubenennen, ändere bei einer schon verknüpften Aktie den **Namen der Gesellschaft**. Das wirkt sich auf alle verknüpften Instrumente aus. Bei vorhandenen Berichten schützt Stockify die Zuordnung vor einem versehentlichen Wechsel.

Bei Aktien kannst du die **SEC-CIK des Unternehmens** in den Stammdaten eintragen. Sie gilt für alle Aktienklassen derselben Gesellschaft. Stockify verhindert, dass du dieselbe CIK einer zweiten Gesellschaft zuweist. Unter **Einstellungen → Admin → Datenabrufe** kannst du auch nach der CIK suchen.

Wähle beim Bearbeiten eines Berichts zwischen **Unternehmenszahlen** und **Aktienwerte und Kennzahlen**. Umsatz oder Gewinn gelten für die gesamte Gesellschaft. Eine Änderung am Gewinn je Aktie gilt nur für die gewählte Klasse. Unter **Änderungsverlauf und Quellen** siehst du die einzelnen Fassungen und verfügbare SEC-Belege. Eigene Korrekturen bleiben beim erneuten Abruf erhalten. Leere das korrigierte Feld und speichere, um wieder den Anbieterwert zu verwenden. Bei einer zwischenzeitlichen Änderung lade den Bericht neu und prüfe den aktuellen Stand.

Unter **Unternehmensberichte → Berichte per API laden** können Admins die verfügbaren Zahlen von SEC EDGAR oder EODHD prüfen und ausgewählte Berichte speichern. Die Zugangseinstellungen stehen im [Backend-README](../core/README.md#unternehmensberichte-per-api-importieren).

### Datenabrufe

Unter **Einstellungen → Admin → Datenabrufe** siehst du die zuletzt gespeicherten Kurse und Berichtsperioden. Das Pfeilsymbol **Ansicht aktualisieren** lädt nur die Anzeige neu.

Bei [angebundener Market-Data-API](installation.md#core-mit-market-data-verbinden) beziehen alle folgenden Aktionen ausschließlich bereits gespeicherte Anbieterdaten. Wenn Werte fehlen, kannst du neue Anbieterabfragen [in Market Data](../market-data/README.md#synchronisierungen-starten-und-prüfen) starten.

Unter **Anbieterabrufe in Market Data** siehst du die verbleibenden EODHD-Einheiten, fällige Kurse und Split-Prüfungen sowie die letzten erfolgreichen Abrufe, Fehler und nächsten Startzeiten. Ein teilweise abgeschlossener Lauf kann etwa bedeuten, dass das Tageslimit nach einigen erfolgreichen Abrufen erreicht wurde. Der Abschnitt **Gesamter Katalog** zeigt separat, wann Core die Daten übernommen hat. Das Lesen des Status verbraucht keine Anbietereinheiten.

- **Mit Market Data synchronisieren** übernimmt Stammdaten, Kurse, Splits, Wechselkurse und Berichte des gesamten Katalogs. Der erste Lauf liest die volle Historie ein. Später kannst du **Gesamte Historie erneut einlesen** wählen, um auch ältere Lücken zu schließen. Andernfalls übernimmt Core die Änderungen seit dem letzten erfolgreichen Abgleich. Manuelle Korrekturen bleiben erhalten. Die Seite zeigt den Fortschritt und den nächsten [geplanten Abgleich](configuration.md#zeitpläne-in-core) in deiner lokalen Zeitzone.
- **Abrufen** in einer Zeile übernimmt ausschließlich die ausgewählte Datenart für dieses Instrument. Andere gesetzte Häkchen spielen dabei keine Rolle. Bei Wertpapieren ohne lokale EODHD-Zuordnung muss die ISIN im Abrufzeitraum eine eindeutige Kursreihe liefern. Bei Coins sucht Stockify nach dem Kürzel. Ist etwa nur BTC in USD verfügbar, ergänzt der Abruf die USD-Reihe und behält bisherige EUR-Kurse und die bevorzugte Notierung bei. Bei mehreren möglichen Reihen hilft der Katalogabgleich.
- **Auswahl abrufen** verarbeitet die markierten Instrumente. Liegen einzelne davon außerhalb des Filters, kannst du nur die sichtbare Auswahl abrufen. Der Fortschrittsbalken zählt die bearbeiteten Instrumente.

**Bereits aktuell** bedeutet, dass es keine Änderungen zu speichern gab. **Keine passenden Daten in Market Data** bedeutet, dass für die Datenart und den abgefragten Zeitraum keine passenden Anbieterwerte vorliegen. Vorhandene Werte bleiben erhalten. Nach Abschluss aktualisiert sich die Tabelle automatisch.

Unter **Letzte Abrufe** stehen die zehn jüngsten Instrumentenabrufe. Unterbrochene Läufe werden nach einem Neustart automatisch fortgesetzt. Im Direktbetrieb zeigt die Seite das verbleibende [EODHD-Kontingent](../core/README.md#eodhd-kontingent).

### Bevorzugte Kursquelle

Unter **Notierungen und Kursquellen** siehst du die lokal gespeicherten Reihen eines Instruments. Für eine importierte Amazon-Notierung können dort der Handelsplatz `XNAS`, das Symbol `AMZN`, die Währung `USD` und das Anbietersymbol `AMZN.US` stehen. Das Eingabefeld unter **Direktabruf über EODHD** kann dabei leer bleiben.

Wähle die gewünschte Reihe und klicke auf **Kurswahl speichern**. Die Auswahl gilt für alle Depots der Instanz, auch für historische Bewertungen. Du kannst sie mit **Automatisch auswählen** und **Kurswahl speichern** zurücksetzen. Bestehende Kurse und Abrufpläne bleiben erhalten.

Stockify verwendet den jüngsten zum Stichtag nutzbaren Kurstag. Bei mehreren Kursen an diesem Tag haben manuelle Kurse Vorrang vor der gewählten Reihe. Ohne feste Auswahl bevorzugt die Depotbewertung bei gleichem Datum direkte Eurokurse. Für den Vergleich zweier Stichtage muss dieselbe Reihe beide Kurse liefern.

## Trade Republic regelmäßig importieren

Unter **Transaktionen → CSV importieren** den unveränderten Export auswählen, die Vorschau prüfen und neue Buchungen übernehmen. Auch überlappende Exporte lassen sich wiederholt einlesen. Die Buchungsreferenz bestimmt, ob eine Buchung bereits vorhanden ist. Bei Konflikten zeigt die Vorschau die Dateizeile und die abweichenden Werte. Zugehörige Steuerbuchungen werden ebenfalls ausgelassen.

Falls die Bestätigung nach dem Speichern der Originaldatei ausbleibt, wähle im offenen Dialog **Buchungsstand prüfen**. Ist die Datei nur archiviert, erscheint die aktualisierte Vorschau. **Fehlende Buchungen übernehmen** verwendet dasselbe Original. Bei einem bereits abgeschlossenen oder vorgemerkten Import siehst du das Ergebnis.

Fehlt ein Instrument, speichert der Import die betroffenen Buchungen samt zugehöriger Steuerzeile zur Zuordnung. Bekannte Vorgänge werden direkt verarbeitet. Admins können das Instrument anlegen oder zuordnen. Anschließend lässt sich der vorgemerkte Teil unter **Transaktionen → Import fortsetzen** ohne erneuten Upload verbuchen.

Quarkus prüft die Importvorschau und speichert die normalisierten Buchungen in PostgreSQL. Du kannst sowohl den Brokerexport als auch eine aus Stockify exportierte Transaktionsdatei einlesen. Unterstützt sind Zahlungen in Depotwährung, Aktien-, Fonds- und Kryptohandel, Dividenden, Zinsen, Gebühren, Steuerabzüge, Steuererstattungen und Stückzahländerungen durch Splits.

Der Export im Transaktionsbuch erzeugt `stockify-transactions.csv` für alle Buchungen des aktuellen Filters. Trefferzahl und Nettosumme gelten ebenfalls über alle Seiten. Die Datei verwendet englische Spaltennamen, ein Komma als Trennzeichen und den Dezimalpunkt. Die Buchungs-IDs ermöglichen den Abgleich beim Reimport ins selbe Depot. Prüfe bei alten Exporten manuell erfasste Buchungen ohne Referenz in der Vorschau. Deren Identität lässt sich nur mit einer ursprünglichen Buchungs-ID eindeutig feststellen.

Stockify liest die Datei im Browser und sendet die erkannten Buchungen zur Vorschau ans Backend. Erst beim Bestätigen lädt es die vollständige Originaldatei ins private Depot hoch. Angaben wie IBAN und Verwendungszweck bleiben dadurch in der Originaldatei enthalten. Nuxt stellt nur `web/public/` statisch bereit. Private Brokerexporte gehören außerhalb der statisch bereitgestellten Dateien.

## Marktdaten teilen

Unter **Einstellungen → Admin → Import & Export → Exportieren** sind die **Tageskurse** des gesamten Katalogs als CSV voreingestellt. Mit **Alle auswählen** markierst du alle 13 Datenarten auf einmal. Anschließend kannst du das ZIP herunterladen. Über die Kästchen neben **Marktdaten** und **Stammdaten** wählst du ganze Gruppen aus oder ab. Bei mehreren Datenarten wechselt Stockify automatisch zu ZIP.

Für einzelne Wertpapiere wählst du unter **Instrumente** die Option **Auswahl**. Du kannst einen Suchbegriff eingeben und alle Treffer über sämtliche Seiten hinweg markieren. Die Auswahl bleibt erhalten, wenn du weiter suchst oder andere Datenarten auswählst. Mit **Gesamter Katalog** exportierst du wieder alle Instrumente. Wechselkurse umfassen immer alle Währungen.

Konten, Depots, API-Zugänge und interne Datenbankkennungen bleiben lokal. Prüfe eigene Beschreibungen vor der Weitergabe auf persönliche Angaben.

### Kurse aus einer anderen Anwendung importieren

Eine CSV mit diesen vier Spalten genügt für ein bereits bekanntes Wertpapier.

```csv
isin,quote_date,currency,close_price
DE0000000001,2025-01-02,EUR,101.25
DE0000000001,2025-01-03,EUR,101.375
```

Die ISIN im Beispiel ist fiktiv. Ohne ISIN kannst du die Spalte `symbol` verwenden, wenn das Symbol im Zielkatalog eindeutig ist. Mit `source` kannst du verschiedene Anbieter trennen. Fehlt die Quelle, verwendet Stockify `CSV`. Die [Kursvorlage](../web/public/prices.csv) enthält auch die optionalen Spalten.

1. Wähle **Marktdaten importieren** und lade eine CSV oder ein ZIP hoch. Stockify erkennt einzelne CSVs anhand ihrer Spalten.
2. **Datei prüfen** zeigt je Datenart neue, aktualisierte und übersprungene Zeilen. Zu den Aktualisierungen gehören ergänzte Stammdaten und neuere Versionen bereits importierter EODHD- oder EZB-Kurse. Manuelle Kurse und frühere Importe ohne Versionsangabe bleiben erhalten.
3. Bestätige den Import in der Vorschau. Die Schaltfläche zeigt die Anzahl der neuen und aktualisierten Zeilen. Bei unbekannten Instrumenten, mehrdeutigen Symbolen oder widersprüchlichen Splitverhältnissen wird die gesamte Lieferung zurückgewiesen. Splits wirken automatisch auf Depotberechnungen und erzeugen keine zusätzliche Journalbuchung.

### Kurse und Unternehmensdaten weitergeben

Für einen Empfänger mit eigenem Katalog genügt oft eine CSV. Fehlen ihm die Instrumente, wähle **ZIP** und aktiviere **Benötigte Stammdaten mitliefern**. Bei Auswahl aller Datenarten sind die Stammdaten bereits enthalten. Für Jahres- und Quartalszahlen wähle zusätzlich **Finanzberichte**. Eine Zeile in `reports.csv` enthält die Unternehmenszahlen und die Kennzahlen der jeweiligen Aktie zusammen. Name und SEC-CIK stehen in denselben Spalten wie in den Stammdaten.

Die Dateien liegen unter `stockify-data/`. Bei 256 MiB vor Komprimierung beginnt eine weitere Kursdatei mit derselben Kopfzeile. Einzelne CSVs bleiben ungeteilt.

Bei der Ersteinrichtung legt Stockify Länder, Währungen, Sektoren, eine erste Auswahl an Branchen sowie die Anbieter SEC, EODHD und MANUAL an. Unternehmen und Handelsplätze kommen mit der Katalogpflege und den importierten Daten hinzu. Neue Länder und Währungen benötigen ihre eigene CSV.

### Eigene Branchen importieren

Für `industries.csv` reichen die Namen. Stockify legt fehlende Branchen und Sektoren an und verknüpft sie.

```csv
industry_name,sector_name
Quantencomputer,Technologie
```

Der Export zeigt beide Namen und ergänzt vorhandene Codes. Der Sektorname bleibt nur leer, wenn der Branche noch kein Sektor zugeordnet ist.

[Dateiformate und Beispiele für automatisierte Lieferungen](../core/README.md#katalog-zwischen-instanzen-übertragen)
