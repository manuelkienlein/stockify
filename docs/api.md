# Stockify an externe Systeme anbinden

[Dokumentation](README.md) · [Core-Endpunkte](../core/README.md#rest-api) · [API-Verträge ändern](development.md#api-vertrag-ändern) · [HTTP-Fehler](troubleshooting.md#api-und-berechtigungen)

Für dein Depot und deine Buchungen verwende die **Core-API**. Der optionale Dienst **Market Data** hat eine eigene API mit eigenen Schlüsseln. Die Beispiele auf dieser Seite verwenden Core.

| Zugang | Basis für die folgenden Pfade | Authentifizierung |
| --- | --- | --- |
| Core über Web | `http://127.0.0.1:3000/backend/api/v1` | [Persönlicher Schlüssel](usage.md#api-schlüssel) oder Sitzung |
| Core direkt, lokal mit Entwicklungsports | `http://127.0.0.1:8080/api/v1` | Derselbe Schlüssel oder Sitzung |
| [Market Data](../market-data/README.md#rest-api) | `http://127.0.0.1:8081/api` | Leseschlüssel oder Admin-Schlüssel des Go-Dienstes |

Der [OpenAPI-Vertrag für Core](../core/src/main/resources/META-INF/openapi.json) enthält bereits `/api/v1`. Für generierte Clients lautet die Basisadresse über Web daher `http://127.0.0.1:3000/backend`. Im [Entwicklungsbetrieb](development.md) erreichst du am direkten Core-Port [OpenAPI als JSON](http://127.0.0.1:8080/q/openapi?format=json) und [Swagger UI](http://127.0.0.1:8080/q/swagger-ui/).

## Erste Abfrage

Erstelle unter **Einstellungen → API-Schlüssel** einen persönlichen Schlüssel mit Benutzerrechten. Das folgende Beispiel fragt mit Bash, curl und jq die ID deines aktiven Depots ab. Gib den Schlüssel ohne das Wort `Bearer` ein, sobald die Eingabeaufforderung erscheint. Die Eingabe bleibt unsichtbar. Die Funktion leitet den Header über die Standardeingabe an curl weiter.

```bash
api=http://127.0.0.1:3000/backend/api/v1
read -rsp 'Stockify-Schlüssel: ' token
printf '\n'
stockify_request() {
  printf 'Authorization: Bearer %s\n' "$token" | curl -fsS -H @- "$@"
}
stockify_request "$api/users/me" | jq '{role, portfolioId}'
```

Bei Erfolg erhältst du deine wirksame Rolle und eine Depot-ID. Mit diesem Schlüssel kannst du direkt zum [Abruf von Buchungen](#depot-und-buchungen-abrufen) springen. Die Beispiele bauen auf derselben Bash-Sitzung auf. Entferne den Schlüssel danach mit `unset token`. Verwende außerhalb des lokalen Rechners HTTPS.

## Ein Token ausstellen

Alternativ zur Weboberfläche kannst du einen neuen Schlüssel über die API ausstellen. Dafür brauchst du eine Sitzung mit einem bestehenden Konto. Bewahre den Schlüssel im geschützten Speicher der Integration auf und verwende für jedes System einen eigenen Schlüssel.

Für dieses Bash-Skript brauchst du jq und eine curl-Version, die `--json` unterstützt. Es fragt das Passwort verdeckt ab, legt ein Token mit Benutzerrechten für 30 Tage an und beendet die Anmeldesitzung. Der geheime Wert bleibt in der Shell-Variablen `token`. Die Ausgabe enthält nur die Kennung für den späteren Widerruf.

```bash
set -euo pipefail
api=http://127.0.0.1:3000/backend/api/v1
cookies=$(mktemp)
trap 'rm -f "$cookies"' EXIT
read -rp 'E-Mail: ' email
read -rsp 'Passwort: ' password
printf '\n'
printf '%s' "$password" | jq -Rs --arg email "$email" '{email: $email, password: .}' |
  curl -fsS -c "$cookies" -H 'X-Stockify-Request: 1' --json @- "$api/sessions" >/dev/null
unset password

issued=$(curl -fsS -b "$cookies" -H 'X-Stockify-Request: 1' \
  --json '{"name":"Reporting","role":"USER","lifetime":"P30D"}' \
  "$api/users/me/access-tokens")
token=$(jq -er '.secret' <<<"$issued")
token_id=$(jq -er '.token.id' <<<"$issued")
unset issued
printf 'Token-ID %s\n' "$token_id"
curl -fsS -b "$cookies" -H 'X-Stockify-Request: 1' -X DELETE "$api/sessions/current"
rm -f "$cookies"
trap - EXIT
```

Der Server liefert `secret` genau einmal und speichert nur den SHA-256-Hash des zufälligen Werts. Der Name darf 1 bis 80 Zeichen lang sein. Ohne Angabe einer Laufzeit gilt der Schlüssel 30 Tage.

| Rolle | Erlaubte Zugriffe |
| --- | --- |
| `USER` (Standard) | Eigenes Kontoprofil und Katalogdaten lesen, eigene Depots, Buchungen, Importe und Watchlists verwalten |
| `ADMIN` | Zusätzlich Konten, Rollen, Katalog und Marktdaten verwalten. Nur Admins können diese Rolle ausdrücklich anfordern. |

Ohne `role` erhält auch ein Admin ein Token mit Benutzerrechten. `GET /users/me` liefert bei einem Bearer-Aufruf die wirksame Rolle des Tokens. Ein Admin-Token setzt bei jedem Aufruf ein Admin-Konto voraus. Passwortänderungen und die Tokenverwaltung erfordern eine Kontositzung.

Die optionale Angabe `lifetime` bestimmt die Laufzeit.

| `lifetime` | Gültigkeit |
| --- | --- |
| `P7D`, `P30D`, `P90D` | 7, 30 oder 90 Tage |
| `P1Y`, `P3Y`, `P5Y` | 1, 3 oder 5 Kalenderjahre |
| `UNLIMITED` | Kein automatischer Ablauf. Die Antwort enthält `"expiresAt": null`. |

Unbekannte Felder und ungültige Laufzeiten führen zu HTTP 400. Fordert ein Benutzer ohne Adminrechte die Rolle `ADMIN` an, antwortet die API mit HTTP 403.

Ein Token bleibt nach dem Abmelden bis zum Ablauf oder Widerruf gültig. Mit dem Sitzungscookie zeigen `GET /users/me/access-tokens` und `GET /users/me/access-tokens/{tokenId}` auch abgelaufene Tokens an. Ein Zugriffsversuch mit einem abgelaufenen Token ergibt HTTP 401. `DELETE /users/me/access-tokens/{tokenId}` mit dem Header `X-Stockify-Request: 1` widerruft ein aktives Token oder entfernt einen abgelaufenen Eintrag und liefert `204`. Zur Rotation zuerst ein neues Token ausstellen, die Integration umstellen und dann das alte widerrufen.

## Depot und Buchungen abrufen

Verwende diesen Block in derselben Bash-Sitzung wie die [erste Abfrage](#erste-abfrage) oder hänge ihn direkt an das Skript für die Token-Ausstellung an. `GET /users/me` liefert die ID des aktuell ausgewählten Depots. Wenn eine Integration dauerhaft dasselbe Depot bearbeiten soll, wähle dessen ID einmal aus `GET /portfolios` und verwende sie ausdrücklich. Ein Depotwechsel in der Oberfläche kann sonst das Ziel des nächsten Laufs ändern.

```bash
stockify_request() {
  printf 'Authorization: Bearer %s\n' "$token" | curl -fsS -H @- "$@"
}
portfolio=$(stockify_request "$api/users/me" | jq -er '.portfolioId')
stockify_request "$api/portfolios/$portfolio/summary" | jq '{asOf, currency, totalValue}'
stockify_request "$api/portfolios/$portfolio/transactions?limit=100&offset=0" | jq .
```

- Weitere eigene Depots liefert `GET /portfolios`. Für fremde Depot-IDs antwortet der Server mit `404`.
- `POST /portfolios` legt mit `{"id":"sparplan","name":"Sparplan","baseCurrency":"EUR"}` ein neues Depot an. Die Auswahl bleibt dabei unverändert. `PUT /portfolios/{portfolioId}` mit `{"name":"ETF-Sparplan"}` ändert nur den Namen.
- `DELETE /portfolios/{portfolioId}` entfernt ein leeres, inaktives Depot und liefert `204`. Für das aktive Depot oder bei vorhandenen Buchungen, Importen oder Watchlist-Einträgen liefert der Server `409`.
- Seiten mit `items`, `total`, `offset` und `limit` ab Offset 0 laden. Den Offset um die tatsächlich gelesene Anzahl erhöhen und bei einer leeren Seite oder Erreichen von `total` aufhören. Das Limit liegt zwischen 1 und 1.000. Die Importliste liefert ein Array und endet bei einer kürzeren Seite.
- `GET /users/me/portfolio` liefert in einer angemeldeten Sitzung das aktive Depot und die optionale Anzeigewährung. Mit `PUT /users/me/portfolio` und `{"portfolioId":"mein-depot","displayCurrency":"USD"}` wählst du ein eigenes Depot. Mit `displayCurrency: null` schaltest du die Zusatzanzeige aus.
- `POST /portfolios/{portfolioId}/foreign-transactions` erhält die Originalbuchung in `booking` und den Abrechnungskurs in `exchangeRate`. Ein Beispiel enthält die [Core-Dokumentation](../core/README.md).
- `GET /portfolios/{portfolioId}/transactions` liefert mit `netAmount` den vorzeichenbehafteten Geldfluss in Depotwährung für alle gefilterten Buchungen vor der Seiteneinteilung. Gebühren sind abgezogen. Auch eine leere Seite hinter dem letzten Treffer behält die Summe.
- `POST /portfolios/{portfolioId}/import-previews` und der Import selbst liefern direkte Konflikte unter `differences`. `inputIndex` zählt ab null im Array `transactions`. `previous` und `incoming` enthalten die beiden Buchungen. `conflicts` zählt auch mit ausgelassene Steuerzeilen.
- `GET /catalog/import-matches` zeigt Admins die Kennungen vorgemerkter Importe aller Depots mit aktuellem Ziel (`instrumentId`) und Bestätigungsstatus (`confirmed`). Ohne Ziel ist die Kennung offen. `GET /catalog/pending-identifiers` liefert weiterhin ausschließlich offene Kennungen.
- `POST /catalog/import-matches` nimmt eine Liste erkannter Treffer aus der GET-Antwort entgegen und bestätigt sie für die aktuellen Vormerkungen. Core prüft die Ziele erneut, überspringt veraltete Treffer und gibt die Anzahl der neu bestätigten Zuordnungen zurück. Der Aufruf bucht keine Transaktionen und legt keine dauerhaften Broker-Aliasse an.
- `GET /portfolios/{portfolioId}/pending-imports` liefert in `bookings` die Zahl vorgemerkter Buchungen je Datei. Für den vorgemerkten Teil der Datei zählt `matched` die inzwischen zugeordneten Kennungen und `unresolved` die noch offenen. Der optionale Filter `isin` wählt Dateien mit einer Vormerkung für das Wertpapier aus. Die Zähler beziehen sich dabei auf die gesamte verbleibende Vormerkung.
- `POST /portfolios/{portfolioId}/imports/{id}/attempts` setzt bei vollständiger Zuordnung den Import fort. Mit `?allowPartial=true` übernimmt Core auch bei teilweise offenen Zuordnungen die bereits zugeordneten Vorgänge. Offene Vorgänge und ihre Steuerzeilen bleiben unter derselben Import-ID vorgemerkt. Sind alle Vorgänge noch blockiert, antwortet Core mit `409`.
- Daten im Format `YYYY-MM-DD` angeben. Beide Grenzen eines Zeitraums sind inklusive. Geldbeträge, Kurse und Stückzahlen als Dezimalstrings mit Punkt verarbeiten. Ein unbekannter Wert wie `totalValue: null` ist von null Euro zu unterscheiden.
- Bei Bearer-Anfragen genügt `Authorization: Bearer …`. Ein vorhandener Authorization-Header hat Vorrang vor Cookies. Ungültige Tokens führen zu `401`, fehlende Rechte zu `403`.

## Eine Buchung übertragen

**Dieser Aufruf bucht eine echte Einzahlung.** Prüfe zuerst, dass `portfolio` auf ein eigenes EUR-Testdepot verweist. Benutzerrechte genügen.

```bash
stockify_request -i --json '{
  "date": "2025-01-03",
  "type": "DEPOSIT",
  "currency": "EUR",
  "amount": "123.45",
  "externalReference": "bank-2025-001"
}' "$api/portfolios/$portfolio/transactions"
```

Die Antwort enthält die Buchung und den Header `Location`. Verwende je Buchung eine stabile `externalReference`. Ein erneuter Aufruf mit denselben Buchungswerten liefert die vorhandene aktive Buchung. Abweichende finanzielle Werte führen zu `409`. Für eine bereits stornierte Buchung gilt dieser Schutz nicht. Andere POST-Anfragen ohne solche Zusage nach einem Timeout zuerst abgleichen.

Storniere eine Buchung mit `POST /portfolios/{portfolioId}/transactions/{transactionId}/cancellations`. Sende `{}` oder einen Grund mit höchstens 500 Zeichen, etwa `{"reason":"Doppelte Erfassung"}`. Bei Erfolg liefert die API `204`. Die stornierte Buchung bleibt im Journal erhalten.

Für mehrere Buchungen prüft `POST /portfolios/{portfolioId}/import-previews` den normalisierten JSON-Stapel. `POST /portfolios/{portfolioId}/imports` verarbeitet denselben Stapel. Über die zurückgegebene `batchId` lässt sich mit `GET /portfolios/{portfolioId}/imports/{id}` der Status lesen. Für Marktdaten gibt es auch den [CSV- und ZIP-Austausch](../core/README.md#katalog-zwischen-instanzen-übertragen).

## Kursquelle auswählen

`GET /catalog/instruments/{id}/price-feeds` liefert die lokalen Kursreihen einschließlich noch leerer Reihen. `venue` ist der Handelsplatzcode, `mic` der gegebenenfalls bestätigte MIC. `providerSymbol` enthält den vollständigen Anbieterschlüssel wie `AMZN.US`. `preferred` zeigt die explizite Auswahl.

Als Admin setzt du die Präferenz mit `PUT /catalog/instruments/{id}/preferred-price-feed` und einem JSON-Objekt wie `{"feedId":"42"}`. Verwende die Zeichenkette aus `id` der gewünschten Kursreihe. Die ID gilt nur in dieser Instanz. Für unbekannte oder einem anderen Instrument zugeordnete Reihen antwortet die API mit `404`. Mit `DELETE` auf demselben Pfad stellst du die automatische Auswahl wieder her. Beide Änderungen liefern bei Erfolg `204` und lassen die Abrufkonfiguration unverändert.

## Splits im Katalog

`GET /catalog/corporate-actions?instrumentId=acme` liefert die Splits eines Instruments absteigend nach Ex-Tag, einschließlich geplanter Termine. Ohne `instrumentId` umfasst die Liste den gesamten Katalog. Das Verhältnis gibt an, wie viele neue Anteile (`newUnits`) aus den bisherigen Anteilen (`oldUnits`) entstehen.

## Längere Abrufe und Fehler

### Einzelabruf und Sammelabruf

Als Admin kannst du für ein gespeichertes Instrument mit `POST /catalog/instruments/{id}/sync-runs` einen Abruf starten. Im Direktbetrieb fragt Core EODHD ab. Mit [aktiver Verbindung](installation.md#core-mit-market-data-verbinden) liest Core gespeicherte Anbieterdaten aus Market Data. Ohne `fundamentals` gilt die Einstellung des Feeds. Mit `{"from":"2025-01-01","to":"2025-12-31","fundamentals":false}` lädst du Kurse für den gewählten Zeitraum ohne Berichte. Bei Wertpapieren prüft Core auch die Split-Historie. `GET` auf demselben Pfad liefert die Zuordnung und den letzten gespeicherten Lauf, auch nach einem Neustart. Bei `PARTIAL` zeigen `failure` und die Ergebniszähler, welche Daten verfügbar sind. Beide Aufrufe akzeptieren eine Admin-Sitzung oder ein persönliches Token mit der Rolle `ADMIN`.

Bei Einzelabrufen, Sammelabrufen und Berichtsvorschauen ist `source` optional. Bei aktiver Verbindung gilt `MARKET_DATA`, sonst `DIRECT`. Für einen bewussten EODHD-Direktabruf sende z. B. `{"mode":"PRICES","source":"DIRECT","instrumentIds":["acme"]}`. Dafür benötigt Core einen eigenen Token und eine gespeicherte EODHD-Zuordnung. Mit `{"mode":"SEC_REPORTS","source":"DIRECT","instrumentIds":["acme"]}` lädt Core Jahres- und Quartalsberichte direkt bei SEC EDGAR. Für die Berichtsvorschau verwende `{"provider":"SEC","source":"DIRECT"}` und bei Bedarf das Feld `cik`. Der letzte gelieferte Kurstag steht in `latestPriceDate`, auch wenn Core keine Änderungen speichert.

`POST /admin/market-data/runs` startet einen Sammelabruf mit `202 Accepted`. Frage die URL aus `Location` ab, solange `state` den Wert `RUNNING` hat. Prüfe danach `outcomes` pro Instrument. Die Ergebnisse bleiben nach einem Neustart über `GET /admin/market-data/runs/{runId}` verfügbar. Eine unbekannte ID liefert `404`. Während ein Lauf aktiv ist, liefert ein weiterer Start `409`. Bei einem Abbruch setzt der Worker nach Ablauf der Reservierung am ersten offenen Instrument fort.

`GET /admin/market-data/runs?limit=10` liefert die jüngsten Sammelabrufe mit Auslöser (`scheduled`), Fortschritt und Fehlerzahl. Das Limit reicht von 1 bis 100 und beträgt standardmäßig 10. Die Übersicht unter `GET /admin/market-data` enthält den aktuellen Stand. `GET /admin/metrics` liefert [Betriebsmetriken](../core/README.md#betriebsmetriken) im Prometheus-Textformat. Alle diese Endpunkte benötigen Adminrechte.

Im Direktbetrieb schaltet `PUT /admin/market-data/eodhd-schedule` mit `{"instrumentId":"amazon","enabled":true}` den vorhandenen EODHD-Feed für geplante Abrufe ein. Mit `false` deaktivierst du ihn. Die Übersicht enthält den nächsten Kurstermin als `nextPriceAt`. Bei angebundenem Market Data ist der direkte Zeitplan gesperrt.

### Katalogabgleich mit Market Data

Diese Core-Endpunkte benötigen eine Admin-Sitzung oder ein persönliches Admin-Token. Sie setzen eine aktive Verbindung zum Go-Dienst voraus.

| Aufruf | Bedeutung |
| --- | --- |
| `GET /admin/market-data/catalog` | Angebot des Dienstes, lokale und offene Kennungen, gespeicherte Auswahl und Freigabe der Verwaltung |
| `PUT /admin/market-data/catalog/subscription` | Auswahl für automatische Abrufe dieser Instanz ersetzen. Leere Listen mit `all: false` pausieren den Abgleich. |
| `POST /admin/market-data/catalog/subscription` | Übergib die bisherige Auswahl als `previous` und die neue als `selection`. Core speichert die Änderung und beauftragt den Erstabruf neuer Einträge in einer Transaktion. Bei einer veralteten Auswahl oder belegter Warteschlange meldet Core 409. Entfernte Einträge bleiben lokal erhalten. |
| `POST /admin/market-data/catalog/pull` | Einmalig einen Umfang samt Historie anfordern. Eine leere Auswahl ist ungültig. |
| `GET /admin/market-data/status` | Anbieterstatus des verbundenen Dienstes, z. B. Kontingent und fällige Abrufe |
| `POST /admin/market-data/pull` | Abgleich mit den bereits gespeicherten Daten anfordern. Bei `202` ist der Auftrag angenommen. Mit `?full=true` die gesamte Historie einlesen. |
| `GET /admin/market-data/pull` | Status und Fortschritt abfragen. Bei `QUEUED` oder `RUNNING` später erneut prüfen. Bei `SUCCEEDED` den Datenstand `watermark`, bei `FAILED` das Feld `error` auswerten. |

Jede Auswahl hat denselben JSON-Aufbau. Das Beispiel lädt eine Aktie, einen Coin und den Kurs EUR/CHF. Mit `all: true` und drei leeren Listen gilt die Datenart für den ganzen Dienst. `dataset` erlaubt `ALL`, `CATALOG` (Instrumente und Währungen), `PRICES` (Kurse mit Splits), `SPLITS`, `REPORTS` oder `FX` (Währungspaare). Der `watermark` in der Statusantwort gehört zum Gesamtabgleich und kann nach einer Teilauswahl weiterhin leer sein.

```json
{"dataset":"ALL","all":false,"instruments":["US0231351067","crypto:BTC"],"pairs":["EUR/CHF"],"currencies":[]}
```

Die Endpunkte unter `/admin/market-data/management` erfordern eine Admin-Sitzung und den [separaten Admin-Schlüssel](configuration.md#market-data) in Core. Sie verwalten globale Unternehmen, Instrumente, Notierungen, Feeds und Anbieteraufträge. Die verfügbaren Operationen stehen im [Core-Vertrag](../core/src/main/resources/META-INF/openapi.json).

Für einen neuen Abruf bei den externen Anbietern dient die [Auftrags-API von Market Data](../market-data/README.md#synchronisierungen-starten-und-prüfen). Sie benötigt den dortigen Admin-Schlüssel. Der Core-Abgleich löst diesen Schritt nicht aus.

### Fehler auswerten

Die REST-API liefert Fehler als `application/problem+json`. Ein Beispiel für eine ungültige Seitengröße ist

```json
{
  "type": "about:blank",
  "title": "Bad Request",
  "status": 400,
  "detail": "Offset must be non-negative and limit must be between 1 and 1000.",
  "instance": "/api/v1/instruments"
}
```

Clients entscheiden anhand des HTTP-Status und des Medientyps. Der Text in `detail` dient der Anzeige. Bei `429` den nächsten Versuch verzögern.

## Konten und Sitzungen

Alle Pfade in diesem Abschnitt sind relativ zu `/api/v1`. Wer sich selbst registriert, erhält direkt eine Sitzung. Ein Admin kann dagegen mehrere Konten anlegen und bleibt dabei selbst angemeldet.

| Vorgang | Aufruf | Verhalten |
| --- | --- | --- |
| Registrierung | `POST /registrations` | E-Mail und Passwort angeben. Das erste Konto erhält `ADMIN`, weitere erhalten `USER`. |
| Anmeldung | `POST /sessions` | Erstellt eine Sitzung und ersetzt ein mitgesendetes altes Sitzungscookie. |
| Sitzung prüfen oder beenden | `GET` oder `DELETE /sessions/current` | Gilt für das Sitzungscookie. |
| Eigenes Konto lesen | `GET /users/me` | Mit Sitzung oder persönlichem Token möglich. |
| Eigenes Passwort ändern | `PUT /users/me/password` | Erfordert Sitzungscookie, `X-Stockify-Request: 1` und die JSON-Felder `currentPassword` und `newPassword` (12 bis 128 Zeichen). Bei Erfolg liefert die API `204` mit einem neuen Sitzungscookie. Alle bisherigen Sitzungen enden. Persönliche Tokens bleiben gültig. |
| Nutzer auflisten | `GET /users?offset=0&limit=100` | Liefert bis zu 1.000 Einträge pro Seite, sortiert nach E-Mail. `q` sucht einen Teil der E-Mail unabhängig von der Großschreibung. `role` filtert nach `ADMIN` oder `USER`. Beide Filter greifen vor der Seiteneinteilung. |
| Nutzer anlegen | `POST /users` | Erwartet `email`, `password` mit 12 bis 128 Zeichen und optional `role`. Standard ist `USER`. Antwort mit `201` und `Location`, ohne Sitzung für den neuen Nutzer. |
| Nutzer lesen | `GET /users/{userId}` | Liefert UUID, E-Mail, Rolle und ID des aktiven Depots. |
| Nutzer bearbeiten | `PUT /users/{userId}` | Erwartet E-Mail und Rolle, etwa `{"email":"team@example.org","role":"USER"}`. Das Passwort bleibt erhalten. Bei einer Änderung verfallen alle Sitzungen und Tokens des betroffenen Kontos. |
| Nutzer löschen | `DELETE /users/{userId}` | Löscht ein ungenutztes Konto mit seinem leeren Standarddepot. Weitere Depots, Buchungen, Importe, Watchlist-Einträge oder Protokollverweise verhindern die Löschung mit `409`. |

Für die Verwaltung anderer Konten ist eine Admin-Sitzung oder ein Admin-Token erforderlich. Damit lassen sich auch Administratoren anlegen. Schütze dieses Token wie einen Administratorzugang. Eigene Kontoänderungen und Selbstlöschung sind über die Verwaltung gesperrt. Die Verwaltungsrechte geben keinen direkten Zugriff auf fremde Depots.

## Postfach

Sitzungen und persönliche Schlüssel greifen auf das eigene Postfach zu. Für das Senden an ein Konto brauchst du Adminrechte. Mit der [Hilfsfunktion aus der ersten Abfrage](#erste-abfrage) und einem Admin-Token kannst du eine Nachricht an dein eigenes Konto schicken.

```bash
user_id=$(stockify_request "$api/users/me" | jq -r .id)
stockify_request "$api/users/$user_id/notifications" \
  --json '{"type":"SYSTEM","title":"Wartung","body":"Stockify wird am Sonntag um 10 Uhr aktualisiert."}'
```

Jeder erfolgreiche Aufruf legt eine neue Nachricht an und liefert sie mit HTTP 201 zurück. Erlaubt sind `MESSAGE`, `SYSTEM`, `PRICE_ALERT` und `IMPORT`. Betreff und Text sind Pflichtfelder mit maximal 160 bzw. 4.000 Zeichen. Der Inhalt wird als Klartext angezeigt.

| Aufruf relativ zu `/api/v1` | Wirkung |
| --- | --- |
| `GET /users/me/notifications?unreadOnly=true&limit=25&offset=0` | Neueste zuerst. Ohne Filter kommen alle Nachrichten, maximal 100 pro Seite. `readAt: null` bedeutet ungelesen. |
| `GET /users/me/notifications/unread-count` | Anzahl ungelesener Nachrichten als Zahl |
| `PUT /users/me/notifications/{notificationId}/read` | Mit `{"read":true}` als gelesen markieren oder mit `{"read":false}` zurücksetzen |
| `PUT /users/me/notifications/read` | Alle ungelesenen Nachrichten als gelesen markieren |
| `DELETE /users/me/notifications/{notificationId}` | Nachricht dauerhaft entfernen |

Änderungen und Löschungen liefern bei Erfolg HTTP 204. Bei einer fremden oder unbekannten Nachrichten-ID erhältst du HTTP 404.

## Kursalarme

Mit einer Sitzung oder einem persönlichen Schlüssel kannst du die [Kursalarme](usage.md#kursalarme) des eigenen Kontos verwalten. Alle Pfade sind relativ zu `/api/v1`.

| Aufruf | Wirkung |
| --- | --- |
| `GET /users/me/price-alerts/quotes?instrumentId=example` | Währungen mit letztem Kurstag, Schlusskurs und 52-Wochen-Hoch. Fehlende Werte sind `null`. |
| `GET /users/me/price-alerts` | Aktive Alarme zuerst. `triggeredAt` ist bis zur Auslösung `null`. `quote` enthält den zuletzt geprüften oder auslösenden Kurs. |
| `POST /users/me/price-alerts` | Erstellt einen eigenständigen Alarm, prüft den letzten Schlusskurs und liefert den Alarm mit HTTP 201. |
| `PUT /users/me/price-alerts/{alertId}` | Ersetzt die Einstellungen eines aktiven Alarms desselben Instruments und prüft erneut. Bereits ausgelöste Alarme liefern HTTP 409. |
| `DELETE /users/me/price-alerts/{alertId}` | Entfernt den Alarm mit HTTP 204. Die Nachricht bleibt erhalten. |

Für POST und PUT verwende die Instrument-ID aus dem Core-Katalog und eine der angebotenen Kurswährungen. Das folgende Beispiel setzt einen Drawdown von 15 Prozent.

```json
{"instrumentId":"example","currency":"EUR","rule":"DRAWDOWN","threshold":"15"}
```

Für `DRAWDOWN` muss der Prozentsatz größer als 0 und kleiner als 100 sein. Für `AT_OR_ABOVE` und `AT_OR_BELOW` ist `threshold` ein positiver Preis in der gewählten Währung. Werte werden als Dezimalstrings mit Punkt übertragen. Jeder POST legt einen weiteren Alarm an.

## Katalog pflegen

Für jede Sammlung gelten dieselben Methoden. `GET` listet die Einträge auf, `POST` legt einen Eintrag an und liefert `201` mit `Location`. Auf der URL eines Eintrags liest `GET` den Datensatz, `PUT` ersetzt seine bearbeitbaren Felder und `DELETE` entfernt ihn mit `204`. Für Änderungen benötigst du eine Admin-Sitzung oder ein Admin-Token. Alle Codes bleiben beim Bearbeiten unverändert und müssen im Pfad und JSON übereinstimmen.

| Sammlung | Schlüssel im Pfad | Eingabefelder |
| --- | --- | --- |
| `/catalog/currencies` | Währungscode, z. B. `EUR` | `code`, `name`, optional `symbol` |
| `/catalog/countries` | Ländercode, z. B. `DE` | `code`, `name` |
| `/catalog/sectors` | Sektorcode | `code`, `name` |
| `/catalog/industries` | Branchencode | `code`, `name`, optional `sectorCode` |
| `/catalog/providers` | Anbietercode | `code`, `name` |
| `/catalog/exchanges` | Börsencode | `code`, optional `name` und vierstelliger `mic` |
| `/catalog/organizations` | Vom Server vergebene UUID | `name`, optional `countryCode`, `industryCode`, `description`, `secCik` |
| `/catalog/instruments` | `instrument.id` | `instrument` mit den Stammdaten, optional `issuerId` und weitere Profilfelder |

Das folgende Beispiel liest den Euro und sucht Instrumentenprofile. Mit einem Admin-Token kannst du anschließend eine Gesellschaft anlegen und über ihre UUID mit einem Instrument verknüpfen. Die Schreibaufrufe sind für eine Testinstanz gedacht.

```bash
stockify_request "$api/catalog/currencies/EUR" | jq .
stockify_request "$api/catalog/instruments?q=beispiel&limit=10" | jq '.items'
issuer_id=$(stockify_request --json '{"name":"Beispiel AG","countryCode":"DE"}' \
  "$api/catalog/organizations" | jq -er '.id')
profile=$(jq -n --arg id "$issuer_id" '{
  issuerId: $id,
  instrument: {id:"beispiel-ag", name:"Beispiel AG", symbol:"BSP", kind:"STOCK", currency:"EUR"}
}')
stockify_request --json "$profile" "$api/catalog/instruments" | jq .
```

Änderungen an einer Gesellschaft betreffen alle verknüpften Instrumente. Wer im Instrumentenprofil nur die `issuerId` übergibt, übernimmt die vorhandenen Gesellschaftsdaten. Für die Pflege der Gesellschaft selbst verwende `PUT /catalog/organizations/{id}`. Dabei werden ausgelassene optionale Felder geleert. `PUT /catalog/instruments/{id}` liefert `204`, die übrigen Katalogressourcen liefern nach `PUT` den aktualisierten Eintrag.

Bereits verwendete Stammdaten lassen sich erst löschen, wenn keine geschützten Verknüpfungen mehr bestehen. Stockify antwortet bei Konflikten mit `409`. Die Standardwährung EUR und die eingebauten Anbieter MANUAL, SEC und EODHD bleiben erhalten.

Die kompakte Marktsicht unter `/instruments` enthält Kurs- und Bewertungsdaten. `dailyChangePct` misst die prozentuale Änderung zum vorherigen verfügbaren Schlusskurs in derselben Währung. Die Marktsicht zeigt `close` in heutiger Stückelung und rechnet Splits aus dem Tagesvergleich heraus. Fehlt der Vergleichskurs, ist der Wert `null`. Für vollständige Profile nutze `/catalog/instruments`. Beide Sichten beziehen sich auf dieselbe Instrumenten-ID. `GET /catalog/references` liefert die Auswahllisten der Weboberfläche einschließlich historischer Ländernamen ohne Code. Die Sammlung `/catalog/countries` enthält nur Länder mit Code.

`GET /instruments/{instrumentId}/prices` liefert je Handelstag `close` für den gehandelten Schlusskurs, `splitAdjustedClose` für den auf die heutige Stückelung umgerechneten Kurs und `adjustedClose` für den optionalen Anbieterwert einschließlich Dividenden bei EODHD. Die Splitbereinigung berücksichtigt nur bereits wirksame Splits nach dem Kurstag, unabhängig vom abgefragten Datumsbereich. Im Ergebnis eines Instrumentenabrufs zählt `splitsUpserted` neu übernommene Katalogsplits.

Die Depotzusammenfassung liefert je Instrument `assetResults[].splits` mit Datum, Vorbestand und Endbestand des Splitvorgangs. Bei einem rein berechneten Split ist `transactionId` gleich `null`. Nur bei `inCatalog=false` fehlt der Broker-Split noch in der gemeinsamen Kursbereinigung. Die Stichtagsbewertung verwendet die am Stichtag gültigen Stückzahlen und Kurse.

## Unternehmensberichte schreiben

`POST /instruments/{instrumentId}/fundamentals` erwartet eine einzelne Periode in `periods` und eine `expectedRevision`. Verwende `0` für einen neuen Bericht oder einen bisher fehlenden Teil. Beim Bearbeiten gibst du `scope` mit `COMPANY` oder `SHARE` und die zugehörige `companyRevision` oder `shareRevision` aus der Leseantwort an. Übernimm die Revisions-ID als Zeichenkette, um Rundungsfehler zu vermeiden. Fehlende Versionsangaben ergeben `400`. Bei `409` den aktuellen Stand neu laden und die Änderung prüfen.
