# Datenmodell von Market Data

[Market Data](../README.md) · [Begriffe und Depotmodell](../../docs/data-model.md) · [Kurs per API verfolgen](trace-a-price.md) · [SQL-Migrationen](../internal/postgres/migrations/)

Market Data speichert drei Arten von Informationen in PostgreSQL. Der **Katalog** beschreibt, welche Instrumente und Quellen bekannt sind. Die **Beobachtungen** enthalten Kurse, Splits, Berichte und Wechselkurse. Die **Betriebsdaten** halten fest, wann der Dienst etwas geprüft hat und welche Arbeit noch aussteht.

| Frage | Einstieg |
| --- | --- |
| Welcher Kurs gehört zu welchem Instrument? | [Beziehungen im Katalog](#beziehungen-im-katalog) und [SQL-Abfrage](#vom-instrument-zum-letzten-kurs) |
| Wieso hat sich ein alter Kurs geändert? | [Rohkurs und Splitbereinigung](#rohkurs-und-splitbereinigung) und [Änderungszeitpunkte](#welcher-zeitpunkt-zählt) |
| Wieso gibt es Kurse, aber keine Bilanzen? | [Unternehmen und Berichte](#unternehmen-und-berichte) |
| Was ist bei der letzten Synchronisierung passiert? | [Auftrag und Einzelabruf](#auftrag-und-einzelabruf) und [Fehlersuche](trace-a-price.md#wenn-ein-kurs-fehlt) |

## Beziehungen im Katalog

Das Diagramm verwendet die Tabellennamen aus [001_initial.sql](../internal/postgres/migrations/001_initial.sql). Ein Doppelstrich bedeutet „genau eins“, ein Kreis „optional“ und das verzweigte Ende „viele“. So kann ein Instrument beliebig viele Listings haben, auch gar keines. Jedes Listing verweist auf genau ein Instrument.

```mermaid
erDiagram
    organization |o--o{ instrument : "gibt aus"
    instrument ||--o{ listing : "hat Notierungen"
    currency ||--o{ listing : "ist Handelswährung"
    listing ||--o{ price_feed : "hat Kursquellen"
    price_feed ||--o{ daily_price : "liefert Kurse"
    instrument ||--o{ corporate_action : "hat Splits"
    instrument ||--o{ financial_report : "hat Berichte"
    currency ||--o{ financial_report : "ist Berichtswährung"
```

### Welche Kombination ist eindeutig?

Die numerischen IDs gelten innerhalb der Market-Data-Datenbank. Für Importe und Abfragen sind folgende fachliche Kennungen entscheidend.

| Tabelle | Eindeutige Zuordnung | Konsequenz für die Praxis |
| --- | --- | --- |
| `organization` | Name und, sofern gesetzt, auch die zehnstellige `sec_cik` jeweils eindeutig | Mehrere Instrumente können auf dieselbe Organisation verweisen. |
| `instrument` | Genau eine der Angaben `isin` oder `asset_code` | Der interne Schlüssel `instrument_key(...)` liefert etwa `US0378331005` oder `crypto:BTC`. Die API erwartet für den Coin `assetCode=BTC`. |
| `currency` | Dreistelliger `code` | Listings, Berichte und beide Seiten eines Wechselkurses verweisen auf diesen Code. |
| `listing` | `instrument_id`, `exchange_mic`, `symbol`, `currency` zusammen | Ein weiterer Handelsplatz oder eine andere Handelswährung führt zu einer eigenen Notierung. |
| `price_feed` | `provider` und `provider_symbol` zusammen, über alle Listings hinweg | Auch eine deaktivierte Reihe belegt ihr Anbietersymbol. Pro Listing und Anbieter ist höchstens eine Reihe aktiv. |
| `daily_price` | `feed_id` und `trading_date` | Zwei Quellen können am selben Tag zwei verschiedene Schlusskurse für dasselbe Listing melden. |

Der **Instrumenttyp** `kind` unterscheidet Aktien (`STOCK`), Fonds (`FUND`, `ETF`, `BOND_ETF`), Rohstoffprodukte (`ETC`) und Kryptoassets (`CRYPTO`). Die [Validierung](../internal/market/catalog.go) erlaubt Fondsdaten wie Vergleichsindex, Kostenquote oder Ausschüttungsart nur für die drei Fondstypen. Ein nativer Coin verwendet einen Asset-Code und hat keinen Emittenten. Ein Produkt mit ISIN lässt sich über diese ISIN identifizieren.

Ein **Instrument** kann zusätzlich eine eindeutige `wkn` und einen frei wählbaren `ticker` haben. Die WKN bleibt als Text mit führenden Nullen gespeichert und erfordert eine ISIN. Für den Ticker sind Mehrfachtreffer erlaubt. Der Dienst leitet daraus keine Anbieterzuordnung ab.

Am **Listing** stehen die Handelswährung und das Symbol am konkreten Handelsplatz. So kann Apple im Instrument `AAPL` als Ticker haben und an einem anderen Platz als `APC` notieren. Beim Export für Core braucht die Instrumentzeile auch ein Symbol und eine Währung. Dafür wählt der Dienst eine repräsentative Notierung, bevorzugt eine mit aktiver EODHD-Zuordnung. Die einzelnen Kurse behalten ihre tatsächliche Notierung. Die [Exportregeln](../README.md#manueller-import-in-stockify) beschreiben auch Aktien ohne Listing.

### Manuelle Kurse und Abrufintervalle

| Einstellung | Was passiert? |
| --- | --- |
| `provider=MANUAL` | Ein [CSV-Import](../README.md#dateiformate-und-korrekturen) legt für das Listing eine eigene manuelle Kursreihe an oder aktualisiert sie. Die Datenbank verwendet intern die Listing-ID als Schlüssel. Die JSON-API lässt `providerSymbol` dafür weg. |
| `provider=EODHD` mit `interval=MANUAL` | Diese Anbieterreihe ist aktiv. Nur ein gezielter Abruf mit Anbietersymbol lädt neue Werte. |
| `provider=EODHD` mit `interval=DISABLED` | In der Datenbank ist `enabled=false`. Auch ein gezielter Abruf überspringt die Quelle. Bereits gespeicherte Kurse bleiben lesbar. |

Ein **manuell gestarteter Sammelabruf** ist noch einmal etwas anderes. Er überspringt die Fälligkeitsprüfung für aktive, regelmäßig abzurufende Reihen. Details stehen unter [Abrufintervall pro Kursquelle](../README.md#abrufintervall-pro-kursquelle).

### Vom Instrument zum letzten Kurs

Diese rein lesende Abfrage läuft in der **Market-Data-Datenbank**. Sie zeigt für jedes Listing und jeden Feed der Beispielaktie den letzten Handelstag und Schlusskurs. `LEFT JOIN LATERAL` sucht für jede gefundene Reihe separat den jüngsten Datensatz. So bleiben auch Lücken sichtbar.

```sql
SELECT i.id AS instrument_id, l.id AS listing_id, l.exchange_mic, l.symbol,
       l.currency, f.id AS feed_id, f.provider,
       CASE WHEN f.provider = 'EODHD' THEN f.provider_symbol END AS provider_symbol,
       f.enabled, f.last_success_at, p.trading_date, p.close
FROM instrument i
LEFT JOIN listing l ON l.instrument_id = i.id
LEFT JOIN price_feed f ON f.listing_id = l.id
LEFT JOIN LATERAL (
    SELECT trading_date, close
    FROM daily_price
    WHERE feed_id = f.id
    ORDER BY trading_date DESC
    LIMIT 1
) p ON true
WHERE i.isin = 'US0378331005'
ORDER BY l.id, f.id;
```

- **Keine Zeile** bedeutet, dass die ISIN im Katalog fehlt. Für Bitcoin ersetze die Bedingung durch `WHERE i.asset_code = 'BTC'`.
- **Leere `listing_id` oder `feed_id`** zeigt, an welcher Stelle die Zuordnung endet. Ein Instrument ohne Listing kann bereits Berichte haben.
- **Eine `feed_id` ohne `trading_date`** bedeutet, dass für diese Reihe noch kein Tageskurs gespeichert ist. `last_success_at` nennt den Zeitpunkt des letzten erfolgreichen Abrufs. Ein erfolgreicher Abruf kann null neue Kurse liefern.

Für den Vergleich mit Stockify gibt es eine [separate Abfrage für Core](../../docs/data-model.md#beispielabfrage-für-core). Vergleiche ISIN, Handelsplatz, Symbol, Währung und Quelle. Die numerischen IDs dürfen abweichen.

## Rohkurs und Splitbereinigung

Eine Zeile in `daily_price` enthält den positiven Schlusskurs `close`. Eröffnung, Hoch und Tief (`open`, `high`, `low`) kommen gemeinsam hinzu oder bleiben zusammen leer. Das Handelsvolumen `volume` kann fehlen. Ein gemeldetes Volumen von null ist ein bekannter Wert. Die API überträgt Dezimalwerte als Zeichenketten.

Angenommen, eine Aktie schließt vor einem Split mit 200 USD. Am Ex-Tag werden aus einem Stück zwei. Wenn keine weiteren Splits folgen, liefert die API für den Tag **vor** dem Split folgende Werte.

| JSON-Feld | Beispiel | Entstehung |
| --- | --- | --- |
| `close` | `"200"` | Unbereinigter Schlusskurs aus `daily_price.close` |
| `splitAdjustedClose` | Rechnerisch 100 USD | Beim Lesen berechnet der Dienst 200 × 1 ÷ 2. Die Datenbank speichert dafür keine zweite Kursreihe. |
| `adjustedClose` | Kann fehlen | Von der Quelle gelieferter Wert in `adjusted_close`. Bei EODHD können auch Dividenden einfließen. |

Der Ex-Tag selbst enthält bereits die neue Stückelung. Für einen historischen Schlusskurs multipliziert die [Leseabfrage](../internal/postgres/read.go) alle späteren, bis heute wirksamen Verhältnisse `old_units / new_units`. Das funktioniert auch bei einem Reverse Split.

### Ereignis, Prüfung und Nachlieferung

Ein Split betrifft alle Listings. Seine Prüfung und die Nachlieferung von Anbieterdaten haben unterschiedliche Aufgaben.

| Tabelle | Eindeutig je | Was die Zeile aussagt |
| --- | --- | --- |
| `corporate_action` | Instrument und `ex_date` | Es gibt einen Split mit `new_units` neuen für `old_units` alte Anteile. Zwei widersprüchliche Verhältnisse für denselben Tag führen zu einem Konflikt. |
| `split_check` | Instrument | Die Historie wurde an `checked_on` erfolgreich geprüft. Auch eine leere Antwort zählt. Mehrere Listings teilen sich diesen Stand. |
| `price_refresh` | Feed und `effective_date` | Für diese Anbieterreihe müssen noch historische Daten bis einschließlich `through_date` geprüft werden. Der Fortschritt bleibt zwischen Läufen erhalten. |

Der Dienst kann also eine aktuelle Splitbereinigung liefern, während er ältere Anbieterwerte noch nachlädt. Neben einem neuen Split kann auch ein geänderter Anbieterwert für `adjusted_close` die Nachlieferung auslösen. Die Umsetzung steht in [splits.go](../internal/postgres/splits.go), [store.go](../internal/postgres/store.go) und der [Migration für Splitprüfungen](../internal/postgres/migrations/002_split_checks.sql).

## Welcher Zeitpunkt zählt?

| Frage | Maßgeblicher Wert |
| --- | --- |
| Wann wurde gehandelt? | `daily_price.trading_date`, in JSON `date`. Darauf wirken `from` und `to`. |
| Wann änderte sich der gespeicherte Kursdatensatz zuletzt? | `daily_price.updated_at`, in JSON `sourceUpdatedAt`. Bei identischen Kurswerten bleibt der Stand erhalten. |
| Wann änderte sich der angezeigte JSON-Kurs einschließlich Splitbereinigung? | `updatedAt`. Hier zählt auch ein später erfasster oder wirksam gewordener Split. |
| Wann änderten sich Stammdaten? | `catalog_updated_at` am Instrument, Unternehmen oder an der Währung. Auch ein geänderter Feed kann die zu exportierende Notierung ändern. |
| Wann hat der Dienst die Quelle zuletzt kontaktiert? | `price_feed.last_attempt_at`. Erfolg, nächste Fälligkeit und Fehlerfolge stehen separat in `last_success_at`, `next_sync_at` und `consecutive_failures`. |

**Beispiel für einen nachgetragenen Split.** Ein Abruf mit `updatedSince` kann einen alten JSON-Kurs erneut liefern, weil sich seine Splitbereinigung geändert hat. Sein `sourceUpdatedAt` bleibt dabei gleich. Ein inkrementelles ZIP transportiert das Ereignis in `splits.csv`. Die unveränderten Rohkurse müssen darin nicht erneut erscheinen. Im kombinierten ZIP steht die Rohkursrevision der EODHD-Reihe in `source_updated_at`.

Die Katalogänderungen folgen eigenen Regeln. Ein neues Listing oder eine geänderte Aktivierung der Quelle aktualisiert den Stand des Instruments. Eine reine Verschiebung des nächsten Abrufs löst keinen neuen Katalogexport aus. [Details zu Zeitfiltern und Seiten](../README.md#seiteneinteilung)

## Unternehmen und Berichte

Ein Kursfeed beschreibt ein Listing. Für einen Bericht sind die **Aktie, das Unternehmen und die Berichtsperiode** entscheidend. Ein Wechsel des Handelsplatzes erfordert deshalb keinen zweiten Jahresbericht.

- **Anbindung.** `fundamentals_source` ordnet einer Aktie ein EODHD-Symbol für Finanzberichte zu. Ein aktiver EODHD-Kursfeed allein genügt dafür nicht. SEC verwendet die CIK des Unternehmens. Die [Regeln für die CIK-Suche](../README.md#unternehmensprofile-und-berichte) gelten, wenn sie fehlt.
- **Stammdaten.** API und Export lesen `instrument` und `organization` direkt. Der [Metadata-Auftrag](../README.md#stammdaten-einmalig-ergänzen) schreibt in dieselben Felder wie CSV und API. Bei mehreren Aktienklassen wird das gemeinsame Unternehmen einmal gepflegt. Berichtsabrufe lassen die Stammdaten unverändert.
- **Bericht.** `financial_report` speichert je Instrument, Quelle, Geschäftsjahr, Periode (`FY` oder `Q1` bis `Q4`) und Währung einen Datensatz. SEC und EODHD können dieselbe Periode nebeneinander liefern. Ein manueller Korrekturimport ersetzt die gesamte manuelle Zeile für diesen Schlüssel. [Core](../../docs/data-model.md#wem-gehören-berichte-und-wechselkurse) führt die Fassungen beim Import in einem eigenen Modell.

`period_end` ist der letzte Tag der Berichtsperiode. `published_on` gibt an, wann der Bericht veröffentlicht wurde. `updated_at` hält fest, wann sich die gespeicherten Werte geändert haben. Die Abfrage nach `from` und `to` bezieht sich bei Berichten auf `period_end`.

## Wechselkurse

`exchange_rate` verweist zweimal auf `currency.code`. Ein Kurs mit `base_currency=EUR`, `quote_currency=USD` und `rate=1.25` bedeutet **1 EUR = 1,25 USD**. Die Leserichtung folgt den beiden Spalten. Ein Filter in der Gegenrichtung findet diese Zeile nicht.

Pro Quelle, Währungspaar und Tag ist nur eine Richtung zulässig. Für `ECB` ist EUR die Basis. Die Auswahl der Zielwährungen steuert `currency.fx_enabled`. Bei `MANUAL` sind auch andere Basiswährungen möglich. Ein Wechselkurs ist unabhängig von Instrumenten und Listings.

## Auftrag und Einzelabruf

`catalog_initialization` merkt sich den erfolgreichen [Erstimport](../README.md#einmalige-initialisierung). Ein später geleerter Katalog bleibt auch nach dem Neustart leer. Für laufende Abrufe zählt der gespeicherte Katalog.

[Migration 005](../internal/postgres/migrations/005_schedule.sql) legt `sync_schedule` an. Pro aktivem Bereich speichert sie den Zeitplan mit Zeitzone und gegebenenfalls Stammdatenmodus. `last_slot` beginnt beim Aktivierungszeitpunkt. Für jeden Cron-Auftrag schreibt der Dienst den vorgesehenen Termin und legt den Auftrag in derselben Transaktion an. Ist die Warteschlange belegt, bleibt der Termin offen. Nach dem Start zählt der Termin auch dann als bearbeitet, wenn der Abruf fehlschlägt. Die Bereinigung der Jobhistorie verändert diesen Stand nicht.

Ein **Auftrag** (`sync_job`) beschreibt den [Arbeitsumfang eines Laufs](trace-a-price.md#wie-verarbeitet-der-dienst-einen-kursauftrag). Ein **Einzelabruf** (`sync_run`) protokolliert die Arbeit an einer Quelle oder einem Instrument. Ein Auftrag kann viele Einzelabrufe haben. Ein Einzelabruf kann mehrere HTTP-Anfragen an einen Anbieter benötigen, etwa für mehrere Zeitabschnitte. Deshalb unterscheiden sich die Anzahl der Abrufe, die geschriebenen Zeilen und die verbrauchten API-Einheiten.

| Bereich des Auftrags (`scope`) | Datensatz im Einzelabruf (`dataset`) | Bezug |
| --- | --- | --- |
| `prices` | `prices` oder bei separater Splitprüfung `splits` | `feed_id` der verwendeten Kursquelle. Der Split selbst gehört zum Instrument. |
| `sec`, `eodhd` | `sec`, `eodhd` | `instrument_id` der Aktie für den Abruf von Unternehmensdaten |
| `fx` | `fx` | Währungskurse ohne Feed- oder Instrument-ID |

Pro Bereich ist höchstens ein Auftrag wartend oder laufend. Der Dienst speichert den Ursprung (`api`, `cli` oder `cron`) und die Anfrage. Ein wartender API-Auftrag bleibt über einen Neustart erhalten. Bei einem abgebrochenen Prozess kennzeichnet der [Wiederanlauf](../internal/postgres/jobs.go) verwaiste laufende Aufträge als unterbrochen oder abgebrochen. Damit wiederholt der Dienst einen möglicherweise kostenpflichtigen Abruf nicht ungeprüft.

`provider_usage` hält das gemeinsame [EODHD-Kontingent](../README.md#eodhd-kontingent) für Kurse und Unternehmensdaten fest. Bei `partial` können schon Daten vorliegen. Prüfe [Auftrag, Einzelabrufe und Kontingent](trace-a-price.md#abrufe-und-kontingent-prüfen) zusammen. Auch nach Ablauf der Aufbewahrungsfrist für Einzelabrufe bleiben deren Summen bis zum Ablauf des Auftrags erhalten.
