# Lokal entwickeln

[Dokumentation](README.md) · [Mitwirken](../CONTRIBUTING.md) · [Architektur](architecture.md) · [Prüfungen](#prüfungen) · [Integrationstests](#integrationstests)

## Welche Werkzeuge brauche ich?

Wähle die Zeile für deine Aufgabe. Für den kompletten Start in Containern genügt Docker. Bei der Arbeit an einem einzelnen Dienst kannst du die übrigen Komponenten in Compose laufen lassen.

| Aufgabe | Werkzeuge auf dem Rechner | Einstieg |
| --- | --- | --- |
| Anwendung aus dem Quellcode starten | Docker mit Compose ab v2, Linux-Container | [Lokaler Stack](#lokaler-stack) |
| Web mit automatischem Neuladen | Node.js 24 LTS ab 24.15, npm, laufender Core | [Web starten](#web-starten) |
| Core mit automatischem Neuladen | JDK 25, Maven und PostgreSQL 17 | [Core starten](#core-starten) |
| Go-Dienst entwickeln | Go gemäß [go.mod](../market-data/go.mod), PostgreSQL 17 für den Betrieb und Datenbanktests | [Market Data starten](#market-data-starten) |
| Compose-Vorlagen testen | Python 3 und Docker Compose, kein laufender Container erforderlich | [Prüfungen](#prüfungen) |

Die Beispiele beginnen im Hauptverzeichnis, wenn kein anderer Ordner angegeben ist. Die Shell-Beispiele mit `read -rsp` verwenden Bash. Lege für Compose eine `.env` nach [.env.example](../.env.example) mit `STOCKIFY_DB_PASSWORD` an. Behalte das Passwort eines bestehenden Volumes bei. Hinweise für frühere Installationen stehen unter [Umstieg](installation.md#umstieg-von-frontend-und-backend-auf-web-und-core).

## Lokaler Stack

Die Entwicklungsdatei ergänzt die [Release-Konfiguration](../compose.yaml) um lokale Build-Kontexte und Ports. Die lokal gebauten Images tragen das Tag `dev`. Du brauchst keinen Zugriff auf die Stockify-Registry. Mit [`COMPOSE_FILE` in der `.env`](configuration.md#startart-und-ports) kannst du dir die beiden `-f`-Angaben sparen.

```sh
docker compose -f compose.yaml -f compose.dev.yaml up --build --wait
curl -fsS http://127.0.0.1:3000/backend/q/health/ready
```

Bei `UP` erreichst du die [Oberfläche](http://localhost:3000) und die [direkte Core-API](http://127.0.0.1:8080/q/swagger-ui/). Bei Änderungen am Code wiederhole den Build. Für automatisches Neuladen starte [einzelne Dienste lokal](#einzelne-dienste-ohne-compose).

Für [Market Data](../market-data/README.md) setze zusätzlich `MARKET_DATA_API_KEY` in der `.env` im Hauptverzeichnis. Für den [Abruf aus Core](installation.md#core-mit-market-data-verbinden) ergänze die beiden Core-Variablen. Mit `compose.dev.yaml` verwenden Core und Market Data denselben PostgreSQL-Benutzer `stockify` und dasselbe `STOCKIFY_DB_PASSWORD`. In deinem Datenbank-Client erreichst du beide Datenbanken über `localhost:5432` oder den konfigurierten `STOCKIFY_DB_PORT`. Wähle als Datenbank `stockify` für Core und `marketdata` für den Go-Dienst.

```sh
docker compose -f compose.yaml -f compose.dev.yaml --profile market-data up --build --wait
curl -fsS http://127.0.0.1:8081/health
```

Der Start legt die Datenbank `marketdata` bei Bedarf an. Vorhandene Datenbanken und Rollen bleiben erhalten. Die gemeinsame Rolle hat Administratorrechte auf dem PostgreSQL-Server. Verwende für das [Self-Hosting](installation.md#market-data-aktivieren) ein eigenes Volume mit der dort vorgesehenen separaten Rolle. Eine in der Entwicklung neu angelegte Datenbank gehört `stockify` und wird beim Wechsel zur Release-Konfiguration nicht automatisch umgeschrieben.

Mit dem zusätzlichen Argument `market-data` am Ende des Startbefehls laufen nur der Go-Dienst und seine Abhängigkeiten. Den eigenständigen Stack unter `market-data/` kannst du unabhängig davon starten. Bei gleichzeitigem Betrieb braucht einer der beiden Dienste einen anderen `MARKET_DATA_PORT`.

**Stoppen.** Verwende nach der Arbeit `docker compose -f compose.yaml -f compose.dev.yaml down`. Mit aktiviertem Profil verwende `docker compose -f compose.yaml -f compose.dev.yaml --profile market-data down`. Die Daten bleiben im Volume erhalten.

## Einzelne Dienste ohne Compose

Die `.env` im Hauptverzeichnis konfiguriert Compose. Gib direkt gestarteten Prozessen nur die jeweils benötigten Werte mit. Hostports gelten für Zugriffe vom Rechner aus, Dienstnamen wie `core` oder `db` nur im Compose-Netz.

| Verbindung | Lokal | Im gemeinsamen Compose-Netz |
| --- | --- | --- |
| Nuxt → Core (`NUXT_BACKEND_BASE`) | `http://127.0.0.1:8080` | `http://core:8080` |
| Core → PostgreSQL (`STOCKIFY_JDBC_URL`) | `jdbc:postgresql://127.0.0.1:5432/stockify` | `jdbc:postgresql://db:5432/stockify` |
| Core → Market Data (`STOCKIFY_MARKET_DATA_URL`, optional) | `http://127.0.0.1:8081` | `http://market-data:8080` |

### Web starten

Für Hot Reload starte nur PostgreSQL und Core. Falls Web bereits im Container läuft, gib den Port zuerst mit `docker compose -f compose.yaml -f compose.dev.yaml stop web` frei.

```sh
docker compose -f compose.yaml -f compose.dev.yaml up --build --wait db core
cd web
npm ci
npm run dev
```

Bei `STOCKIFY_API_PORT=9080` starte Nuxt mit `NUXT_BACKEND_BASE=http://127.0.0.1:9080 npm run dev`. Der Browser verwendet weiterhin `/backend`. [Nuxt-Konfiguration](../web/nuxt.config.ts)

### Core starten

Wenn bereits ein Core-Container läuft, stoppe ihn zuerst mit `docker compose -f compose.yaml -f compose.dev.yaml stop core`. Das folgende Bash-Beispiel startet PostgreSQL und fragt das vorhandene Passwort aus `.env` verdeckt ab. Es setzt die Standardports voraus. Die Variable gilt nur im Unterprozess.

```bash
docker compose -f compose.yaml -f compose.dev.yaml up --wait db
(
  set -e
  read -rsp 'Datenbankpasswort: ' STOCKIFY_DB_PASSWORD
  printf '\n'
  export STOCKIFY_DB_PASSWORD
  cd core
  mvn quarkus:dev
)
```

Prüfe in einem zweiten Terminal mit `curl -fsS http://127.0.0.1:8080/q/health/ready` die Verbindung. Der lokal gestartete Webserver nutzt dieses Ziel standardmäßig. Bei abweichendem Datenbankport setze auch `STOCKIFY_JDBC_URL`. Die [Anwendungseinstellungen](../core/src/main/resources/application.properties) verwenden lokal `STOCKIFY_HTTP_HOST=127.0.0.1`, `STOCKIFY_HTTP_PORT=8080` und `STOCKIFY_DB_USER=stockify`. Bei einer Verbindung zu Market Data gib auch den Leseschlüssel `STOCKIFY_MARKET_DATA_API_KEY` mit.

### Market Data starten

Das [Go-Programm](../market-data/README.md#entwicklung-und-tests) erwartet `DATABASE_URL` und die Prozessvariablen aus dem [eigenständigen Betrieb](configuration.md#zugänge-und-dateien-des-go-dienstes). Mit `--config` wählst du die YAML-Datei. Der Startordner `init/` liegt beim direkten Aufruf neben dieser Datei.

Für eine schnelle Prüfung der Konfiguration ohne Datenbank oder Anbieterzugriff genügt der folgende Aufruf. Bei Erfolg erscheint `Valid configuration`.

```sh
(cd market-data && go run ./cmd/market-data validate-config)
```

## Prüfungen

Die Befehle laufen im Hauptverzeichnis. Für die Webprüfungen zuerst `npm --prefix web ci` ausführen.

| Prüfung | Befehl |
| --- | --- |
| Compose-Vorlagen und Standardeinstellungen mit Testwerten, ohne laufende Container | `python3 tests/integration/test_configuration.py -v` |
| ESLint und Vue-Regeln | `npm --prefix web run lint` |
| Prettier prüfen oder anwenden | `npm --prefix web run format:check` oder `npm --prefix web run format` |
| Frontend-Tests | `npm --prefix web test` |
| TypeScript und Vue | `npm --prefix web run typecheck` |
| Produktionsbuild der Weboberfläche | `npm --prefix web run build` |
| Core-Tests ohne Anwendungsstart | `mvn -f core/pom.xml test` |
| Core-Tests, Formatprüfung und Build | `mvn -Pquality -f core/pom.xml verify` |
| Market Data (Go ab 1.26.12) | `(cd market-data && go vet ./... && go test -race ./... && go run ./cmd/market-data validate-config)` |
| Market Data als eigenständiger Dienst mit PostgreSQL 17, CLI und HTTP-API | `python3 tests/integration/test_deployment.py -v Standalone` |
| Generierten API-Client prüfen | `npm --prefix web run api:check` |

Der [CI-Workflow](../.github/workflows/ci.yml) übergibt das mit `mvn verify` gebaute Verzeichnis `core/target/quarkus-app` als Artefakt an den Integrationsjob. Dieser baut das Core-Image über das Docker-Ziel `prebuilt` ohne weiteren Zugriff auf Maven Central. Der lokale Compose-Build kompiliert Core weiterhin aus dem Quellcode. Beide Wege verwenden dieselbe Java-Laufzeit.

Die Integrationstests prüfen unter anderem die Verbindung von der Weboberfläche zur API, den Katalogaustausch und die Wiederherstellung einer Datenbanksicherung.

ESLint und Prettier sind Entwicklungsabhängigkeiten von Web. Die optional integrierte ESLint-Prüfung von Vite ist deaktiviert. Die Versionsvorgabe für `vite-plugin-checker` in [package.json](../web/package.json) lässt den eigenständigen ESLint-Lauf mit dem Vue- und TypeScript-Parser zu.

## Browser-URLs

Nuxt erzeugt die Seiten aus `web/app/pages`. Verwende englische, kleingeschriebene Pfade mit Bindestrichen für mehrteilige Namen. Die Beschriftungen in der Oberfläche bleiben deutsch. Für Links und Navigation stehen die Pfade in [page-paths.ts](../web/app/shared/utils/page-paths.ts). Übergib Instrumenten-IDs unkodiert an die dortigen Funktionen.

| Bereich | Browserpfade |
| --- | --- |
| Übersicht und Anmeldung | `/`, `/login`, `/register` |
| Depot | `/portfolio/positions`, `/portfolio/transactions`, `/portfolio/taxes` |
| Auswertungen | `/analytics/performance`, `/analytics/annual-reports`, `/analytics/annual-reports/2025` |
| Research und Watchlist | `/research`, `/research/:id`, `/watchlist` |
| Kursalarme und Postfach | `/price-alerts`, `/notifications` |
| Persönliche Einstellungen | `/settings/account`, `/settings/api-keys` |
| Benutzer und Instrumente | `/admin/users`, `/admin/instruments`, `/admin/instruments/new`, `/admin/instruments/:id/edit` |
| Datenverwaltung | `/admin/import-export`, `/admin/market-data`, `/admin/data-sync`, `/admin/instrument-mappings` |

Auf der Transaktionsseite öffnen `?action=new` und `?action=import` den jeweiligen Dialog. Beim Schließen entfällt nur der Aktionsparameter. Die [Bereichseinstiege](../web/app/router.options.ts) führen zur jeweiligen Standardseite. Die [Navigationstests](../web/tests/page-paths.test.ts) prüfen Links und Weiterleitungen. Die Zugriffsprüfung gilt für die Zielseite.

## API-Vertrag ändern

### Core und Web

Für eine neue Funktion zuerst den [OpenAPI-Vertrag](../core/src/main/resources/META-INF/openapi.json) ändern. Quarkus liefert ihn direkt unter `/q/openapi` aus. Der [Generator](../web/scripts/generate-api.mjs) liest dieselbe Datei und funktioniert ohne laufendes Backend und ohne Maven-Build.

1. Methode, Ressourcenpfad und eindeutige `operationId` festlegen. Parameter, Medientypen, Statuscodes, Antworten, `security` und die benötigte Rolle dokumentieren. Mit `required` die Anwesenheit eines Feldes und mit dem JSON-Typ `null` seine möglichen Werte beschreiben.
2. `npm --prefix web run api:generate` ausführen. Die [generierten Operationen und Typen](../web/app/shared/api/generated/stockify.ts) mit dem Vertrag einchecken. Nuxt verwendet `createApiClient` aus [http.ts](../web/app/shared/api/http.ts), etwa `api('listPrices', { path: { instrumentId }, query: { limit: 50 } })`.
3. Quarkus-Ressource und Fachlogik implementieren. Neue Ressourcen sind ohne `@TokenAccess` auf Sitzungen beschränkt. Für private Depots den Pfadparameter `portfolioId` verwenden. `ApiAccess` prüft darüber die Eigentümerschaft. Bei Admin-Funktionen zusätzlich `account.requireAdmin()` aufrufen.
4. Bei Änderungen die Nuxt-Aufrufer, HTTP-Tests und die [API-Dokumentation](api.md) gemeinsam aktualisieren. In der aktuellen v1 gibt es keine veralteten Routen. Die Vertragstests prüfen auch die vollständigen CRUD-Operationen der verwalteten Ressourcen.

```bash
npm --prefix web run api:check
npm --prefix web run typecheck
npm --prefix web test
mvn -Pquality -f core/pom.xml clean verify
```

[ApiContractTest](../core/src/test/java/de/stockify/ApiContractTest.java) gleicht die kompilierten Ressourcen und Java-Datenklassen mit den dokumentierten Operationen ab. Die HTTP-Prüfungen im [Smoke-Test](../tests/integration/check-api.mjs) kontrollieren den veröffentlichten Vertrag, Berechtigungen, Fehlerformat und ausgewählte Statuscodes in einer isolierten Datenbank. [Beispiele für externe Clients](api.md)

### Market Data

Der Go-Dienst hat einen [eigenen Vertrag](../market-data/openapi.yaml). Änderungen an seinen Endpunkten betreffen die [HTTP-Handler](../market-data/internal/api/), die [Vertragstests](../market-data/internal/api/contract_test.go) und bei gemeinsam genutzten Antworten den [Java-Client](../core/src/main/java/de/stockify/synchronization/MarketDataClient.java). Der Dienst [bettet die Datei ein](../market-data/contract.go) und prüft darüber die erlaubten Filter und JSON-Eingaben. Baue nach Änderungen das Image neu und prüfe die [Beispiele](../market-data/README.md#rest-api). Der Web-Generator liest ausschließlich den Core-Vertrag.

```sh
(cd market-data && go test ./internal/api -run '^TestOpenAPIResponses$')
mvn -f core/pom.xml -Dtest=MarketDataClientTest test
```

## Schemaänderungen

| Dienst | Migrationen | Wann angewendet? |
| --- | --- | --- |
| Core | [Flyway](../core/src/main/resources/db/migration/) mit `V<Nummer>__<beschreibung>.sql` | Beim Start von Quarkus |
| Market Data | [Goose](../market-data/internal/postgres/migrations/) mit `<Nummer>_<beschreibung>.sql` | Bei `serve` und `sync` |

Core startet mit [V1__init.sql](../core/src/main/resources/db/migration/V1__init.sql). Verwende für die Ersteinrichtung eine leere Datenbank. Datenbanken aus früheren Entwicklungsständen mit anderer Flyway-Historie lassen sich damit nicht aktualisieren. Flyway ergänzt mit [V2__pending_instrument_matches.sql](../core/src/main/resources/db/migration/V2__pending_instrument_matches.sql) den Katalogabgleich für vorgemerkte Importe. [V3__import_match_targets.sql](../core/src/main/resources/db/migration/V3__import_match_targets.sql) ergänzt das Zielinstrument und den Bestätigungsstatus in derselben View. Lege weitere Migrationen mit fortlaufender Versionsnummer im selben Verzeichnis ab.

Lege für Änderungen an einem veröffentlichten Schema die nächste freie Migration im jeweiligen Dienst an. Prüfe sowohl eine leere Datenbank als auch ein Upgrade mit synthetischen Bestandsdaten. Wenn sich das Schema auf [Backups](backup.md) oder den Austausch von Daten auswirkt, aktualisiere die zugehörigen Prüfungen. Änderungen der Go-Startdateien wirken nur beim [Erstimport](../market-data/README.md#einmalige-initialisierung).

## Modulgrenzen

Core ist ein modularer Monolith. Der optionale Go-Dienst hat eine eigene Datenbank und API. Das [Architekturbild](architecture.md) zeigt die Verbindungen und den Datenfluss. Die Java-Pakete unter [de.stockify](../core/src/main/java/de/stockify/) trennen Buchungen und Importe (`ledger`), Depotbewertung und Berichte (`portfolio`), Katalog, Kurse, Unternehmensdaten, Synchronisation, Watchlist und Katalogaustausch. [ModuleDependenciesTest](../core/src/test/java/de/stockify/ModuleDependenciesTest.java) prüft Paketabhängigkeiten und direkte JDBC-Zugriffe in REST-Ressourcen. Das Maven-Profil `quality` ergänzt die Prüfung von Leerzeichen und Dateiende mit Spotless.

Im Frontend bleiben die Routen unter `web/app/pages`. Fachliche Komponenten, Composables und Datenzugriffe stehen in `web/app/features`. Nuxt registriert die Komponentenverzeichnisse in [nuxt.config.ts](../web/nuxt.config.ts). Neue Feature-Verzeichnisse mit Komponenten dort ergänzen. Gemeinsame Infrastruktur und Datenmodelle liegen unter `web/app/shared`.

## Daten laden und aktualisieren

Die Übersicht lädt die Depotbewertung, Buchungssummen, die letzten vier Buchungen, die Watchlist und nur benötigte Instrumente. Nach einer Buchung aktualisiert sie die Depotdaten und lädt fehlende Instrumente nach. Eine Änderung der Watchlist wird erst nach Bestätigung durch das Backend lokal übernommen. Beim Abmelden oder Kontowechsel werden Depot- und Katalogdaten verworfen.

Das Transaktionsbuch lädt zehn Zeilen je Seite. Der CSV-Export läuft in ursprünglicher Buchungsreihenfolge über alle Seiten derselben Filterauswahl. Steuern lädt die Buchungen des gewählten Jahres, die Detailansicht die des gewählten Instruments. Die globale Suche fragt bis zu sieben Vorschläge ab. Für den Katalogvergleich, die Watchlist-Auswahl und die Zuordnung beim Import steht ein separat geladener Katalog zur Verfügung.

## Integrationstests

### Market Data mit PostgreSQL

Für die [Go-Integrationstests](../market-data/README.md#entwicklung-und-tests) setzt die CI `TEST_DATABASE_URL` auf eine eigene PostgreSQL-Instanz. Mit gesetzter Testverbindung vergleicht `(cd market-data && go test -run '^$' -bench=CatalogDelta -benchtime=1x ./cmd/market-data)` den gesamten Katalog mit einem Einzelupdate bei 10.000 Instrumenten und einer Million Kursen. Der separate Test `Standalone` aus der Tabelle startet die Container selbst. Er braucht nur Docker Compose und Python 3 mit der Standardbibliothek.

### Core mit eigener Testdatenbank

Für die folgenden Core-Integrationstests muss ein lokales Backend mit einer **ausschließlich für Tests vorgesehenen Datenbank** laufen. Lege dafür eine leere Datenbank wie `stockify_test_integration` an. Richte `STOCKIFY_JDBC_URL` und die Verbindungsparameter von `psql` auf dieselbe Datenbank aus. Die HTTP-Tests verwenden standardmäßig `http://127.0.0.1:8080`. Bei einem anderen Port setze zusätzlich `STOCKIFY_API_URL`.

```bash
export PGDATABASE=stockify_test_integration
psql -X -f tests/integration/core-init.sql -f tests/integration/sync-recovery.sql
export STOCKIFY_SMOKE_EMAIL=ci-admin@example.test STOCKIFY_SMOKE_PASSWORD=stockify-smoke-password
node tests/integration/smoke-test.mjs
psql -X -f tests/integration/portfolio-prices.sql
python3 tests/integration/check-catalog-exchange.py
```

Der [Initialisierungstest](../tests/integration/core-init.sql) führt V1 in einem eigenen Schema aus. Er prüft die Startdaten, Depotzuordnung, Berichte, Importe, Synchronisation, Wechselkurse, Kurswahl, Splits und Kursalarme und rollt die gesamte Transaktion zurück. Er lässt sich auch ohne laufendes Backend einzeln ausführen.

Der [Kurstest](../tests/integration/portfolio-prices.sql) braucht ein migriertes Testschema mit einem Testnutzer. Er legt 2.000 Kurse an, prüft Stichtagswerte und Wochenverlauf und rollt die Transaktion zurück. Für eine Million Kurse verwende `psql -X -v instruments=500 -v days=2000 -f tests/integration/portfolio-prices.sql`. Die gemeldete Laufzeit betrifft nur die Stichtagsabfrage.

Der [Wiederaufnahmetest](../tests/integration/sync-recovery.sql) akzeptiert lokal nur Datenbanknamen mit dem Präfix `stockify_test_`. Er speichert einen unterbrochenen Testlauf und prüft, ob der Worker nur die offenen Instrumente bearbeitet. Die Test-IDs lösen keine Anbieteranfragen aus. Der Lauf bleibt für den anschließenden API-Test erhalten. Die HTTP-Tests ändern auch gemeinsame Katalogdaten.

Der [Verwaltungstest](../tests/integration/check-administration.mjs) prüft Nutzer- und Katalogpflege, abgewiesene Löschungen und den Widerruf von Zugängen. Der API-Test vergleicht den veröffentlichten OpenAPI-Vertrag mit der Projektdatei und prüft Ausstellung, Berechtigungen und Widerruf von Tokens. Er legt separate Depots mit synthetischen Testbuchungen an und ruft `check-market-events.mjs` für Fremdwährungsabrechnung, Stichtagsbewertung, Splitkonkurrenz, Reverse Splits und Brokerduplikate auf. Der enthaltene GitHub-Actions-Workflow führt Frontend- und Backend-Prüfungen, Docker-Smoke-Test und Wiederherstellungsprobe in einer temporären Umgebung aus.

### Deployment mit Docker

Die [Deployment-Tests](../tests/integration/test_deployment.py) prüfen in der CI auch zwei Varianten des Gesamtprojekts. `Development` testet die ZIP-Vorschau in Core mit dem temporären Testkonto. `Installation` startet die Release-Images mit einem frischen Volume und prüft die erste Registrierung vor der Aktivierung von Market Data. Anschließend prüft der Test den ersten Katalogabgleich, einen wiederholten Einzelabruf per ISIN, inkrementelle Änderungen und einen erneuten Vollimport mit historischen Daten und lokalen Korrekturen. Beide Varianten prüfen die wiederholte Datenbankeinrichtung, die Trennung der Daten und die Zugriffsrechte. Externe Anbieterabrufe sind deaktiviert.

## Test-Images ohne Release veröffentlichen

Öffne in GitHub **Actions → Publish Stockify images → Run workflow**, wähle den Branch und starte den Lauf. Der [Workflow](../.github/workflows/release.yml) führt die vollständigen CI-Prüfungen aus und veröffentlicht die getesteten Images für Core, Web und Market Data unter `:dev`. Alle Branches teilen sich diesen Tag. Jeder erfolgreiche manuelle Lauf ersetzt die vorherigen Test-Images. Versions-Tags und `latest` bleiben unverändert.

Setze für eine [separate Testinstallation](installation.md#neue-installation) `STOCKIFY_VERSION=dev` in der `.env` und verwende nur `compose.yaml`. Mit `docker compose up -d --pull always --wait` lädst du beim Start den aktuellen Stand. Für den optionalen Marktdatendienst aktiviere zusätzlich das [Profil Market Data](installation.md#market-data-aktivieren).

## Release

Ein Git-Tag im Format `v1.2.3` startet den [Release-Workflow](../.github/workflows/release.yml). Nach den [CI-Prüfungen](../.github/workflows/ci.yml) überträgt er die getesteten Linux-Images für AMD64 unter der Versionsnummer und `latest` nach `ghcr.io/<owner>/stockify-core`, `ghcr.io/<owner>/stockify-web` und `ghcr.io/<owner>/stockify-market-data`. Die Metrik `market_data_build_info` unter `GET /api/metrics` liefert mit Leseschlüssel die Versionsnummer und die Git-Revision des Market-Data-Images. Der Deployment-Test vergleicht beide Werte mit dem Build. Der Go-Job prüft erreichbare Schwachstellen mit `govulncheck`. Trivy prüft das getestete Market-Data-Image vor dem Veröffentlichen und blockiert behebbare Befunde der Stufen `HIGH` und `CRITICAL`.

Prüfe vor öffentlichem Self-Hosting die Sichtbarkeit aller drei Pakete. Für eine andere Organisation oder einen Fork setze `STOCKIFY_REGISTRY` auf den zugehörigen Namespace.
