# Lokal entwickeln

Für die Arbeit am Frontend kannst du Nuxt mit Hot Reload auf dem Host ausführen. Die folgenden Befehle laufen im Projektordner. Verwende Node.js 24 LTS ab 24.15 und Docker Compose.

```bash
docker compose up -d --build db backend
npm ci
npm run quality:install
npm run dev
```

Falls die Compose-Weboberfläche bereits läuft, gibt `docker compose stop frontend` deren Port frei. Öffne anschließend die von Nuxt ausgegebene URL. Der Entwicklungsserver leitet API-Anfragen standardmäßig an `http://127.0.0.1:8080` weiter. Bei geändertem Backend-Port setze `NUXT_BACKEND_BASE` auf die entsprechende Adresse.

| Prüfung | Befehl |
| --- | --- |
| ESLint und Vue-Regeln | `npm run lint` |
| Prettier prüfen oder anwenden | `npm run format:check` oder `npm run format` |
| Frontend-Tests | `npm test` |
| TypeScript und Vue | `npm run typecheck` |
| Produktionsbuild der Weboberfläche | `npm run build` |
| Backend-Tests und Build (JDK 25 und Maven) | `mvn -Pquality -f backend/pom.xml verify` |
| Generierten API-Client prüfen | `npm run api:check` |

Die GitHub-Prüfungen bauen zusätzlich den Compose-Stack und testen unter anderem die Verbindung von der Weboberfläche zur API, den Katalogaustausch und die Wiederherstellung einer Datenbanksicherung. [CI-Workflow](../.github/workflows/ci.yml)

## Browser-URLs

Nuxt erzeugt die Seiten aus `app/pages`. Verwende englische, kleingeschriebene Pfade mit Bindestrichen für mehrteilige Namen. Die Beschriftungen in der Oberfläche bleiben deutsch. Für Links und Navigation stehen die Pfade in [page-paths.ts](../app/shared/utils/page-paths.ts). Übergib Instrumenten-IDs unkodiert an die dortigen Funktionen.

| Bereich | Browserpfade |
| --- | --- |
| Übersicht und Anmeldung | `/`, `/login`, `/register` |
| Depot | `/portfolio/positions`, `/portfolio/transactions`, `/portfolio/taxes` |
| Auswertungen | `/analytics/performance`, `/analytics/annual-reports?year=2025#details` |
| Research und Watchlist | `/research`, `/research/:id`, `/watchlist` |
| Persönliche Einstellungen | `/settings/account`, `/settings/api-keys` |
| Benutzer und Instrumente | `/admin/users`, `/admin/instruments`, `/admin/instruments/new`, `/admin/instruments/:id/edit` |
| Datenverwaltung | `/admin/import-export`, `/admin/market-data`, `/admin/data-sync`, `/admin/instrument-mappings` |

Auf der Transaktionsseite öffnen `?action=new` und `?action=import` den jeweiligen Dialog. Beim Schließen entfällt nur der Aktionsparameter. Bei Umbenennungen die Weiterleitungen in [router.options.ts](../app/router.options.ts) und die [Tests für bestehende Links](../tests/page-paths.test.ts) ergänzen. Die Zugriffsprüfung gilt für die Zielseite.

## API-Vertrag ändern

Für eine neue Funktion zuerst den [OpenAPI-Vertrag](../backend/src/main/resources/META-INF/openapi.json) ändern. Quarkus liefert ihn direkt unter `/q/openapi` aus. Der [Generator](../scripts/generate-api.mjs) liest dieselbe Datei und funktioniert ohne laufendes Backend und ohne Maven-Build.

1. Methode, Ressourcenpfad und eindeutige `operationId` festlegen. Parameter, Medientypen, Statuscodes, Antworten, `security` und die benötigte Rolle dokumentieren. Mit `required` die Anwesenheit eines Feldes und mit dem JSON-Typ `null` seine möglichen Werte beschreiben.
2. `npm run api:generate` ausführen. Die [generierten Operationen und Typen](../app/shared/api/generated/stockify.ts) mit dem Vertrag einchecken. Nuxt verwendet `createApiClient` aus [http.ts](../app/shared/api/http.ts), etwa `api('listPrices', { path: { instrumentId }, query: { limit: 50 } })`.
3. Quarkus-Ressource und Fachlogik implementieren. Neue Ressourcen sind ohne `@TokenAccess` auf Sitzungen beschränkt. Für private Depots den Pfadparameter `portfolioId` verwenden. `ApiAccess` prüft darüber die Eigentümerschaft. Bei Admin-Funktionen zusätzlich `account.requireAdmin()` aufrufen.
4. Bei Änderungen die Nuxt-Aufrufer, HTTP-Tests und die [Umstellung für externe Clients](api.md#bestehende-clients-umstellen) gemeinsam aktualisieren. In der aktuellen v1 gibt es keine veralteten Routen. Die Vertragstests prüfen auch die vollständigen CRUD-Operationen der verwalteten Ressourcen.

```bash
npm run api:check
npm run typecheck
npm test
mvn -Pquality -f backend/pom.xml clean verify
```

[ApiContractTest](../backend/src/test/java/de/stockify/ApiContractTest.java) gleicht die kompilierten Ressourcen und Java-Datenklassen mit den dokumentierten Operationen ab. Die HTTP-Prüfungen im [Smoke-Test](../backend/scripts/check-api.mjs) kontrollieren den veröffentlichten Vertrag, Berechtigungen, Fehlerformat und ausgewählte Statuscodes in einer isolierten Datenbank. [Beispiele für externe Clients](api.md)

## Modulgrenzen

Stockify bleibt ein modularer Monolith. Die Java-Pakete unter [de.stockify](../backend/src/main/java/de/stockify/) trennen Buchungen und Importe (`ledger`), Depotbewertung und Berichte (`portfolio`), Katalog, Kurse, Unternehmensdaten, Synchronisation, Watchlist und Katalogaustausch. [ModuleDependenciesTest](../backend/src/test/java/de/stockify/ModuleDependenciesTest.java) prüft Paketabhängigkeiten und direkte JDBC-Zugriffe in REST-Ressourcen. Das Maven-Profil `quality` ergänzt die Prüfung von Leerzeichen und Dateiende mit Spotless.

Im Frontend bleiben die Routen unter `app/pages`. Fachliche Komponenten, Composables und Datenzugriffe stehen in `app/features`. Nuxt registriert die Komponentenverzeichnisse in [nuxt.config.ts](../nuxt.config.ts). Neue Feature-Verzeichnisse mit Komponenten dort ergänzen. Gemeinsame Infrastruktur und Datenmodelle liegen unter `app/shared`.

## Daten laden und aktualisieren

Die Übersicht lädt die Depotbewertung, Buchungssummen, die letzten vier Buchungen, die Watchlist und nur benötigte Instrumente. Nach einer Buchung aktualisiert sie die Depotdaten und lädt fehlende Instrumente nach. Eine Änderung der Watchlist wird erst nach Bestätigung durch das Backend lokal übernommen. Beim Abmelden oder Kontowechsel werden Depot- und Katalogdaten verworfen.

Das Transaktionsbuch lädt zehn Zeilen je Seite. Der CSV-Export läuft in ursprünglicher Buchungsreihenfolge über alle Seiten derselben Filterauswahl. Steuern lädt die Buchungen des gewählten Jahres, die Detailansicht die des gewählten Instruments. Die globale Suche fragt bis zu sieben Vorschläge ab. Für den Katalogvergleich, die Watchlist-Auswahl und die Zuordnung beim Import steht ein separat geladener Katalog zur Verfügung.
