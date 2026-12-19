# Einen Kurs in Market Data nachverfolgen

[Market Data](../README.md) · [Datenmodell und SQL](schema.md) · [REST-Referenz](../README.md#rest-api) · [OpenAPI](../openapi.yaml)

Du siehst die Apple-Aktie im Katalog, aber keinen aktuellen Kurs. Dieser Rundgang folgt der ISIN bis zum gespeicherten Schlusskurs. Er funktioniert auch ohne Stockify Core. Alle HTTP-Beispiele lesen bereits gespeicherte Daten. Sie starten keine Anbieterabrufe und verbrauchen kein EODHD-Kontingent.

**Voraussetzungen.** Market Data läuft [eigenständig](../README.md#eigenständiger-betrieb) oder [im Stockify-Profil](../../docs/installation.md#market-data-aktivieren). Du brauchst den Leseschlüssel `MARKET_DATA_API_KEY`, Bash, curl und jq. Die Beispiele verwenden die [mitgelieferten Startdaten](../init/instruments.csv). Führe die Blöcke in derselben Bash-Sitzung aus.

[Katalog durchsuchen](#2-instrument-und-listing-auswählen) · [Kurs prüfen](#3-kurs-und-quelle-vergleichen) · [Aufträge](#abrufe-und-kontingent-prüfen) · [Fehlersuche](#wenn-ein-kurs-fehlt) · [Entwicklung](#wie-verarbeitet-der-dienst-einen-kursauftrag)

## 1. Verbindung prüfen

Passe den Port bei Bedarf an. Gib den Leseschlüssel bei der Abfrage ein. Die Hilfsfunktion reicht den Header über die Standardeingabe an curl weiter.

```bash
market_url=http://127.0.0.1:8081
curl -fsS "$market_url/health"
read -rsp 'Market-Data-Leseschlüssel eingeben ' market_key
printf '\n'
market_get() {
  printf 'Authorization: Bearer %s\n' "$market_key" |
    curl -fsS -H @- "$market_url/api$1"
}
market_get /status | jq '{instruments, listings, activePriceFeeds, latestPriceDate}'
```

`{"status":"ready"}` bestätigt die Datenbankverbindung. `/status` prüft zusätzlich den Schlüssel und zeigt den Stand des gesamten Dienstes. `latestPriceDate` kann fehlen, wenn noch keine Kurse vorliegen. Selbst ein aktuelles Datum sagt hier noch nichts über Apple aus.

## 2. Instrument und Listing auswählen

Suche das Wertpapier über seine ISIN. Lies dann die lokale ID aus der Antwort. Mit dieser ID kannst du alle Notierungen des Instruments abfragen.

```bash
isin=US0378331005
instrument_id=$(market_get "/instruments?isin=$isin" | jq -er '.[0].id')
market_get "/instruments/$instrument_id" | jq '{id, isin, wkn, ticker, name}'
market_get "/instruments/$instrument_id/splits?provider=EODHD" | jq .
listings=$(market_get "/instruments/$instrument_id/listings")
printf '%s\n' "$listings" | jq '.[] | {id, instrumentId, exchange, symbol, currency}'
```

Bei einer unveränderten Installation findest du `XNAS`, `AAPL` und `USD`. Die **`id`** in dieser Antwort gehört dem Listing. **`instrumentId`** verweist auf die Aktie. Eine weitere Notierung derselben Aktie hätte eine andere `id`, aber dieselbe `instrumentId`. Bleibt eine ID leer, gehe zur [Fehlersuche](#wenn-ein-kurs-fehlt), bevor du fortfährst.

```bash
listing_id=$(printf '%s\n' "$listings" |
  jq -er '.[] | select(.exchange == "XNAS" and .symbol == "AAPL" and .currency == "USD") | .id')
market_get "/listings/$listing_id/feeds" | jq .
```

Ein neuer Feed aus der Startdatei mit [Standardkonfiguration](../config.yaml) sieht im Auszug so aus.

```json
[
  {
    "provider": "EODHD",
    "providerSymbol": "AAPL.US",
    "enabled": true,
    "interval": "DAILY"
  }
]
```

`enabled` sagt, ob ein Abruf erlaubt ist. `interval` bestimmt die Fälligkeit. Nach dem ersten Versuch helfen `lastAttemptAt`, `lastSuccessAt`, `nextSyncAt` und `consecutiveFailures` bei der Diagnose. Je nach Stand lässt die API einzelne Felder weg.

## 3. Kurs und Quelle vergleichen

Zuerst liest du eine kleine Stichprobe aus der Anbieterreihe. Frisch initialisierte Startdaten enthalten nur die Zuordnung. **Eine leere Liste ist vor dem ersten Kursimport normal.**

```bash
source_filter='provider=EODHD&providerSymbol=AAPL.US'
market_get "/prices?isin=$isin&$source_filter&limit=3" |
  jq '.[] | {listingId, date, close, currency, provider, providerSymbol}'
```

`limit=3` liefert die ersten drei passenden Zeilen. Die Kursliste ist nach Feed und dann nach aufsteigendem Handelstag sortiert. Verwende für den **neuesten** Wert einer Notierung den Pfad `prices/latest`. Wenn schon Daten vorliegen, vergleiche die beiden Antworten.

```bash
market_get "/listings/$listing_id/prices/latest" | jq .
market_get "/listings/$listing_id/prices/latest?$source_filter" | jq .
```

Die erste Anfrage vergleicht alle Feeds des Listings. Am jüngsten Handelstag hat ein manueller Kurs Vorrang. Die zweite beschränkt sich auf `AAPL.US`. So kannst du erkennen, ob eine Abweichung von der Quelle oder vom Handelstag kommt. Bei einer leeren Reihe liefert `latest` HTTP 404. Eine reguläre Listenabfrage für dasselbe vorhandene Listing liefert dann HTTP 200 mit `[]`.

**Andere Daten zum selben Beispiel** findest du über diese Pfade.

```bash
market_get "/instruments/$instrument_id/splits" | jq .
market_get "/instruments/$instrument_id/reports?limit=1" | jq .
market_get "/fx-rates?baseCurrency=EUR&quoteCurrency=USD&limit=3" | jq .
market_get "/prices?assetCode=BTC&provider=EODHD&providerSymbol=BTC-USD.CC&limit=3" | jq .
```

Splits und Berichte hängen am Instrument. Für Wechselkurse genügt das Währungspaar. Bei nativen Coins ersetzt `assetCode` die ISIN. Kombiniere bei einem Pfad mit lokaler ID keine weitere ISIN oder Asset-Kennung mit dieser ID.

Für vollständige Zeitreihen folge jeweils dem relativen Link mit `rel="next"` im HTTP-Header. Er enthält bereits den Präfix `/api`. Löse ihn relativ zu `market_url` auf. Der Cursor gilt für denselben Pfad und dieselben Filter. [Seiteneinteilung und Zeitfenster](../README.md#seiteneinteilung)

## Abrufe und Kontingent prüfen

Prüfe zuerst, ob der nächste Lauf ansteht und ob dafür Budget vorhanden ist. Die Felder in `/status` beziehen sich auf die gesamte Instanz. `activePriceFeeds` zählt aktive EODHD-Reihen. `duePriceFeeds` zählt die zum Abruf fälligen Reihen.

```bash
market_get /status | jq '{
  duePriceFeeds, dueSplitChecks, stalePriceFeeds,
  eodhd: (.eodhd | {remaining, blockedUntil, priceUnits, fundamentalUnits}),
  prices: [.sync[] | select(.dataset == "prices" and .provider == "eodhd")]
}'
```

Der Zeitplan startet einen Auftrag. Der Auftrag prüft, welche Feeds fällig sind. Ein fälliger Feed kann bei knappem Kontingent noch warten. Eine fällige Splitprüfung kann sogar ohne neuen Kursabruf stattfinden. [Wie Market Data die Reihenfolge bestimmt](../README.md#eodhd-kontingent)

Hier suchst du den jüngsten Kursauftrag unter den letzten 50 Aufträgen und zeigst seine Einzelabrufe für Apple an.

```bash
job_id=$(market_get '/sync-jobs?limit=50' |
  jq -r '[.[] | select(.request.dataset == "prices")][0].id // empty')
if [ -n "$job_id" ]; then
  market_get "/sync-jobs/$job_id" |
    jq '{id, origin, request, status, plannedRuns, completedRuns, rowsWritten, error}'
  market_get "/sync-jobs/$job_id/runs?limit=200" |
    jq '.[] | select(.symbol == "AAPL.US")'
fi
```

Ein Auftrag kann sich auf ein anderes Symbol beschränken. Bei mehr als 200 Einzelabrufen prüfe auch weitere Seiten mit `offset`. Ein erfolgreicher Abruf mit `rowsWritten: 0` kann bedeuten, dass der Anbieter keine neuen oder geänderten Werte geliefert hat. Bei `partial` prüfe die Ergebnisse je Symbol. Die [Auftragsreferenz](../README.md#synchronisierungen-starten-und-prüfen) erklärt alle Statuswerte.

Nach den Abfragen kannst du den eingelesenen Schlüssel und die Hilfsfunktion aus der Shell entfernen.

```bash
unset market_key
unset -f market_get
```

## Wenn ein Kurs fehlt

| Beobachtung | Nächster Schritt |
| --- | --- |
| `/health` funktioniert, `/status` liefert 401 | Leseschlüssel und Zielinstanz prüfen. Ein persönlicher Stockify-Token gehört zur Core-API. |
| Die ISIN-Suche liefert `[]` | [Katalog prüfen und ergänzen](../README.md#stammdaten-per-api-verwalten). Änderungen in `init/` wirken nur bei der ersten Initialisierung. |
| Das Instrument existiert, das erwartete Listing fehlt | Symbol, MIC und Währung abgleichen. Eine zweite Notierung braucht ein eigenes Listing. |
| Ein Listing hat `feeds: []` | Eine Anbieterzuordnung einrichten oder eine eigene Kursdatei importieren. |
| Der Feed existiert, aber kein Kurs ist gespeichert | [Intervall und Aktivierung](schema.md#manuelle-kurse-und-abrufintervalle), letzten Versuch, Aufträge und Budget prüfen. |
| Eine Liste liefert 400 | Bei `providerSymbol` den passenden `provider` mitgeben. Bei geänderten Filtern ohne alten Cursor beginnen. |
| Der Kurs stimmt, die Historie weicht ab | `close`, `adjustedClose` und `splitAdjustedClose` [getrennt vergleichen](schema.md#rohkurs-und-splitbereinigung). |
| Die API hat den Kurs, Core zeigt ihn nicht | [Core-Verbindung und letzten Import](../../docs/troubleshooting.md#ein-kurs-oder-bericht-fehlt) prüfen. Der automatische Abgleich überspringt manuelle Kurse. Für den Depotwert zählen zusätzlich [Kurswahl](../../docs/administration.md#bevorzugte-kursquelle) und Währungsumrechnung. |

## Optional einen CSV-Import simulieren

Für diese Vorschau brauchst du Zugriff auf den **eigenständigen Compose-Stack**. Führe sie aus dem Verzeichnis `market-data/` aus. Die Zahl ist erfunden. `--preview` führt die Zuordnung und Prüfung in einer Transaktion aus und verwirft die Änderungen.

```bash
docker compose exec -T market-data market-data import --dataset prices --input - --preview <<'CSV'
isin,venue,listing_symbol,currency,quote_date,close_price
US0378331005,XNAS,AAPL,USD,2025-01-03,201.00
CSV
```

Erwartet wird eine geprüfte Zeile (`rows: 1`). Bei einem neuen manuellen Wert zählt `changes` eine Änderung. Ein identischer bereits vorhandener Wert ergibt null Änderungen. Danach ist der bisherige Datenstand unverändert. Für eigene echte Werte beschreibt der [CSV-Leitfaden](../README.md#csv-import-in-market-data) die Übernahme.

## Wie verarbeitet der Dienst einen Kursauftrag?

Beim Start führt [main.go](../cmd/market-data/main.go) für `serve` und `sync` die Migrationen aus, prüft unterbrochene Aufträge und initialisiert bei Bedarf den Katalog. `serve` startet danach HTTP-Server, Zeitplanung und die Verarbeitung der wartenden API-Aufträge. `sync` führt seine Auswahl direkt aus und beendet sich wieder.

```mermaid
flowchart TD
    api["POST /sync-jobs"] --> queue["Auftrag speichern · queued"]
    queue -->|"Worker in serve"| run["Kursauftrag ausführen · running"]
    cron["Zeitplan"] --> run
    cli["CLI · sync"] --> run
    run --> plan["Feeds und Splitprüfungen auswählen"]
    plan --> prices["Kurse je Feed laden"]
    plan --> splits["Splits je Wertpapier prüfen"]
    prices --> db["Ergebnisse in PostgreSQL speichern"]
    splits --> db
    db --> read["GET /prices · berechnete Kurswerte"]
    db --> zip["ZIP · Rohkurse und Splits getrennt"]
```

Der Zeitplan wählt fällige Reihen. Bei einem neuen Feed umfasst das erste Kursfenster standardmäßig 365 Kalendertage. Bei einem vorhandenen Feed beginnt der nächste reguläre Abruf 14 Tage vor dem letzten gespeicherten Handelstag. So erreichen auch nachträgliche Korrekturen die Datenbank. [Zeitplanung und Konfiguration](../README.md#zeitplanung)

Der Dienst speichert die Antworten abschnittsweise. Für denselben Feed und Tag aktualisiert er nur geänderte Werte. Scheitert ein späterer Abschnitt, können frühere Kurse bereits lesbar sein. Der [Auftragsstatus](schema.md#auftrag-und-einzelabruf) und die Zahl der gespeicherten Zeilen helfen, das Ergebnis einzuordnen.

## Wo lässt sich das im Code nachvollziehen?

| Schritt | Einstieg in den Go-Code |
| --- | --- |
| Startdaten lesen und einmalig speichern | [Konfiguration](../internal/config/seed.go) und [Initialisierung](../internal/postgres/seed.go) |
| Katalog und Feeds lesen | [HTTP-Routen](../internal/api/api.go) und [SQL-Abfragen](../internal/postgres/read.go) |
| Kursfilter, Anbieterfelder und Cursor prüfen | [Zeitreihen-API](../internal/api/series.go) und [Tests der Lese-API](../cmd/market-data/read_api_test.go) |
| Auftrag planen und ausführen | [Zeitplan](../internal/scheduler/scheduler.go), [Auftragsdienst](../internal/jobs/service.go) und [Worker](../internal/jobs/worker.go) |
| Fällige Feeds, Splitprüfung und Kursfenster ermitteln | [Collector](../internal/collector/sync.go) und [Speicherung](../internal/postgres/store.go) |
| CSV prüfen und dem Listing zuordnen | [CSV-Parser](../internal/importcsv/read.go) und [Importtransaktion](../internal/postgres/import.go) |
| Daten für Stockify bereitstellen | [ZIP und CSV](../internal/export/) und [Übernahme durch Core](../../docs/data-model.md#wie-gelangen-die-daten-nach-core) |
