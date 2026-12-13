# Stockify an externe Systeme anbinden

Die API ist lokal unter `http://127.0.0.1:8080/api/v1` erreichbar. Der [OpenAPI-Vertrag](../backend/src/main/resources/META-INF/openapi.json) enthält bereits den Präfix `/api/v1`. Wer daraus einen Client generiert, setzt als Serveradresse nur Host und Port. Bei laufendem Backend stehen [OpenAPI als JSON](http://127.0.0.1:8080/q/openapi?format=json) und [Swagger UI](http://127.0.0.1:8080/q/swagger-ui/) bereit.

## Ein Token ausstellen

Unter **Einstellungen → API-Schlüssel** kannst du ein persönliches Token [direkt in Stockify erstellen](nutzung.md#api-schlüssel). Melde dich zur Einrichtung einmal mit einem bestehenden Konto an. Nutze außerhalb des lokalen Rechners HTTPS. Bewahre das Token im Secret Store der Integration auf und verwende für jedes System ein eigenes Token.

Das folgende Beispiel läuft mit Bash, curl und jq. Es fragt das Passwort verdeckt ab, legt ein Token mit Benutzerrechten für 30 Tage an und beendet die Anmeldesitzung. Der geheime Wert bleibt in der Shell-Variablen `token`. Die Ausgabe enthält nur die Kennung für den späteren Widerruf.

```bash
set -euo pipefail
api=http://127.0.0.1:8080/api/v1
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

Für eine individuelle Tageszahl unterstützt die API weiterhin `expiresInDays` von 1 bis 365. Die Kombination mit `lifetime` sowie unbekannte Felder führen zu HTTP 400. Fordert ein Benutzer ohne Adminrechte die Rolle `ADMIN` an, antwortet die API mit HTTP 403.

Ein Token bleibt nach dem Abmelden bis zum Ablauf oder Widerruf gültig. Mit dem Sitzungscookie zeigen `GET /users/me/access-tokens` und `GET /users/me/access-tokens/{tokenId}` auch abgelaufene Tokens an. Ein Zugriffsversuch mit einem abgelaufenen Token ergibt HTTP 401. `DELETE /users/me/access-tokens/{tokenId}` mit dem Header `X-Stockify-Request: 1` widerruft ein aktives Token oder entfernt einen abgelaufenen Eintrag und liefert `204`. Zur Rotation zuerst ein neues Token ausstellen, die Integration umstellen und dann das alte widerrufen.

## Depot und Buchungen abrufen

Mit dem Token aus dem Beispiel kannst du ohne Sitzungscookie das Standarddepot lesen. Die Funktion gibt den Header über die Standardeingabe an curl weiter. So bleibt das Token aus der Prozessliste.

```bash
stockify_request() {
  printf 'Authorization: Bearer %s\n' "$token" | curl -fsS -H @- "$@"
}
portfolio=$(stockify_request "$api/users/me" | jq -er '.portfolioId')
stockify_request "$api/portfolios/$portfolio/summary" | jq '{asOf, currency, totalValue}'
stockify_request "$api/portfolios/$portfolio/transactions?limit=100&offset=0" | jq .
```

- Weitere eigene Depots liefert `GET /portfolios`. Für fremde Depot-IDs antwortet der Server mit `404`.
- Seiten mit `items`, `total`, `offset` und `limit` ab Offset 0 laden. Den Offset um die tatsächlich gelesene Anzahl erhöhen und bei einer leeren Seite oder Erreichen von `total` aufhören. Das Limit liegt zwischen 1 und 1.000. Die Importliste liefert ein Array und endet bei einer kürzeren Seite.
- Daten im Format `YYYY-MM-DD` angeben. Beide Grenzen eines Zeitraums sind inklusive. Geldbeträge, Kurse und Stückzahlen als Dezimalstrings mit Punkt verarbeiten. Ein unbekannter Wert wie `totalValue: null` ist von null Euro zu unterscheiden.
- Bei Bearer-Anfragen genügt `Authorization: Bearer …`. Ein vorhandener Authorization-Header hat Vorrang vor Cookies. Ungültige Tokens führen zu `401`, fehlende Rechte zu `403`. Die Endpunkte unter `/instruments/{instrumentId}/market-sync` akzeptieren ausschließlich den separat konfigurierten `STOCKIFY_MARKET_SYNC_KEY`.

## Eine Buchung übertragen

Für diesen Aufruf genügen Benutzerrechte. Das Beispiel erzeugt eine echte Einzahlung und gehört in ein Testdepot.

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

Für mehrere Buchungen prüft `POST /portfolios/{portfolioId}/import-previews` den normalisierten JSON-Stapel. `POST /portfolios/{portfolioId}/imports` verarbeitet denselben Stapel. Über die zurückgegebene `batchId` lässt sich mit `GET /portfolios/{portfolioId}/imports/{id}` der Status lesen. Für Marktdaten gibt es auch den [CSV- und ZIP-Austausch](../backend/README.md#katalog-zwischen-instanzen-übertragen).

## Längere Abrufe und Fehler

`POST /admin/market-data/runs` startet einen Sammelabruf mit `202 Accepted`. Frage die URL aus `Location` ab, solange `state` den Wert `RUNNING` hat. Prüfe danach `outcomes` pro Instrument. Jede Instanz hält nur ihren letzten Lauf im Arbeitsspeicher. Wenn der Lauf ersetzt wurde oder der Prozess neu gestartet ist, liefert diese ID `404`. Die Übersicht unter `GET /admin/market-data` enthält den aktuellen Stand.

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

Clients entscheiden anhand des HTTP-Status und des Medientyps. Der Text in `detail` dient der Anzeige. Bei `429` den nächsten Versuch verzögern. Für den älteren Marktabgleich liefert `POST /instruments/{instrumentId}/market-sync` bei Fehlern im Lauf weiterhin ein JSON-Objekt mit `state` und `failure`.

## Konten und Sitzungen

Alle Pfade in diesem Abschnitt sind relativ zu `/api/v1`. Wer sich selbst registriert, erhält direkt eine Sitzung. Ein Admin kann dagegen mehrere Konten anlegen und bleibt dabei selbst angemeldet.

| Vorgang | Aufruf | Verhalten |
| --- | --- | --- |
| Registrierung | `POST /registrations` | E-Mail und Passwort angeben. Das erste Konto erhält `ADMIN`, weitere erhalten `USER`. |
| Anmeldung | `POST /sessions` | Erstellt eine Sitzung und ersetzt ein mitgesendetes altes Sitzungscookie. |
| Sitzung prüfen oder beenden | `GET` oder `DELETE /sessions/current` | Gilt für das Sitzungscookie. |
| Eigenes Konto lesen | `GET /users/me` | Mit Sitzung oder persönlichem Token möglich. |
| Eigenes Passwort ändern | `PUT /users/me/password` | Erfordert Sitzungscookie, `X-Stockify-Request: 1` und die JSON-Felder `currentPassword` und `newPassword` (12 bis 128 Zeichen). Bei Erfolg liefert die API `204` mit einem neuen Sitzungscookie. Alle bisherigen Sitzungen enden. Persönliche Tokens bleiben gültig. |
| Nutzer auflisten | `GET /users?offset=0&limit=100` | Liefert ein nach E-Mail sortiertes Array mit bis zu 1.000 Einträgen pro Seite. |
| Nutzer anlegen | `POST /users` | Erwartet `email`, `password` mit 12 bis 128 Zeichen und optional `role`. Standard ist `USER`. Antwort mit `201` und `Location`, ohne Sitzung für den neuen Nutzer. |
| Nutzer lesen | `GET /users/{userId}` | Liefert UUID, E-Mail, Rolle und ID des Standarddepots. |
| Nutzer bearbeiten | `PUT /users/{userId}` | Erwartet E-Mail und Rolle, etwa `{"email":"team@example.org","role":"USER"}`. Das Passwort bleibt erhalten. Bei einer Änderung verfallen alle Sitzungen und Tokens des betroffenen Kontos. |
| Nutzer löschen | `DELETE /users/{userId}` | Löscht ein ungenutztes Konto mit seinem leeren Standarddepot. Weitere Depots, Buchungen, Importe, Watchlist-Einträge oder Protokollverweise verhindern die Löschung mit `409`. |

Für die Verwaltung anderer Konten ist eine Admin-Sitzung oder ein Admin-Token erforderlich. Damit lassen sich auch Administratoren anlegen. Schütze dieses Token wie einen Administratorzugang. Eigene Kontoänderungen und Selbstlöschung sind über die Verwaltung gesperrt. Die Verwaltungsrechte geben keinen direkten Zugriff auf fremde Depots.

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

Bereits verwendete Stammdaten lassen sich erst löschen, wenn keine geschützten Verknüpfungen mehr bestehen. Stockify antwortet bei Konflikten mit `409`. Die Basiswährung EUR und die eingebauten Anbieter MANUAL, SEC und EODHD bleiben erhalten.

Die kompakte Marktsicht unter `/instruments` enthält Kurs- und Bewertungsdaten. Für vollständige Profile nutze `/catalog/instruments`. Beide Sichten beziehen sich auf dieselbe Instrumenten-ID. `GET /catalog/references` liefert die Auswahllisten der Weboberfläche einschließlich historischer Ländernamen ohne Code. Die Sammlung `/catalog/countries` enthält nur Länder mit Code.

## Bestehende Clients umstellen

Die alten Routen wurden entfernt. Die Webanwendung verwendet das HttpOnly-Cookie `stockify_session` und sendet bei schreibenden Anfragen einschließlich Anmeldung und Registrierung den Header `X-Stockify-Request: 1`. Die folgenden Pfade sind relativ zu `/api/v1`. Für die letzten sechs Zeilen steht `{depot}` für `/portfolios/{portfolioId}`.

| Bisher | Jetzt |
| --- | --- |
| `POST /auth/register` oder öffentliche Registrierung über `POST /users` | `POST /registrations` |
| `POST /auth/login` | `POST /sessions` mit `201` |
| `GET /auth/me` | `GET /users/me` |
| `POST /auth/logout` | `DELETE /sessions/current` |
| `POST /admin/market-data/run` | `POST /admin/market-data/runs` mit `202` |
| `GET /admin/market-data/run` | `GET /admin/market-data/runs/{runId}` oder Übersicht unter `GET /admin/market-data` |
| `POST /catalog/instruments/{id}` | `POST /catalog/instruments` mit `201` |
| `POST /catalog/instruments/{id}/resolve` | `POST /catalog/instruments/{id}/identifier-mappings` |
| `POST /catalog/instruments/{id}/sync` | `POST /catalog/instruments/{id}/sync-runs` |
| `PUT /instruments/{id}/fundamentals` | `POST /instruments/{id}/fundamentals` |
| `POST /instruments/{id}/fundamentals/import-preview` | `POST /instruments/{id}/fundamentals/import-previews` |
| `POST /instruments/{id}/fundamentals/import` | `POST /instruments/{id}/fundamentals/imports` |
| `POST {depot}/corporate-actions/{id}/apply` | `PUT {depot}/corporate-actions/{id}/booking` |
| `POST {depot}/transactions/foreign` | `POST {depot}/foreign-transactions` mit `201` |
| `POST {depot}/transactions/{id}/void` | `POST {depot}/transactions/{id}/cancellations` |
| `POST {depot}/imports/preview` | `POST {depot}/import-previews` |
| `POST {depot}/imports/upload` | `POST {depot}/uploads` mit `201` |
| `POST {depot}/pending-imports/{id}/resume` | `POST {depot}/imports/{id}/attempts` |
