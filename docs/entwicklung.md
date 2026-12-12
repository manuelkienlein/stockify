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
| API-Vertrag nach dem Backend-Build prüfen | `npm run api:check` |

Die GitHub-Prüfungen bauen zusätzlich den Compose-Stack und testen unter anderem die Verbindung von der Weboberfläche zur API, den Katalogaustausch und die Wiederherstellung einer Datenbanksicherung. [CI-Workflow](../.github/workflows/ci.yml)

## API-Vertrag ändern

Der Quarkus-Build schreibt die OpenAPI-Beschreibung nach `backend/target/openapi/openapi.json`. Nach einer Änderung an den REST-Modellen erzeugst du die Version für das Frontend neu und prüfst die Aufrufer.

```bash
mvn -Pquality -f backend/pom.xml clean verify
npm run api:generate
npm run api:check
npm run typecheck
```

Die generierten [TypeScript-Typen](../app/shared/api/generated/stockify.ts) gehören mit der API-Änderung ins Repository. Der [Generator](../scripts/generate-api.mjs) verarbeitet die von Stockify verwendeten OpenAPI-Schemas und Query-Parameter. Dezimalwerte bleiben Strings. Markiere Felder mit möglichem Nullwert im Backend durch `@Schema(nullable = true)`. Für Formulare und die Anzeige können die Fachmodule gezielt abgeleitete Typen definieren.

## Modulgrenzen

Stockify bleibt ein modularer Monolith. Die Java-Pakete unter [de.stockify](../backend/src/main/java/de/stockify/) trennen Buchungen und Importe (`ledger`), Depotbewertung und Berichte (`portfolio`), Katalog, Kurse, Unternehmensdaten, Synchronisation, Watchlist und Katalogaustausch. [ModuleDependenciesTest](../backend/src/test/java/de/stockify/ModuleDependenciesTest.java) prüft Paketabhängigkeiten und direkte JDBC-Zugriffe in REST-Ressourcen. Das Maven-Profil `quality` ergänzt die Prüfung von Leerzeichen und Dateiende mit Spotless.

Im Frontend bleiben die Routen unter `app/pages`. Fachliche Komponenten, Composables und Datenzugriffe stehen in `app/features`. Nuxt registriert die Komponentenverzeichnisse in [nuxt.config.ts](../nuxt.config.ts). Neue Feature-Verzeichnisse mit Komponenten dort ergänzen. Gemeinsame Infrastruktur und Datenmodelle liegen unter `app/shared`.

## Daten laden und aktualisieren

Die Übersicht lädt die Depotbewertung, Buchungssummen, die letzten vier Buchungen, die Watchlist und nur benötigte Instrumente. Nach einer Buchung aktualisiert sie die Depotdaten und lädt fehlende Instrumente nach. Eine Änderung der Watchlist wird erst nach Bestätigung durch das Backend lokal übernommen. Beim Abmelden oder Kontowechsel werden Depot- und Katalogdaten verworfen.

Das Transaktionsbuch lädt zehn Zeilen je Seite. Der CSV-Export läuft in ursprünglicher Buchungsreihenfolge über alle Seiten derselben Filterauswahl. Steuern lädt die Buchungen des gewählten Jahres, die Detailansicht die des gewählten Instruments. Die globale Suche fragt bis zu sieben Vorschläge ab. Für den Katalogvergleich, die Watchlist-Auswahl und die Zuordnung beim Import steht ein separat geladener Katalog zur Verfügung.
