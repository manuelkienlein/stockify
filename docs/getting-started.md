# Das erste Depot

[Dokumentation](README.md) · [Bedienung](usage.md) · [Hilfe bei Problemen](troubleshooting.md)

Öffne die Adresse deiner Installation, lokal meist [localhost:3000](http://localhost:3000). Wenn Stockify noch nicht läuft, folge zuerst dem [Schnellstart](../README.md#lokal-ausprobieren).

## Anmelden und Depot auswählen

1. Melde dich mit deinem Konto an oder wähle **Konto erstellen**. Bei der Registrierung brauchst du eine E-Mail-Adresse und ein Passwort mit 12 bis 128 Zeichen. Wer sich zuerst registriert, verwaltet auch die Installation.
2. Öffne unten links **Einstellungen → Konto & Sicherheit**. Auf kleinen Bildschirmen öffnest du zuerst das Menü oben links.
3. Unter **Depot & Währung** siehst du das aktive Depot. Dein erstes Depot wird in EUR geführt. Für die Beispiele wähle **Neues Depot**, gib als Namen `Demo` und als Währung `EUR` an und klicke auf **Anlegen und auswählen**. Die Depotwährung lässt sich später nicht ändern.
4. Über **Zum Arbeitsbereich** gelangst du zurück. Prüfe vor dem Import den Depotnamen oben in der Übersicht.

**Nur ansehen?** Öffne im leeren Depot **Beispiel ohne Buchung ansehen**. Das verändert keine Daten. Wenn du selbst etwas buchen möchtest, wähle einen der beiden folgenden Wege. Die Ergebnisse setzen jeweils ein leeres EUR-Depot voraus.

## Eine Einzahlung erfassen

Dieser Weg funktioniert auch bei einem völlig leeren Wertpapierkatalog.

1. Wähle **Übersicht → Neue Transaktion**.
2. Stelle den **Buchungstyp** auf **Einzahlung**. Verwende das heutige Datum, die Abrechnungswährung EUR und den Betrag `100`.
3. Prüfe den angezeigten Geldfluss und wähle **Buchung speichern**.

Unter **Transaktionen** steht jetzt eine Einzahlung. Das Verrechnungskonto zeigt **100,00 €**. Die Einzahlung erhöht dein Guthaben und zählt als eingezahltes Kapital. Sie bringt noch keinen Gewinn.

## Beispieldepot mit drei Buchungen

Die [Beispiel-CSV](../web/public/demo-transaktionen.csv) enthält eine Einzahlung, einen Aktienkauf und eine Dividende. Du kannst sie im leeren Depot unter **Beispiel ohne Buchung ansehen → Beispiel-CSV** herunterladen. Die Buchungen sind synthetisch und auf den 27. und 30. November 2026 datiert.

### Apple im Katalog prüfen

Öffne **Research**, entferne bei Bedarf den Filter **Im Portfolio** und suche nach der ISIN `US0378331005`. Ist Apple schon vorhanden, gehe direkt zum Import. Andernfalls kann ein Admin unter **Einstellungen → Admin → Instrumentenkatalog → Instrument anlegen** die folgenden Werte eintragen und **Stammdaten speichern** wählen.

| Feld | Wert |
| --- | --- |
| Katalog-ID | `apple` oder eine andere freie ID |
| Name und Instrumententyp | Apple Inc., Aktie |
| Symbol | `AAPL` |
| ISIN | `US0378331005` |
| Instrumentenwährung | USD |

Das Wertpapier wird hier in USD geführt. Die Beispielbuchungen sind bereits in EUR abgerechnet. Für den Import brauchst du keinen Kursanbieter. Der Katalogeintrag ist für alle Konten sichtbar.

### Datei prüfen und buchen

Die Vorschau zeigt derzeit auch bei einem eigenen Depot die feste Beschriftung **Trade-Republic-Depot**. Gebucht wird in das aktive Depot. Prüfe deshalb vor dem Öffnen des Dialogs in der Übersicht, dass du **Demo** ausgewählt hast.

1. Öffne **Transaktionen → CSV importieren** und wähle die Datei aus.
2. In der Vorschau sollten unter **Neu** drei Buchungen stehen. Falls nur die Einzahlung erscheint und die Zeilen 3 und 4 beanstandet werden, brich ab. Ergänze zuerst die ISIN im Katalog und öffne die Datei erneut.
3. Wähle **3 Buchungen importieren**. Mit **Abbrechen** kannst du stattdessen die Vorschau ohne Buchung verlassen.

| Vorgang | Geldfluss | Verrechnungskonto |
| --- | ---: | ---: |
| Einzahlung | +1.250,00 € | 1.250,00 € |
| Kauf von 2 Aktien zu je 209,25 € plus 1,00 € Gebühr | −419,50 € | 830,50 € |
| Dividende | +0,46 € | **830,96 €** |

Unter **Positionen** stehen zwei Apple-Aktien. Die **830,96 €** sind das verbleibende Guthaben. Für den gesamten Depotwert kommt noch der Wert der Aktien dazu. Für eine durchgehende [Performancekurve](usage.md#depotdaten-und-bewertungen) brauchst du historische Marktkurse und bei USD-Kursen passende Wechselkurse.

## Mit eigenen Daten weiterarbeiten

Wechsle unter **Einstellungen → Konto & Sicherheit → Depot & Währung → Aktives Depot** zurück zu deinem eigenen Depot und wähle **Speichern**. Prüfe die Währung, bevor du den [Trade-Republic-Export importierst](usage.md#trade-republic-regelmäßig-importieren). Vergleiche anschließend Stückzahlen, letzte Buchung und Kontosaldo mit deiner Abrechnung.

Fehlende Wertpapiere kann die Verwaltung [zuordnen](administration.md#offene-zuordnungen). Fehlt nur der Kursverlauf, lassen sich [Tageskurse per CSV ergänzen](administration.md#kurse-aus-einer-anderen-anwendung-importieren).
