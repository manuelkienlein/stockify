# Stockify verwenden

[Dokumentation](README.md) · [Erste Schritte](getting-started.md) · [Administration](administration.md) · [Fehlersuche](troubleshooting.md)

Starte mit dem [richtigen Depot](#depots-und-währungen). Dann kannst du [eine CSV importieren](#trade-republic-regelmäßig-importieren) oder [einzelne Buchungen erfassen](#manuell-buchen). Für die spätere Auswertung helfen die Beispiele zu [FIFO und Depotwert](#depotdaten-und-bewertungen) und [Aktiensplits](#aktiensplits-und-reverse-splits).

## Funktionen

- **Übersicht** mit Depotwert, Ertrag seit Beginn und Verrechnungskonto. Die Nettoeinzahlungen stehen beim Ertrag. Der gewählte Zeitraum lässt sich in die Performance-Ansicht übernehmen.
- **Positionen** mit Stückzahl, FIFO-Einstand, Marktwert und Gewicht. Das Ergebnis je Wertpapier enthält realisierte und unrealisierte Beträge, Dividenden, Steuern und sonstige Kosten. Geschlossene Positionen bleiben auswertbar.
- **Transaktionen** mit manueller Eingabe, Suche, Filtern, CSV-Export und Importvorschau. Stockify erkennt Trade-Republic- und Stockify-Exporte.
- **Performance** mit dem Verlauf des Kontosaldos und, soweit Kursdaten vorliegen, zeitgewichteter Rendite und Drawdown.
- **Jahresberichte** mit auswählbarem Kalenderjahr, Vermögensverlauf, Ein- und Auszahlungen sowie Ranglisten geschlossener Trades. Bei vollständigen Bewertungen kommen Anfangs- und Endwert, Jahresrendite, Drawdown und annualisierte Volatilität hinzu. Die Druckansicht lässt sich als PDF speichern.
- **Research** mit markierbaren Zeiträumen im Linien- oder Kerzenchart, gebuchtem Bestandsverlauf und Dividenden nach Monat oder Jahr. Bei verfügbaren Kursen lässt sich der Bestand mit dem Kurs vergleichen. Dazu kommen Drawdown, Jahreskennzahlen und Transaktionen.
- **Watchlist** für Wertpapiere, die du im Blick behalten willst. Über den Stern in Research kannst du auch Instrumente ohne Depotbestand hinzufügen.
- **[Kursalarme](#kursalarme)** für Zielkurse und Rückgänge vom letzten 52-Wochen-Hoch.
- **Steuern** mit Jahresfilter, gebuchten Steuerzahlungen und einer getrennten Modellrechnung für Verlustverkauf und Rückkauf. Die Rechnung verwendet offene Kauflose und manuell eingegebene verrechenbare Gewinne.

## Depots und Währungen

Klicke in der Kopfzeile des Arbeitsbereichs auf den Depotnamen und wähle das gewünschte Depot aus. Du bleibst beim Wechsel auf der aktuellen Seite. Am Ende der Liste findest du **Depots verwalten**. Die Auswahl bleibt für dein Konto gespeichert. Buchungen, Positionen, Watchlist, Verrechnungskonto und Jahresberichte gehören jeweils zum gewählten Depot. Prüfe vor einem Import, welches Depot aktiv ist.

Unter **Einstellungen → Depots** kannst du alle eigenen Depots verwalten.

- **Neues Depot** öffnet die Eingabe für Name und Währung. Mit **Anlegen und auswählen** wechselst du direkt zum neuen, leeren Depot. Dein erstes Depot wird in EUR geführt. Bei weiteren Depots kannst du etwa USD oder CHF wählen.
- Das Stiftsymbol ändert den Namen. Die Depotwährung gilt dauerhaft für Buchungen und Bewertungen.
- Über den Papierkorb kannst du nach Bestätigung ein inaktives, leeres Depot löschen. Auch stornierte Buchungen, Importe oder eine gefüllte Watchlist verhindern das Löschen.

Die zusätzliche Anzeigewährung gilt für alle deine Depots. Weicht sie von der Depotwährung ab, zeigt die Übersicht den Depotwert in beiden Währungen. Der Wechselkurs gilt für die gesamte Summe. Du siehst den Kursstand oder einen Hinweis auf den fehlenden Kurs. Diese persönliche Einstellung lässt Buchungen und historische Berichte unverändert.

### Fremdwährungen

- Bei manuellen Buchungen gibst du Betrag, Stückpreis und Gebühren in der Originalwährung ein. Übernimm den Kurs aus der Abrechnung in Einheiten der Depotwährung je Originaleinheit. In einem USD-Depot ergeben 100 EUR bei 1,20 USD je EUR einen Bruttobetrag von 120 USD. Die Abrechnung behält diesen Kurs auch nach einer Marktkorrektur.
- Unter **Splits & Wechselkurse** erfasst ein Admin ein Währungspaar und den Betrag in der Zielwährung für eine Einheit der Ausgangswährung. Für britische Pence gibt es GBX. Stockify verwendet den letzten verfügbaren Kurs bis einschließlich Handelstag und kann Gegenkurse sowie Kombinationen über EUR oder USD berechnen. Ist der Kurs älter als vier Kalendertage, erscheint ein Hinweis. Unter **Positionen** siehst du Originalkurs und Wechselkursquelle.
- Transaktions-CSV-Dateien benötigen für Geldbuchungen eine Spalte `Währung` oder `currency` mit der Depotwährung. Zusätze an Betrag, Gebühr und Stückpreis müssen dazu passen. Bei einem USD-Depot ist `100 USD` gültig, `100 EUR` wird abgewiesen. Stückzahlen und Wechselkurse enthalten keine Währungszeichen. Für eine vollständige Sicherung einschließlich Originalbeträgen, Abrechnungskursen und Splitverknüpfungen verwende das [PostgreSQL-Backup](backup.md).

### Bitcoin und Ether

Die [Startdaten von Market Data](../market-data/README.md#bitcoin-und-ether) enthalten BTC und ETH mit aktiven USD-Kursquellen. Bei konfiguriertem EODHD-Zugang ruft Market Data die Tageskurse standardmäßig täglich um 22:30 Uhr UTC ab. Für die Bewertung in einem EUR-Depot benötigt Stockify zusätzlich einen zum Handelstag passenden Wechselkurs. Bei fehlenden Daten kann ein Admin die [Abrufe und Kursquellen prüfen](administration.md#datenabrufe).

## Trade Republic regelmäßig importieren

1. Prüfe das aktive Depot und seine Währung. Wähle **Transaktionen → CSV importieren** und lade den unveränderten Export. Stockify akzeptiert UTF-8-Dateien mit der Endung `.csv`, `.tsv` oder `.txt` bis 10 MiB.
2. Prüfe die Vorschau und besonders die Hinweise zu einzelnen Zeilen. Du kannst jetzt noch abbrechen.
3. Bestätige die neuen Buchungen. Vergleiche nach dem Import die Stückzahlen unter **Positionen** und den Saldo in der **Übersicht** mit dem Broker.

| Meldung in der Vorschau | Bedeutung und nächster Schritt |
| --- | --- |
| Bereits erfasst | Stockify hat dieselbe Buchung schon im Depot gefunden. Überlappende Exporte lassen sich so erneut einlesen. |
| Konflikte | Dieselbe Referenz hat abweichende Werte. Vergleiche die angezeigte Zeile mit der bestehenden Buchung. Stockify überspringt den Konflikt und zugehörige Steuerzeilen. |
| Buchungen werden vorgemerkt | Ein Instrument aus dem Brokerexport fehlt. Wähle **Import und Vormerkung speichern**. Bekannte Vorgänge werden gebucht. Unter **Transaktionen → Vorgemerkte Importe** siehst du, wie viele Kennungen inzwischen zum Katalog passen. Stockify erkennt gleiche ISINs automatisch. Wähle **Import fortsetzen** oder bei [offenen Zuordnungen](administration.md#offene-zuordnungen) **Zugeordnete Vorgänge buchen**. Ungeklärte Vorgänge bleiben mit ihren Steuerbuchungen vorgemerkt. Du brauchst die Datei kein zweites Mal hochzuladen. |
| Übersprungene Zeilen | Prüfe die genannte Zeile, Währung und Kennung. Ein Teilimport lässt fehlerhafte Zeilen aus. |

Falls die Bestätigung nach dem Speichern der Originaldatei ausbleibt, wähle im offenen Dialog **Buchungsstand prüfen**. Ist die Datei nur archiviert, erscheint die aktualisierte Vorschau. **Fehlende Buchungen übernehmen** verwendet dasselbe Original. Bei einem bereits abgeschlossenen oder vorgemerkten Import siehst du das Ergebnis.

### Export und Datenschutz

Du kannst sowohl den Brokerexport als auch eine aus Stockify exportierte Transaktionsdatei einlesen. Unterstützt sind Zahlungen in Depotwährung, Aktien-, Fonds- und Kryptohandel, Dividenden, Zinsen, Gebühren, Steuerabzüge, Steuererstattungen und Stückzahländerungen durch Splits.

Der Export im Transaktionsbuch erzeugt `stockify-transactions.csv` für alle Buchungen des aktuellen Filters. Trefferzahl und Nettosumme gelten ebenfalls über alle Seiten. Die Datei verwendet englische Spaltennamen, ein Komma als Trennzeichen und den Dezimalpunkt. Die Buchungs-IDs ermöglichen den Abgleich beim Reimport in dasselbe Depot. Prüfe bei alten Exporten manuell erfasste Buchungen ohne Referenz in der Vorschau. Deren Identität lässt sich nur mit einer ursprünglichen Buchungs-ID eindeutig feststellen.

Für die Vorschau liest der Browser die Datei und sendet den Dateinamen, erkannte Instrumente und Buchungsdaten an deine Stockify-Installation. Erst beim Bestätigen lädt der Browser die vollständige Originaldatei ins private Depot hoch. Angaben wie IBAN und Verwendungszweck bleiben dadurch in der Originaldatei enthalten. Bewahre private Brokerexporte außerhalb des öffentlich zugänglichen Ordners `web/public/` auf.

## Manuell buchen

Wähle **Neue Transaktion** und dann den **Buchungstyp**. Eine Einzahlung benötigt nur Datum, Währung und Betrag. Für einen Kauf oder Verkauf wählst du zusätzlich das Wertpapier und gibst Stückzahl, Kurs je Stück und die Gebühr separat an. Verwende positive Beträge. Der Buchungstyp legt die Richtung des Geldflusses fest.

Prüfe den angezeigten Betrag und wähle **Buchung speichern**. Bei einer Abrechnung in anderer Währung gib den [Abrechnungskurs](#fremdwährungen) vom Beleg ein. Wenn die Bestätigung ausbleibt, prüfe zuerst das Transaktionsbuch. Über **Erneut senden** im selben Dialog behält die Buchung ihre Referenz.

## Buchung stornieren

Wähle bei der Buchung das Papierkorbsymbol. Du kannst einen Stornogrund mit bis zu 500 Zeichen angeben. Nach der Bestätigung berechnet Stockify das Depot neu. Die Buchung bleibt mit Zeitpunkt, Konto und gegebenenfalls Grund im Journal erhalten.

## Depotdaten und Bewertungen

Der **Depotwert** ist die Summe aus dem Saldo des Verrechnungskontos und dem Wert der offenen Positionen. **Nettoeinzahlungen** sind Einzahlungen abzüglich Auszahlungen. Wenn du 1.000 € einzahlst und dein Depot anschließend 1.080 € wert ist, beträgt der Ertrag ohne weitere Ein- oder Auszahlungen 80 €.

### Wie FIFO den Verkaufsgewinn bestimmt

Beim Verkauf zählen die ältesten noch offenen Stücke zuerst (First In, First Out). Handelsgebühren erhöhen den Einstand beim Kauf und mindern den Erlös beim Verkauf.

| Vorgang | Rechnung | Ergebnis |
| --- | --- | --- |
| Kauf von 2 Stück zu 50 € mit 2 € Gebühr | (2 × 50 € + 2 €) ÷ 2 | 51 € Einstand je Stück |
| Kauf von 1 Stück zu 60 € ohne Gebühr | 1 × 60 € | Ein weiteres Kauflos mit 60 € Einstand |
| Verkauf von 1 Stück zu 70 € mit 1 € Gebühr | 70 € − 1 € − 51 € | 18 € realisierter Gewinn |

Im Depot bleiben ein Stück zu 51 € und eines zu 60 €. Die verbleibenden Anschaffungskosten betragen 111 €. Bei einem Kurs von 65 € sind beide zusammen 130 € wert. Der noch **unrealisierte Gewinn** beträgt 19 €.

Die Gesamtperformance einer Position umfasst realisierte und unrealisierte Erträge, Dividenden, zugeordnete Steuern und sonstige Gebühren. Die Prozentzahl bezieht sich auf die kumulierten Kaufkosten. Fehlen frühere Käufe, kann Stockify den Einstand nicht sicher zuordnen und weist darauf hin.

### Welcher Kurs zählt?

Unter **Positionen** siehst du Quelle und Stichtag der Bewertung in Depotwährung. Für die aktuelle Bewertung kann Stockify auf den letzten gebuchten Handelspreis zurückgreifen, wenn ein Marktkurs fehlt oder älter ist. **Research** zeigt die gespeicherte Kursreihe in ihrer eigenen Währung. Für die Depotbewertung kann deshalb zusätzlich ein [Wechselkurs](#fremdwährungen) nötig sein.

In Research und der Watchlist vergleicht **Zum Vorkurs** den angezeigten Schlusskurs mit dem vorherigen verfügbaren Schlusskurs derselben Währung. Das Kursdatum steht direkt unter dem Preis. Stockify rechnet beide Kurse auf dieselbe Stückelung um. Ein Strich bedeutet, dass der Vergleichskurs fehlt.

### Performance und Jahresberichte

Die zeitgewichtete Rendite verknüpft die Renditen der einzelnen Zeitabschnitte. Sie berücksichtigt dabei Ein- und Auszahlungen, damit etwa eine Einzahlung nicht als Kursgewinn erscheint. Der Drawdown beschreibt den Rückgang vom bisherigen Höchststand. Fällt der Wert ohne weitere Ein- oder Auszahlungen von 100 auf 90, beträgt der Rückgang 10 %.

Unter **Jahresberichte** öffnet ein Klick auf die Jahreszahl den Bericht auf einer eigenen Seite. Den Link (z. B. `/analytics/annual-reports/2025`) kannst du als Lesezeichen speichern. Im Bericht kannst du das Jahr wechseln, den Bericht drucken oder über **Zum Jahresvergleich** zurückkehren.

Übersicht, Performance und Jahresberichte zeigen den Saldo des Verrechnungskontos und die Nettoeinzahlungen. Für den historischen Depotwert gilt der letzte am jeweiligen Tag verfügbare Wertpapierkurs. Nach mehr als vier Kalendertagen erscheint ein Hinweis. Klappe ihn auf, um die betroffenen Positionen zu sehen. Bis ein neuer Kurs vorliegt, kann der Verlauf deshalb flach aussehen.

Fehlt für eine Position noch jeder Kurs oder ist der Bestand unklar, bleibt der Tag im Diagramm leer. Ohne Ein- oder Auszahlung in der Lücke setzt Stockify die Rendite vom letzten bekannten Depotwert aus fort. Fehlt die Berechnungsgrundlage, zeigt die Ansicht, wann Rendite und Drawdown neu beginnen. Für die Volatilität zählen nur vollständige Kalendermonate.

## Aktiensplits und Reverse Splits

Stockify berücksichtigt bekannte Splits ab dem Ex-Tag automatisch. Bei einem Split von 2 für 1 werden aus 10 Aktien zu 100 € rechnerisch 20 Aktien zu 50 €. Depotwert und gesamte Anschaffungskosten bleiben durch den Split unverändert. Research zeigt frühere Kurse und Bestände in heutigen Stückzahlen. Die Transaktionsliste und der CSV-Export behalten die tatsächlich gebuchten Beträge und Stückzahlen.

- **Ohne Market Data** lädt Core beim Kursabruf für Wertpapiere auch die verfügbare Split-Historie von EODHD. Eine Aktie muss dafür in keinem Depot liegen. Für regelmäßige Aktualisierungen kann ein Admin den Zeitplan für das Wertpapier aktivieren.
- **Mit Market Data** übernehmen der Katalogabgleich und der Einzelabruf die dort gespeicherten Splits. Das umfasst auch in Market Data manuell eingetragene Ereignisse.
- **Mit Trade-Republic-CSV** gilt die gebuchte Stückzahländerung im jeweiligen Depot. Bei gleichem Wertpapier und Ex-Tag ersetzt sie die automatische Berechnung, auch wenn sie erst später eintrifft. Ist der Split nur im Brokerexport enthalten, verwendet Research das aus dem Depotbestand ermittelte Verhältnis nur für dieses Depot.

Unter **Transaktionen** siehst du die automatisch berücksichtigten Splits. Bei fehlendem Vorbestand oder nicht exakt darstellbaren Bruchstücken prüfe den Hinweis und importiere die tatsächliche Stückzahländerung des Brokers. Weicht das Buchungsdatum vom Ex-Tag ab, prüfe beide Daten vor dem Import. Ein Admin kann [fehlende Katalogsplits ergänzen](administration.md#splits-und-wechselkurse).

## Dividendenzahlungen

Bei Aktien mit eigenen Buchungen öffnet Research zuerst **Depot & Ergebnis**. Solange für die ISIN noch Buchungen vorgemerkt sind, führt **Zu den Importen** zur Bestätigung im aktiven Depot. Erst nach der Buchung fließen diese Vorgänge in Bestand und Dividenden ein.

Unter **Research → Wertpapier → Dividenden** zeigt das Diagramm die gebuchten Bruttobeträge. Die Tabelle darunter führt die einzelnen Zahlungen in Depotwährung auf.

- **Stück bei Buchung** berücksichtigt die bis dahin gebuchten Käufe, Verkäufe und wirksamen Splits. Bei fehlender Kaufhistorie oder unklarem Bestand steht ein Strich.
- **Brutto je Stück** ergibt sich aus Bruttobetrag geteilt durch den damaligen Bestand. Der Bestand am Dividendenstichtag kann abweichen. Bei null oder unbekannter Stückzahl bleibt der Wert offen.
- **Steuer** zeigt verknüpfte Abzüge mit Minuszeichen und Erstattungen mit Pluszeichen. Beim Trade-Republic-Import ordnet Stockify die Steuer über die Buchungsreferenz zu. Ein Strich bedeutet, dass keine Steuerbuchung verknüpft ist.
- **Netto** berücksichtigt nur die zugeordneten Steuern und Gebühren. Eine separat erfasste Steuer am gleichen Tag fließt ohne passende Referenz nicht ein.

## Kursalarme

Öffne **Analyse → Kursalarme → Kursalarm anlegen** oder wähle in **Research** beim Wertpapier **Kursalarm**. Du kannst mehrere Alarme für dasselbe Instrument anlegen, auch ohne Position oder Watchlist-Eintrag. Sie gehören zu deinem Konto und bleiben beim Depotwechsel aktiv.

1. Wähle das Wertpapier und prüfe Kurswährung und Datum. Bei mehreren Kursreihen kannst du die Währung auswählen. Stockify rechnet für Alarme keine Währungen um.
2. Wähle die Bedingung und gib den Zielkurs oder den prozentualen Rückgang ein. Die Grenze selbst zählt als Treffer.
3. Prüfe die Vorschau und wähle **Alarm anlegen**. Ist die Bedingung bereits erfüllt, wird der Alarm sofort ausgelöst. Fehlt noch ein Kurs, wartet Stockify auf die erste verfügbare Bewertung.

| Regel | Beispiel | Erste passende Bewertung |
| --- | --- | --- |
| Kurs erreicht oder überschreitet | 120 EUR | 120 EUR oder mehr |
| Kurs erreicht oder unterschreitet | 90 EUR | 90 EUR oder weniger |
| Rückgang vom 52-Wochen-Hoch | 15 % bei einem bisherigen Hoch von 120 EUR | 102 EUR oder weniger |

Beim Drawdown zählt der höchste splitbereinigte Schlusskurs in den 364 Kalendertagen bis einschließlich des jeweiligen Kurstags. Steigt das Hoch auf 140 EUR, steigt die Schwelle im Beispiel auf 119 EUR. Fällt ein altes Hoch aus dem Zeitraum, kann die Schwelle wieder sinken. Bei kürzerer Historie zählt der verfügbare Zeitraum.

**Entscheidend sind die in Stockify gespeicherten Schlusskurse.** Tageshochs, Tagestiefs und deine Kaufkurse lösen keinen Alarm aus. Core prüft alle 15 Sekunden auf neue oder veränderte Schlusskurse. Wie aktuell diese sind, hängt von den eingerichteten Datenabrufen und Importen ab. Die Prüfung läuft auch bei geschlossenem Browser. Ein Alarm löst keinen zusätzlichen Anbieterabruf aus.

Bei einem Treffer erhältst du einmalig eine Nachricht im [Postfach](#postfach). Unter **Aktiv** kannst du Alarme bearbeiten oder löschen. Unter **Ausgelöst** siehst du den auslösenden Kurs und kannst die Bedingung über **Neu anlegen** übernehmen. Alarm und Nachricht lassen sich unabhängig voneinander löschen.

## Postfach

Öffne **Postfach** in der Seitenleiste oder die Glocke oben rechts. Die Zahl in der Seitenleiste zeigt die ungelesenen Nachrichten für dein Konto über alle Depots hinweg. Stockify prüft bei sichtbarem Tab alle 30 Sekunden, ob sich die Anzahl geändert hat. Über **Aktualisieren** kannst du sofort nachsehen.

- Mit **Ungelesen** blendest du bereits gelesene Nachrichten aus.
- Das Briefsymbol markiert eine Nachricht als gelesen oder wieder als ungelesen. Beim Öffnen des Postfachs bleibt der Lesestatus erhalten.
- **Alle als gelesen markieren** gilt für das gesamte Postfach, auch für weitere Seiten.
- Über den Papierkorb löschst du eine Nachricht nach Bestätigung dauerhaft.

## Einstellungen

Öffne **Einstellungen** unten links über deinem Benutzerkonto. Auf kleinen Bildschirmen öffnest du dazu zuerst das Menü oben links. Mit **Zum Arbeitsbereich** kehrst du zur vorherigen Seite zurück.

### Konto und Sicherheit

Gib unter **Konto & Sicherheit** dein aktuelles Passwort ein und bestätige das neue Passwort mit 12 bis 128 Zeichen. Wähle **Passwort ändern**. Du bleibst in diesem Browser angemeldet. Andere Sitzungen enden und deine API-Schlüssel bleiben gültig.

### API-Schlüssel

1. Wähle **API-Schlüssel → Schlüssel erstellen**. Gib dem Schlüssel einen Namen, etwa „Monatsbericht“.
2. Wähle unter **Laufzeit** 7, 30 oder 90 Tage, 1, 3 oder 5 Jahre oder **Unbegrenzt**. Vorausgewählt sind 30 Tage. Unbegrenzte Schlüssel haben kein Ablaufdatum und lassen sich jederzeit widerrufen. Jeder neue Schlüssel erhält zunächst Benutzerrechte. Damit kann eine Anwendung deine Depots lesen und bearbeiten.
3. Nur als Admin kannst du **Adminrechte erteilen** aktivieren. Damit kann die Anwendung zusätzlich Benutzer, Rollen und gemeinsame Katalog- und Marktdaten verwalten.
4. Kopiere den Schlüssel vor dem Schließen des Dialogs. Stockify zeigt ihn nur einmal an. [So verwendest du ihn in einer externen Anwendung](api.md#erste-abfrage).

Unter **Alle** siehst du aktive und abgelaufene Schlüssel mit Rolle, Erstellungsdatum und Ablaufzeit. Du kannst nach Name oder ID suchen und nach Status filtern.

**Widerrufen** sperrt einen aktiven Schlüssel nach Bestätigung sofort. Zum Wechseln erst einen neuen Schlüssel erstellen, die Anwendung umstellen und dann den alten widerrufen. Abgelaufene Schlüssel haben keinen Zugriff mehr. Mit **Entfernen** löschst du ihren Eintrag aus der Liste.

Für [Benutzerverwaltung](administration.md#benutzer-verwalten), [Instrumentenkatalog](administration.md#gemeinsamer-instrumentenkatalog), [Datenabrufe](administration.md#datenabrufe) und den [Austausch von Marktdaten](administration.md#marktdaten-teilen) gibt es einen eigenen Leitfaden für Admins.
