# Stockify administrieren

[Dokumentation](README.md) · [Konfiguration](configuration.md) · [Backup](backup.md) · [Fehlersuche](troubleshooting.md)

Öffne **Einstellungen** unten links. Der Bereich **Admin** erscheint für Konten mit Administratorrechten. Hier pflegst du gemeinsame Daten. Die Buchungen jedes Depots bleiben beim jeweiligen Konto.

| Aufgabe | Menü unter **Admin** | Wirkung |
| --- | --- | --- |
| [Konten und Rollen ändern](#benutzer-verwalten) | Benutzer | Betrifft die Zugänge des ausgewählten Kontos |
| [Fehlende Wertpapiere aus Brokerdateien zuordnen](#offene-zuordnungen) | Zuordnungen | Gibt vorgemerkte Buchungen für den Import frei |
| [Instrumente und Berichte pflegen](#gemeinsamer-instrumentenkatalog) | Instrumentenkatalog | Änderungen am Instrument oder an der Gesellschaft gelten für alle |
| [Kurse und Berichte aktualisieren](#datenabrufe) | Datenabrufe | Liest je nach Konfiguration beim Anbieter oder aus Market Data |
| [Splits und Umrechnungen ergänzen](#splits-und-wechselkurse) | Splits & Wechselkurse | Kann auch frühere Bewertungen verändern |
| [Gemeinsame Daten austauschen](#marktdaten-teilen) | Import & Export | CSV oder ZIP für den Katalog |

Für den laufenden Server helfen die [Betriebsprüfungen](#betrieb-prüfen). Für die erste Einrichtung siehe [Installation](installation.md).

## Benutzer verwalten

Unter **Einstellungen → Admin → Benutzer** können Admins Konten anlegen, E-Mail-Adressen und Rollen anderer Benutzer ändern und ungenutzte Konten löschen. Eine Änderung der E-Mail-Adresse oder Rolle beendet alle Sitzungen des betroffenen Kontos und widerruft dessen API-Schlüssel. Konten mit Buchungen oder anderen verknüpften Daten bleiben geschützt.

Das erste registrierte Konto erhält Adminrechte. Wer sich danach selbst registriert, erhält Benutzerrechte. Richte eine private Installation vor der Freigabe mit einer [Zugriffsbeschränkung am Proxy](installation.md#zugriff-von-außen) ein.

Persönliche API-Schlüssel haben eigene Rollen und Laufzeiten. Ein Admin kann auch einen Schlüssel mit Benutzerrechten erstellen. Bei einem Passwortwechsel bleiben Schlüssel gültig. [Schlüssel ausstellen und widerrufen](usage.md#api-schlüssel)

### Nachricht senden

Öffne **Einstellungen → Admin → Benutzer**, suche das Konto und wähle **Nachricht**. Prüfe die angezeigte E-Mail-Adresse, wähle den Nachrichtentyp und gib Betreff und Text ein. Mit **Senden** erscheint die Nachricht im [persönlichen Postfach](usage.md#postfach). Zum Testen kannst du dein eigenes Konto auswählen.

Der Typ **Kursalarm** kennzeichnet eine manuelle Nachricht. Für eine automatische Prüfung legt der Nutzer selbst einen [Kursalarm](usage.md#kursalarme) an. Derzeit erfolgt die Zustellung ausschließlich in Stockify. Als Admin kannst du fremde Postfächer und Lesestände nicht abrufen.

## Offene Zuordnungen

Du kannst den Trade-Republic-Export schon vor dem ersten Katalogabgleich importieren. Stockify merkt Buchungen für fehlende Instrumente vor. Sobald der Katalog ein Wertpapier mit derselben ISIN enthält, erkennt Stockify es auch bei abweichendem Namen, Kürzel oder anderer Handelswährung.

1. Wähle unter **Zuordnungen** die Aktion **Aus Market Data laden**. Bei einer [aktiven Verbindung](installation.md#core-mit-market-data-verbinden) markiert Stockify die dort verfügbaren offenen ISINs und Trade-Republic-Kryptokürzel aller Depots. Prüfe die Häkchen und wähle **Auswahl hinzufügen** für regelmäßige Aktualisierungen oder **Auswahl abrufen** für einen einmaligen Import. Über **Zuordnungen prüfen** kommst du zurück. Suche nach Name, ISIN oder Kürzel und filtere nach Status.
   - **Erkannt** zeigt einen eindeutigen Treffer. Du kannst ihn direkt buchen oder mit **Zuordnen** für die laufenden Vormerkungen festlegen. **Automatisch zuordnen** speichert alle sichtbaren erkannten Treffer auf einmal. Hat sich ein Treffer inzwischen geändert, überspringt Stockify ihn.
   - **Zugeordnet** zeigt bereits bestätigte Treffer.
   - **Offen** bedeutet, dass ein Instrument fehlt oder die Kennung geprüft werden muss.
2. Fehlt eine ISIN weiterhin, prüfe die Kennung und wähle bei Bedarf **Instrument anlegen**. Nach **Stammdaten speichern** erkennt Stockify die passende ISIN automatisch.
3. Bei Coins ohne ISIN genügt ein eindeutiges Kürzel. Gibt es mehrere Treffer, prüfe die Brokerangaben, wähle das passende Instrument und bestätige mit **Zuordnen**.
4. Unter **Transaktionen → Vorgemerkte Importe** wählt der Nutzer **Import fortsetzen**. Falls einzelne Kennungen noch offen sind, kann er mit **Zugeordnete Vorgänge buchen** bereits die übrigen Vorgänge übernehmen. Stockify behält ungeklärte Vorgänge einschließlich der zugehörigen Steuern für später. Ein erneuter Upload entfällt.

Bei einer gewöhnlichen Stockify-CSV kann die Vorschau ein fehlendes Wertpapier als fehlerhafte Zeile melden. In diesem Fall den Katalog ergänzen und die Datei erneut prüfen.

## Gemeinsamer Instrumentenkatalog

Eine weitere Börsennotierung derselben Aktie gehört zum vorhandenen Instrument. Eine andere Aktiengattung mit eigener ISIN bekommt einen eigenen Eintrag. Das [Beispiel mit zwei Handelsplätzen](data-model.md#von-der-firma-zum-tageskurs) zeigt, wann du eine neue Notierung oder Kursquelle brauchst.

Unter **Einstellungen → Admin → Instrumentenkatalog** öffnen Admins ein Instrument aus der Tabelle oder wählen **Instrument anlegen**. Bei gespeicherten Instrumenten gibt es je nach Typ bis zu drei Tabs.

- **Stammdaten** enthält Instrument, Gesellschaft und bei Fonds das Fondsprofil. Die optionale **EODHD-Zuordnung** lässt sich aufklappen.
- **Kurse & Splits** zeigt den Abruf, die Kursreihen für die Bewertung und alle Katalogsplits für dieses Instrument. Bei Kryptowährungen heißt der Tab **Kurse**.
- **Berichte** ist für Aktien verfügbar. Hier kannst du Jahres- und Quartalsberichte abrufen, anlegen und korrigieren.

Research berechnet das historische Jahres-KGV aus Schlusskurs und Jahresgewinn je Aktie. Auch Wertpapiere außerhalb des eigenen Depots lassen sich in Research öffnen und beobachten.

Wähle bei mehreren Aktienklassen unter **Gesellschaft zuordnen** dieselbe Gesellschaft. Um sie umzubenennen, ändere bei einer schon verknüpften Aktie den **Namen der Gesellschaft**. Das wirkt sich auf alle verknüpften Instrumente aus. Bei vorhandenen Berichten schützt Stockify die Zuordnung vor einem versehentlichen Wechsel.

Bei Aktien kannst du die **SEC-CIK** unter **Stammdaten → Gesellschaft** eintragen. Das ist die Kennung, unter der das Unternehmen seine Berichte bei der US-Börsenaufsicht SEC einreicht. Sie gilt für alle Aktienklassen derselben Gesellschaft. Stockify verhindert, dass du dieselbe CIK einer zweiten Gesellschaft zuweist. Unter **Einstellungen → Admin → Datenabrufe** kannst du auch nach der CIK suchen.

Wähle beim Bearbeiten eines Berichts zwischen **Unternehmenszahlen** und **Aktienwerte und Kennzahlen**. Umsatz oder Gewinn gelten für die gesamte Gesellschaft. Eine Änderung am Gewinn je Aktie gilt nur für die gewählte Klasse. Unter **Änderungsverlauf und Quellen** siehst du die einzelnen Fassungen und verfügbare SEC-Belege. Eigene Korrekturen bleiben beim erneuten Abruf erhalten. Leere das korrigierte Feld und speichere, um wieder den Anbieterwert zu verwenden. Bei einer zwischenzeitlichen Änderung lade den Bericht neu und prüfe den aktuellen Stand.

Unter **Berichte → Vorschau laden** können Admins die verfügbaren Zahlen von SEC EDGAR oder EODHD prüfen und ausgewählte Berichte speichern. Die Zugangseinstellungen stehen im [Core-Leitfaden](../core/README.md#unternehmensberichte-per-api-importieren).

### Tageskurs von Hand ergänzen

Öffne im **Instrumentenkatalog** ein gespeichertes Instrument. Wähle unter **Kurse & Splits** die Aktion **Kurs eintragen**, gib das Kursdatum, optional die Uhrzeit, den Kurs und seine Währung ein. Prüfe danach in **Research** Datum und Währung. Falls das Depot in einer anderen Währung geführt wird, braucht es zum Kurstag einen passenden Wechselkurs. Für längere Reihen eignet sich der [CSV-Import](#kurse-aus-einer-anderen-anwendung-importieren).

### Bevorzugte Kursquelle

Unter **Kurse & Splits → Kursreihen für die Bewertung** siehst du die lokal gespeicherten Reihen eines Instruments. Für eine importierte Amazon-Notierung können dort der Handelsplatz `XNAS`, das Symbol `AMZN`, die Währung `USD` und das Anbietersymbol `AMZN.US` stehen. Das Eingabefeld unter **EODHD-Zuordnung** kann dabei leer bleiben.

Wähle die gewünschte Reihe und klicke auf **Kurswahl speichern**. Die Auswahl gilt für alle Depots der Instanz, auch für historische Bewertungen. Du kannst sie mit **Automatisch auswählen** und **Kurswahl speichern** zurücksetzen. Bestehende Kurse und Abrufpläne bleiben erhalten.

Stockify verwendet den jüngsten zum Stichtag nutzbaren Kurstag. Bei mehreren Kursen an diesem Tag haben manuelle Kurse Vorrang vor der gewählten Reihe. Ohne feste Auswahl bevorzugt die Depotbewertung bei gleichem Datum Kurse in der jeweiligen Depotwährung. Für den Vergleich zweier Stichtage muss dieselbe Reihe beide Kurse liefern.

## Splits und Wechselkurse

Im Tab **Kurse & Splits** zeigt die Liste je Katalogsplit Ex-Tag, Verhältnis und Quelle. „1 für 4“ bedeutet, dass aus vier bisherigen Anteilen ein neuer Anteil wird. Künftige Ex-Tage sind als geplant markiert. Über **Splits verwalten** öffnest du die Verwaltung mit dem gewählten Instrument. Depotbezogene Splitbuchungen bleiben im jeweiligen Depot.

- **Split.** Prüfe zuerst Instrument, Ex-Tag und vorhandene Ereignisse. Erfasse bei einem Split von 2 für 1 zwei neue Stücke je altem Stück. Für einen Reverse Split von 1 für 5 ist es ein neues Stück je fünf alten Stücken. Die [Depotberechnung](usage.md#aktiensplits-und-reverse-splits) berücksichtigt die Änderung automatisch.
- **Wechselkurs.** Gib an, wie viel eine Einheit der Ausgangswährung in der Zielwährung wert ist. Bei EUR als Basis und USD als Ziel entspricht der Wert 1,20 einem Kurs von 1,20 USD je EUR. Prüfe Datum und Richtung unter **Positionen** bei einer passenden Fremdwährungsposition. Der Abrechnungskurs einer schon gebuchten Transaktion bleibt erhalten.

## Datenabrufe

Unter **Einstellungen → Admin → Datenabrufe** siehst du die zuletzt gespeicherten Kurse und Berichtsperioden. Das Pfeilsymbol **Ansicht aktualisieren** lädt nur die Anzeige neu.

### Welche Quelle wird abgefragt?

**Direktbetrieb.** Hinterlege die [Anbieterzugänge in Core](configuration.md#direkte-anbieter-in-core). Für den manuellen Kursabruf braucht das Instrument ein EODHD-Symbol und die richtige Handelswährung. Mit dem Wolkensymbol unter **Lokaler Katalog** schaltest du den regelmäßigen Abruf über EODHD ein oder aus. Das entspricht **Kurse regelmäßig abrufen** unter **EODHD-Zuordnung**. Geplante Direktabrufe verbrauchen eigene Credits. Ein Kursabruf für ein Wertpapier umfasst auch die Split-Historie. Für Berichte wählst du den Anbieter und prüfst die Zuordnung zur Gesellschaft.

**Mit Market Data.** Bei [aktiver Verbindung](installation.md#core-mit-market-data-verbinden) ist **Market Data** für Einzelabrufe, Sammelabrufe und Berichtsvorschauen vorausgewählt. Core liest den gespeicherten Stand des Dienstes. Wenn Werte fehlen, kannst du neue Anbieterabfragen [in Market Data](../market-data/README.md#synchronisierungen-starten-und-prüfen) starten.

**SEC EDGAR direkt.** Wähle unter **Instrumente aktualisieren** die Datenart **Jahres- und Quartalsberichte · SEC EDGAR** und die Abrufquelle **SEC EDGAR direkt**. Im Instrumentenkatalog findest du die gleiche Wahl unter **Berichte → Abrufquelle**. Core benötigt eine Kontakt-E-Mail in `STOCKIFY_MARKET_SEC_CONTACT` und für die Aktie eine SEC-CIK oder eine US-ISIN mit Ticker. Die Vorschau verwendet die gespeicherte CIK. Fehlt diese, kann Stockify eine eindeutige CIK aus früheren SEC-Berichten übernehmen. Der Abruf verbraucht keine EODHD-Credits.

**EODHD direkt.** Wähle unter **Instrumente aktualisieren** zuerst die Datenart und dann die Abrufquelle **EODHD direkt**. Das funktioniert für Kurse mit Splits und für EODHD-Jahresberichte. Core verwendet seinen eigenen [API-Token und sein Kontingent](configuration.md#direkte-anbieter-in-core). Nur Instrumente mit gespeichertem EODHD-Symbol und Kurswährung sind dafür geeignet. Der Zeitplan bleibt bei Market Data. Bei einem Fehler wechselt Core niemals automatisch zum Direktabruf.

Im Instrumentenkatalog findest du dieselbe Wahl im Tab **Kurse & Splits**. Speichere Änderungen an der Zuordnung vor dem Abruf. Der Zeitplan darf ausgeschaltet sein. Das Ergebnis mit dem letzten gelieferten Kurstag steht direkt unter der Schaltfläche.

Der automatische Abgleich übernimmt auch manuell erfasste Splits. Für Kurse, Wechselkurse und Berichte aus der Quelle `MANUAL` verwende den [ZIP-Import mit Vorschau](../market-data/README.md#manueller-import-in-stockify). Löschungen werden nicht übertragen.

Öffne **Anbieterstatus und Kontingent**. Dort siehst du die verbleibenden EODHD-Einheiten, fällige Kurse und Split-Prüfungen sowie die letzten erfolgreichen Abrufe, Fehler und nächsten Startzeiten. Ein teilweise abgeschlossener Lauf kann etwa bedeuten, dass das Tageslimit nach einigen erfolgreichen Abrufen erreicht wurde. Der Abschnitt **Letzter Abgleich** zeigt separat den Stand der Übernahme in Core. Das Lesen des Status verbraucht keine Anbietereinheiten.

### Market Data

Der Tab **Market Data** unter **Datenabrufe** ist ohne Verbindung deaktiviert. Dein lokaler Instrumentenkatalog bleibt unabhängig. Eigene Instrumente und Korrekturen bleiben in Stockify. Eine Änderung der Auswahl entfernt keine Daten.

Klicke in der Spalte **Sync** auf die Wolke. Stockify lädt den Eintrag mit seiner Historie und aktualisiert ihn fortan zu den [geplanten Terminen](configuration.md#zeitpläne-in-core). Die Wolke mit Häkchen und der Filter **Automatisch** zeigen die gespeicherte Auswahl. Oben siehst du den nächsten Termin oder den Hinweis auf einen deaktivierten Zeitplan.

- **Auswahl hinzufügen** ergänzt die bisherige Auswahl um die markierten Einträge. Das Häkchen im Tabellenkopf gilt für alle Seiten des aktuellen Filters. **Aktives Depot auswählen** und **Offene Zuordnungen auswählen** markieren die aktuellen Treffer.
- **Alle hinzufügen** erfasst den gesamten Dienst einschließlich künftiger Instrumente, Wechselkurse und Währungen. Klicke bei Bedarf vorher auf **Auswahl leeren**.
- Klicke erneut auf die Wolke, um einen einzelnen Abgleich zu beenden. Bei einer Gesamtauswahl fragt Stockify vor dem Wechsel zu einer festen Liste der übrigen Einträge nach. **Alle stoppen** leert die automatische Auswahl.
- **Abrufen**, **Auswahl abrufen** und **Alle abrufen** starten einmalige Importe. Die Datenart gilt nur für diese Abrufe. Du kannst zum Beispiel nur Splits, Finanzberichte oder Wechselkurse nachladen. **Alle abrufen** gilt für den gesamten Dienst, auch bei aktiver Suche. Bei einem Fehler kannst du den Abruf wiederholen.

### Dienst verwalten

Mit einem [separaten Admin-Schlüssel](configuration.md#market-data) siehst du **Dienst verwalten**. Änderungen gelten für alle an diesen Dienst angeschlossenen Instanzen.

- **Instrumente** zeigt den gesamten Bestand. Suche nach Name, Unternehmen, ISIN, WKN oder Symbol und grenze die Treffer nach Typ ein. Über den Namen oder den Stift öffnest du die Stammdaten. Typ und Kennung bleiben nach dem Anlegen fest.
- **Letzter Kurs** zeigt den jüngsten gespeicherten Schlusskurs mit Handelstag, Währung und Handelsplatz. Dieser kann von einer anderen Notierung stammen als das angezeigte Symbol. Zeige mit der Maus auf den Kurs oder fokussiere ihn per Tastatur, um die Quelle und den Speicherzeitpunkt zu sehen. **Letzter Abruf** zeigt den letzten erfolgreichen EODHD-Kursabruf für dieses Instrument, auch wenn sich der Kurs dabei nicht geändert hat.
- Über die **Kreispfeile** startest du einen Kursabruf für genau eine aktive EODHD-Kursquelle. Bei mehreren Quellen wähle den gewünschten Handelsplatz und bestätige mit **Auftrag starten**. Der Abruf kann EODHD-Credits des Dienstes verbrauchen. Die Bestätigung enthält einen Link zu **Sync-Jobs**. Nach Abschluss kannst du die Anzeige aktualisieren und die Daten wie gewohnt in Stockify übernehmen.
- **Neues Instrument** öffnet einen leeren Dialog. Nach dem Anlegen wechselst du direkt zu **Notierungen & Feeds**. Ergänze eine Notierung mit Handelsplatz und Währung und füge bei Bedarf einen EODHD-Feed mit Abrufintervall hinzu. Ohne Notierung oder Berichtswährung bleibt das Instrument sichtbar, kann aber noch nicht übernommen werden.
- **Unternehmen** zeigt Land und Branche in eigenen Spalten. Du kannst nach Ländernamen oder Ländercode suchen. Ein Klick auf den Firmennamen öffnet die Stammdaten mit SEC-CIK und Website. Über die Anzahl unter dem Namen gelangst du zu den zugeordneten Instrumenten. Neue Gesellschaften kannst du im Instrument unter **Stammdaten** zuordnen.
- **Sync-Jobs** zeigt die letzten Aufträge. Über **Neuer Auftrag** startest du einen Anbieterabruf. Das kann Anbieterkontingent verbrauchen. Übernimm die Ergebnisse anschließend mit einem manuellen oder geplanten Abgleich.

Über **Entfernen** im Bearbeitungsdialog kannst du unbenutzte Einträge nach Bestätigung löschen. Bei Instrumenten kannst du die Notierungen und Feeds einschließen. Bei vorhandener Historie kannst du stattdessen den Feed pausieren.

### Lokaler Katalog

Im Tab **Lokaler Katalog** kannst du bereits angelegte Instrumente aktualisieren. Die Wolke zeigt dieselbe Auswahl wie im Tab **Market Data**. Bei einer durchgestrichenen Wolke fehlt eine passende Datenquelle. Im Direktbetrieb verwaltest du hier die regelmäßigen EODHD-Abrufe.

- **Abrufen** in einer Zeile startet den gewählten Abruf für dieses Instrument. Beim Kursabruf prüft Stockify auch die Splits. Andere gesetzte Häkchen spielen dabei keine Rolle. Market Data liefert für Wertpapiere die EODHD-Kursreihen der ISIN aus den letzten 365 Tagen. Core speichert eindeutig unterscheidbare Reihen getrennt. Bei Coins sucht Stockify nach dem Kürzel. Ist etwa nur BTC in USD verfügbar, ergänzt der Abruf die USD-Reihe und behält bisherige EUR-Kurse und die bevorzugte Notierung bei. Bei mehrdeutigen Notierungen hilft der Katalogabgleich.
- Ohne Auswahl startet **Alle abrufen** den Abruf für alle geeigneten lokalen Instrumente. Mit aktivem Filter berücksichtigt **Alle im Filter abrufen** nur die sichtbaren Treffer. Mit den Häkchen kannst du einzelne Instrumente auswählen. Liegen einzelne davon außerhalb des Filters, kannst du nur die sichtbare Auswahl abrufen. Der Fortschrittsbalken zählt die bearbeiteten Instrumente.

**Keine Änderung** bedeutet, dass keine neuen Werte gespeichert wurden. Prüfe den letzten gelieferten Kurstag. Auch ein älterer Kurs kann der jüngste Stand der Quelle sein. **Keine passenden Daten in Market Data** bedeutet, dass für die Datenart und den abgefragten Zeitraum keine passenden Anbieterwerte vorliegen. Vorhandene Werte bleiben erhalten. Nach Abschluss aktualisiert sich die Tabelle automatisch.

Unter **Letzte Abrufe** stehen die zehn jüngsten Instrumentenabrufe. Unterbrochene Läufe werden nach einem Neustart automatisch fortgesetzt. Im Direktbetrieb zeigt die Seite das verbleibende [EODHD-Kontingent](../core/README.md#eodhd-kontingent).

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

1. Wähle **Einstellungen → Admin → Import & Export → Marktdaten importieren** und lade eine CSV oder ein ZIP hoch. Stockify erkennt einzelne CSVs anhand ihrer Spalten.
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

## Betrieb prüfen

Verwende im Installationsordner dieselben Compose-Dateien und Profile wie beim Start. Für den lokalen Build kannst du [COMPOSE_FILE setzen](configuration.md#startart-und-ports) oder bei jedem Aufruf die beiden `-f`-Optionen ergänzen.

```sh
docker compose ps -a
curl -fsS http://127.0.0.1:3000/backend/q/health/ready
docker compose logs --tail=100 web core db
```

Der Aufruf über Web prüft den Weg bis zu Core und seiner Datenbank. Bei Erfolg steht im Ergebnis `UP`. Bei aktiviertem Profil ist ein erfolgreich beendeter Container `market-data-init` mit Exit-Code 0 normal.

| Was du prüfen willst | Adresse bei Standardports | Benötigter Zugang |
| --- | --- | --- |
| Erreichbarkeit von Market Data | `http://127.0.0.1:8081/health` | Keiner |
| [Core-Metriken](../core/README.md#betriebsmetriken) | `http://127.0.0.1:3000/backend/api/v1/admin/metrics` | Admin-Sitzung oder persönlicher Admin-Schlüssel |
| [Marktdatenstand und fällige Aufträge](../market-data/README.md#status-und-prometheus) | `http://127.0.0.1:8081/api/status` | Market-Data-Leseschlüssel |
| [Market-Data-Metriken und Build](../market-data/README.md#status-und-prometheus) | `http://127.0.0.1:8081/api/metrics` | Market-Data-Leseschlüssel |

Ein erreichbarer Dienst kann veraltete Kurse liefern. Vergleiche unter **Datenabrufe** den letzten erfolgreichen Anbieterabruf, den importierten Datenstand und den letzten Kurstag. Bei Abweichungen hilft die [Fehlersuche für Marktdaten](troubleshooting.md#marktdaten).

Plane regelmäßige [Sicherungen mit Wiederherstellungsprobe](backup.md) für jede verwendete Datenbank ein. Prüfe vor [Updates](installation.md#updates), welche Version und Konfiguration zum gesicherten Stand gehören.
