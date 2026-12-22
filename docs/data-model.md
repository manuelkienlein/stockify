# Datenmodell von Stockify

[Dokumentation](README.md) · [Architektur](architecture.md) · [Core-Tabellen](../core/README.md#tabellen-und-sichten) · [Datenmodell von Market Data](../market-data/docs/schema.md)

Du kaufst drei Apple-Aktien. In Stockify beantwortet jede Ebene eine eigene Frage.

- **Instrument** – Was hast du gekauft? Die Apple-Aktie.
- **Listing** – Wo und in welcher Währung wird sie gehandelt? Zum Beispiel an der Nasdaq in US-Dollar.
- **Feed** – Woher stammen die Kurse dieser Notierung? Zum Beispiel aus der täglichen Kursreihe von EODHD.

Diese Trennung hat einen praktischen Vorteil. Du kannst dieselbe Aktie in mehreren Depots halten, ihre Kurse an verschiedenen Börsen vergleichen und eine andere [Kursquelle wählen](administration.md#bevorzugte-kursquelle). Deine ursprünglichen Käufe bleiben dabei unverändert.

[Begriffe](#von-der-firma-zum-tageskurs) · [Kennungen](#welche-kennung-brauche-ich) · [Tabellen](#wie-hängen-die-tabellen-zusammen) · [Depot und Bewertung](#was-gehört-zu-meinem-depot) · [Berichte und Wechselkurse](#wem-gehören-berichte-und-wechselkurse) · [Abgleich mit Market Data](#wie-gelangen-die-daten-nach-core)

## Von der Firma zum Tageskurs

Der Apple-Eintrag in den [Startdaten von Market Data](../market-data/init/instruments.csv) beschreibt mehrere zusammengehörige Objekte. Die Kurswerte in den folgenden Beispielen sind erfunden.

| Begriff | Frage | Beispiel |
| --- | --- | --- |
| **Organisation** oder **Emittent** | Wer hat das Wertpapier ausgegeben? | Apple Inc. mit der US-Unternehmenskennung `0000320193` |
| **Instrument** | Welches Wertpapier oder welcher Coin ist gemeint? | Aktie mit der ISIN `US0378331005` |
| **Listing** oder **Notierung** | Wo, unter welchem Kürzel und in welcher Währung wird genau dieses Instrument gehandelt? | Börsenplatz `XNAS`, Symbol `AAPL`, Währung `USD` |
| **Handelsplatz** oder **Exchange** | An welchem Markt wird gehandelt? | Der Code `XNAS` steht für die Nasdaq. Viele verschiedene Aktien werden dort gehandelt. |
| **Anbieter** oder **Provider** | Wer liefert Daten? | `EODHD` liefert Daten für viele verschiedene Wertpapiere. |
| **Feed** oder **Kursreihe** | Über welche Quelle erhalten wir laufend Kurse für dieses Listing? | EODHD führt die Reihe unter `AAPL.US`. |
| **Tageskurs** | Welchen Wert meldet diese Reihe für einen Handelstag? | Schlusskurs von 200,00 USD am 3. Januar 2025 |

Das Beispiel ergänzt die Startdaten um eine zweite Notierung aus dem [Integrationstest](../market-data/cmd/market-data/read_api_test.go) und einen manuell erfassten Kurs. Beide Kurse in USD gehören zum selben Listing. Jeder hat seine eigene Herkunft.

```mermaid
flowchart TD
    org["Apple Inc."] --> stock["Aktie · US0378331005"]
    stock --> us["XNAS · AAPL · USD"]
    stock --> eu["XETR · APC · EUR"]
    us --> api["Feed · EODHD · AAPL.US"]
    us --> manual["Feed · MANUAL"]
    api --> a["3. Januar · 200 USD"]
    manual --> b["3. Januar · 201 USD"]
    eu --> euapi["Feed · EODHD · APC.XETRA"]
```

Im Beispiel gibt es **eine Aktie, zwei Listings und drei Feeds**. Ein Kauf von drei Stück ergibt in deinem Depot eine Position mit drei Stück. Eine weitere Kursreihe erhöht den Bestand nicht.

### Was muss ich neu anlegen?

| Was sich ändert | Was sich im Modell ändert |
| --- | --- |
| Dieselbe Firma hat eine weitere Aktiengattung mit eigener ISIN. | Ein weiteres Instrument gehört zur selben Organisation. |
| Dieselbe Aktie wird an einer weiteren Börse oder in einer anderen Währung gehandelt. | Ein weiteres Listing gehört zum selben Instrument. |
| Du ergänzt für dieselbe Notierung eine zweite Kursquelle. | Ein weiterer Feed gehört zum selben Listing. |
| Die Quelle meldet den Kurs des nächsten Handelstags. | Ein weiterer Tageskurs gehört zum selben Feed. |
| Die Quelle korrigiert ihren Kurs für denselben Tag. | Die vorhandene Beobachtung kann aktualisiert werden. Die [Regeln für Korrekturen](#wie-gelangen-die-daten-nach-core) hängen vom Importweg ab. |
| Du kaufst dieselbe Aktie noch einmal. | Eine neue Buchung im Depot eröffnet ein weiteres Kauflos. Der gemeinsame Katalog bleibt gleich. |

## Welche Kennung brauche ich?

- Die **ISIN** ist die zwölfstellige Kennung eines Wertpapiers. Sie kann an mehreren Handelsplätzen dieselbe sein. Für ein natives Kryptoasset ohne ISIN verwendet Market Data den **Asset-Code**, etwa `BTC`.
- Die **CIK** (`secCik`, Central Index Key) ordnet eine Organisation den Daten der US-Börsenaufsicht SEC zu. Mehrere Aktiengattungen können sich die CIK teilen. Führende Nullen gehören zur zehnstelligen Darstellung.
- Der **MIC** (Market Identifier Code) bezeichnet den Handelsplatz, etwa `XNAS`. Das **Symbol** oder der **Ticker** ist das dort verwendete Kürzel. Ein Ticker allein kann mehrdeutig sein.
- Das **Anbietersymbol** (`providerSymbol`) ist das Kürzel, unter dem der Datenanbieter die Reihe kennt. Das Suffix `.US` in `AAPL.US` ist kein MIC. Beim Bitcoin-Beispiel sind der Coin `BTC`, die Notierung `XOFF / BTC / USD` und das Anbietersymbol `BTC-USD.CC` drei verschiedene Angaben.
- Eine **ID** wie `instrumentId`, `listingId` oder `feedId` stellt eine Beziehung innerhalb eines Dienstes her. Bei der Suche in einem anderen Dienst beginne mit der ISIN oder dem Asset-Code. Eine gleichlautende lokale ID hat dort keine verlässliche Bedeutung.

## Wie hängen die Tabellen zusammen?

Die Tabelle liest sich von links nach rechts. `0..n` bedeutet „kein, ein oder mehrere Einträge“. Zum Beispiel kann ein Feed noch leer sein. Umgekehrt gehört jeder Tageskurs zu genau einem Feed.

| Ausgangspunkt | Anzahl und Ziel | Beziehung in Core |
| --- | --- | --- |
| Organisation | 0..n Instrumente | `instrument.issuer_id` ist optional. Ein Instrument hat höchstens einen Emittenten. |
| Instrument | 0..n Listings | `market_listing.instrument_id` verbindet das Wertpapier mit Handelsplatz, Symbol und Währung. Die Kombination dieser vier Angaben ist eindeutig. |
| Listing | 0..n Feeds | `market_price_feed` verbindet `listing_id` und `source_id`. Jedes Paar kommt höchstens einmal vor. |
| Anbieter | 0..n Datenquellen | `data_source` verbindet `provider_id` mit einem optionalen externen Schlüssel. Die Sicht `source_catalog` bildet daraus etwa `EODHD.AAPL.US`. |
| Datenquelle | 0..n Feeds | Dieselbe Quelle kann mehrere Listings versorgen. Erst mit dem Listing steht fest, um welche Kursreihe es geht. |
| Feed | 0..n Tageskurse | `market_price` hat je `feed_id` und `quote_date` höchstens eine Zeile. |
| Instrument | 0..1 bevorzugter Feed | `instrument_price_preference` gilt für alle Depots der Installation. |
| Instrument | 0..n Splits | `corporate_action` speichert ein Verhältnis je Instrument und Ex-Tag. Es gilt für alle Listings. |

Ein **Fremdschlüssel** verweist auf eine Zeile in einer anderen Tabelle. So führt `market_price.feed_id` zu `market_price_feed.id`. Über dessen `listing_id` findest du die Währung des Kurses. Core führt auch ein Symbol und eine Währung am Instrument. Für einen konkreten Börsenkurs zählt die Währung des Listings.

### Beispielabfrage für Core

Diese Abfrage zeigt in der Datenbank `stockify` alle Notierungen und Quellen der Beispielaktie. Die äußeren Verknüpfungen (`LEFT JOIN`) erhalten auch Instrumente ohne Listing und Feeds ohne Kurs. Für ein anderes Wertpapier ersetze die ISIN.

```sql
SELECT i.isin, e.code AS handelsplatz, l.symbol, c.code AS waehrung,
       f.id AS feed_id, s.source, max(p.quote_date) AS letzter_kurstag
FROM instrument i
LEFT JOIN market_listing l ON l.instrument_id = i.id
LEFT JOIN exchange e ON e.id = l.exchange_id
LEFT JOIN currency c ON c.id = l.currency_id
LEFT JOIN market_price_feed f ON f.listing_id = l.id
LEFT JOIN source_catalog s ON s.id = f.source_id
LEFT JOIN market_price p ON p.feed_id = f.id
WHERE i.isin = 'US0378331005'
GROUP BY i.isin, e.code, l.symbol, c.code, f.id, s.source
ORDER BY e.code, l.symbol, f.id;
```

Keine Zeile bedeutet, dass Core die ISIN noch nicht kennt. Eine Zeile mit leerem `letzter_kurstag` zeigt, bis zu welcher Stufe die Zuordnung reicht. Die [Abfrage für Market Data](../market-data/docs/schema.md#vom-instrument-zum-letzten-kurs) verwendet eigene Tabellennamen.

## Was gehört zu meinem Depot?

Alle Konten einer Installation nutzen denselben Katalog. **Buchungen und Watchlist gehören jeweils einem Depot.** Damit können viele Depots dasselbe Instrument enthalten und jedes Depot viele Instrumente. In der Datenbank entstehen diese Beziehungen über die einzelnen Buchungen und Watchlist-Einträge.

```mermaid
flowchart TD
    user["Benutzerkonto"] -->|"besitzt ein oder mehrere"| book["Depot"]
    book -->|"0..n"| entry["Buchung"]
    book -->|"0..n"| watch["Watchlist-Eintrag"]
    entry -->|"0 oder 1"| instrument["Gemeinsames Instrument"]
    watch -->|"genau 1"| instrument
    entry -->|"Stückzahl und Kosten"| position["Berechnete Position"]
    instrument -->|"Splits und Kurse"| position
```

- **Konto und Depot.** `portfolio.owner_id` bestimmt, wem das Depot gehört. `"user".portfolio_id` merkt sich, welches eigene Depot aktuell ausgewählt ist. Jedes Depot hat eine Basiswährung.
- **Buchung.** `ledger_entry` enthält den tatsächlichen Vorgang. Ein Kauf verweist über `instrument_id` auf das Instrument, eine Einzahlung kommt ohne Instrument aus. Der beim Kauf gezahlte Preis bleibt Teil der Buchung.
- **Watchlist.** `watchlist_entry` enthält pro Depot und Instrument höchstens einen Eintrag. Beobachten ist auch ohne Bestand möglich. Das Entfernen aus der Watchlist lässt die Buchungen unberührt.
- **Position.** Die [PortfolioEngine](../core/src/main/java/de/stockify/portfolio/PortfolioEngine.java) wertet wirksame Buchungen und Splits bis zum Stichtag aus. Sie berechnet, wie viele Stücke noch offen sind und was sie gekostet haben. Bei Verkäufen verbraucht sie die ältesten offenen Stücke zuerst ([FIFO mit Zahlenbeispiel](usage.md#wie-fifo-den-verkaufsgewinn-bestimmt)).

### Vom Kauf zum Marktwert

Angenommen, Core hat aus dem Beispiel nur den EODHD-Kurs für die USD-Notierung übernommen. Für die Rechnung lassen wir Gebühren und Steuern weg.

1. Du zahlst für drei Stück je 180 USD. Der Broker rechnet mit 0,90 EUR je USD ab. Im EUR-Depot beträgt der Einstand 486 EUR.
2. Am Bewertungstag wählt Core einen Schlusskurs von 200 USD. Mit dem dann geltenden Umrechnungskurs von 0,92 EUR je USD ist die Position **3 × 200 × 0,92 = 552 EUR** wert. Der historische Einstand bleibt 486 EUR.
3. Am folgenden Tag tritt ein Split im Verhältnis 2 zu 1 in Kraft. Aus drei Stücken werden sechs. Bei einem Kurs von 100 USD und unverändertem Wechselkurs sind sie weiterhin 552 EUR wert. Der gesamte Einstand verteilt sich jetzt auf sechs Stücke.

Für die Bewertung ermittelt [portfolio_prices](../core/src/main/resources/db/migration/V1__init.sql) den jüngsten verwendbaren Kurs bis zum Stichtag. Fehlt bei einem Fremdwährungskurs die Umrechnung, kann eine andere Reihe zum Zug kommen. Am selben Tag berücksichtigt Core die [Kurspräferenz](administration.md#bevorzugte-kursquelle) und die Depotwährung. [portfolio_splits](../core/src/main/resources/db/migration/V1__init.sql) berücksichtigt eine vorhandene Splitbuchung am Ex-Tag, damit sich die Stückzahl nur einmal ändert.

## Wem gehören Berichte und Wechselkurse?

**Unternehmensberichte.** Eine Firma hat einen Gesamtumsatz. Der Gewinn pro Aktie kann je Aktiengattung abweichen. Core kann daher für eine Berichtsperiode gemeinsame Unternehmenszahlen und gesonderte Werte je Instrument speichern.

| Ebene in Core | Beispiel |
| --- | --- |
| `report_period` | Geschäftsjahr, Jahres- oder Quartalsperiode und Enddatum eines Unternehmens. Fehlt die Zuordnung, gehört die Periode vorläufig zum Instrument. |
| `report_series` | Eine Periode kann mehrere Reihen nach Quelle, Berichtswährung und gegebenenfalls Instrument haben. |
| `report_revision` | Jede Reihe kann mehrere nummerierte Fassungen haben. Veröffentlichungsdatum und Zeitpunkt der Erfassung bleiben unterscheidbar. |
| `company_figures` und `share_figures` | Die Werte einer Fassung enthalten beispielsweise Umsatz auf Unternehmensebene oder Gewinn je Aktie auf Instrumentebene. |

[Berichte in Core](../core/README.md#berichte-schreiben-und-lesen) erklärt, wie Korrekturen und frühere Fassungen gelesen werden.

**Wechselkurse (FX).** Ein Kurs in `fx_rate` gehört zu zwei Währungen, einem Tag und einer Quelle. Derselbe Wechselkurs kann viele Positionen bewerten. Der Abrechnungskurs der einzelnen [Fremdwährungsbuchung](usage.md#fremdwährungen) bleibt davon unabhängig.

## Wie gelangen die Daten nach Core?

Market Data und Core haben jeweils eine eigene Datenbank. Es gibt keine Fremdschlüssel über die Dienstgrenze hinweg. Core liest Marktdaten über HTTP und verknüpft sie mit dem lokalen Katalog. Private Buchungen bleiben in Core.

| Market Data | Übergabe an Core | Speicherung in Core |
| --- | --- | --- |
| `organization` | Name und gegebenenfalls CIK | `organization` und `organization_identifier` |
| `instrument` | ISIN oder bei nativen Coins das Kürzel im Feld `symbol` des ZIPs | `instrument` mit lokaler ID |
| `listing` | Handelsplatz, Symbol und Währung der Kurszeile | `market_listing` mit Verweisen auf `exchange` und `currency` |
| `price_feed` | Anbieter und Anbietersymbol, im ZIP z. B. `EODHD.AAPL.US` | `data_source` und `market_price_feed` |
| `daily_price` | Handelstag, Kurswerte und gegebenenfalls Stand des Rohkurses | `market_price` |
| `corporate_action` | ISIN, Ex-Tag, Verhältnis und Quelle | `corporate_action` |
| `financial_report` | Instrument, Periode, Quelle, Währung und Kennzahlen | Periode, Reihen und Revisionen |
| `exchange_rate` | Währungspaar, Richtung, Tag, Quelle und Kurs | `fx_rate` |

In `market_data_subscription` hält Core pro Dienstadresse die Auswahl für automatische Abrufe und deren letzten erfolgreichen Datenstand. `market_data_pull` enthält den laufenden Auftrag samt Auswahl und den separaten Stand des Gesamtabgleichs. Diese Trennung verhindert, dass ein Teilabruf beim späteren Gesamtimport Daten überspringt.

Beim **Katalogabgleich** liest Core ein [gemeinsames ZIP](../market-data/README.md#manueller-import-in-stockify). Ein Instrument kann schon vor dem ersten Kurs ankommen. Die Kurszeilen liefern dann die konkreten Notierungen. [MarketIdentity](../core/src/main/java/de/stockify/exchange/MarketIdentity.java) ordnet die Instrumente zu, [PriceMerge](../core/src/main/java/de/stockify/exchange/PriceMerge.java) verknüpft Listings, Feeds und Kurse. Beim ZIP-Import ersetzt eine Kurskorrektur den vorhandenen Wert, wenn beide Zeilen einen Stand des Rohkurses haben und der eingehende Stand neuer ist.

Der **automatische Abgleich** übernimmt keine Löschungen und überspringt manuelle Kurse, Wechselkurse und Berichte. Manuelle Splits für Wertpapiere werden berücksichtigt. Beim **Einzelabruf** liest Core über die JSON-API gezielt Daten für ein Instrument. Die [Abrufregeln in Core](../core/README.md#abruf-über-market-data) beschreiben die Filter und die Sonderfälle für Coins.

Wer eine fehlende Kursreihe sucht, kann den Weg [von der ISIN bis zur Antwort von Market Data](../market-data/docs/trace-a-price.md) Schritt für Schritt nachverfolgen.
