# Stockify Web

[Dokumentation](../docs/README.md) · [Architektur](../docs/architecture.md) · [Browserpfade](../docs/development.md#browser-urls) · [Core-API](../docs/api.md)

Web ist eine Nuxt-Anwendung mit Vue und TypeScript. Die Seiten laufen im Browser. Der Nuxt-Server liefert die Anwendung aus und leitet API-Anfragen an Core weiter.

## Lokal starten

Du brauchst Node.js 24 LTS ab 24.15 und einen laufenden Core mit PostgreSQL. Die [Anleitung für den Web-Start](../docs/development.md#web-starten) zeigt, wie du die beiden anderen Dienste in Docker startest. Führe die folgenden Befehle in `web/` aus.

```sh
npm ci
npm run dev
```

Öffne [localhost:3000](http://localhost:3000). Über [die Bereitschaftsprüfung](http://localhost:3000/backend/q/health/ready) kannst du die Verbindung zu Core prüfen. Ist Port 3000 durch den Web-Container belegt, stoppe diesen vor dem lokalen Start.

## Welchen Pfad verwendet der Browser?

| Einstellung            | Standard beim lokalen Start | Verwendung                                                                |
| ---------------------- | --------------------------- | ------------------------------------------------------------------------- |
| `NUXT_PUBLIC_API_BASE` | `/backend`                  | Im Browser sichtbarer Pfad. Halte ihn frei von Zugangsdaten.              |
| `NUXT_BACKEND_BASE`    | `http://127.0.0.1:8080`     | Serverseitiges Ziel für Core. Im Compose-Netz ist das `http://core:8080`. |

Läuft Core zum Beispiel auf Port 9080, starte Web mit `NUXT_BACKEND_BASE=http://127.0.0.1:9080 npm run dev`. Für den Browser bleibt der Pfad gleich. Die [Serverroute](server/routes/backend/) lässt Anfragen unter `/backend/api/v1/` sowie die Bereitschaftsprüfung durch. Swagger UI ist am [direkten Core-Port](http://127.0.0.1:8080/q/swagger-ui/) verfügbar.

## Wo ändere ich was?

| Aufgabe                                             | Einstieg                                                                                                                                                                                  |
| --------------------------------------------------- | ----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| Seite oder Navigation hinzufügen                    | [Seiten](app/pages/), [Pfade](app/shared/utils/page-paths.ts) und [Navigationstests](tests/page-paths.test.ts)                                                                            |
| Fachfunktion ändern                                 | [Features](app/features/) mit eigenen Komponenten, Composables und Datenzugriffen. Neue Komponentenverzeichnisse in [nuxt.config.ts](nuxt.config.ts) registrieren.                        |
| Laden und Aktualisieren eines Depots nachvollziehen | [usePortfolio](app/features/portfolio/composables/usePortfolio.ts) und [Datenzugriff](app/features/portfolio/api/load-portfolio.ts)                                                       |
| CSV-Import anpassen                                 | [Parser](app/features/transactions/utils/transaction-csv.ts), [Importdialog](app/features/transactions/components/TransactionsImport.vue) und [synthetische Testdateien](tests/fixtures/) |
| Gemeinsame Anzeige oder API-Aufruf ändern           | [Gemeinsame Komponenten](app/shared/components/) und [HTTP-Client](app/shared/api/http.ts)                                                                                                |

**Der Ordner [public/](public/) wird öffentlich ausgeliefert.** Dort stehen die synthetische Demo und die Kursvorlage. Verwende für private Dateien einen Ordner außerhalb der Anwendung.

## Tests und Build

```sh
npm run api:check
npm run lint
npm run format:check
npm test
npm run typecheck
npm run build
```

Der [Generator](scripts/generate-api.mjs) erzeugt den [TypeScript-Client](app/shared/api/generated/stockify.ts) aus dem [OpenAPI-Vertrag](../core/src/main/resources/META-INF/openapi.json). Wenn der Vertrag geändert wurde, führe `npm run api:generate` aus und prüfe den [gemeinsamen Änderungssatz](../docs/development.md#api-vertrag-ändern). Die Generierung und die Vertragsprüfung funktionieren ohne laufendes Backend.

Der fertige Client ist eingecheckt. Mit `docker build .` lässt sich das Web-Image aus diesem Ordner bauen.
