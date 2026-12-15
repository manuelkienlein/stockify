# Stockify Web

Die Nuxt-Anwendung verwendet Vue und TypeScript. Starte zuerst [Core und PostgreSQL](../docs/development.md). Verwende Node.js 24 LTS ab 24.15 und führe im Verzeichnis `web/` folgende Befehle aus.

```sh
npm ci
npm run dev
```

Der Browser spricht mit Nuxt auf Port 3000. Die [Serverroute](server/routes/backend/) leitet `/backend/api/v1/` und die Bereitschaftsprüfung an Core weiter. Lokal verwendet sie `http://127.0.0.1:8080`. Bei einem anderen Port setzt du das Ziel etwa mit `NUXT_BACKEND_BASE=http://127.0.0.1:9080 npm run dev`.

In der [Nuxt-Konfiguration](nuxt.config.ts) bleibt `NUXT_BACKEND_BASE` serverseitig. `NUXT_PUBLIC_API_BASE` ist der im Browser sichtbare Pfad, standardmäßig `/backend`. Er enthält keine Zugangsdaten. Im [Compose-Stack](../docs/development.md#einzelne-dienste-ohne-compose) verbindet sich Nuxt intern mit `http://core:8080`, unabhängig vom veröffentlichten API-Port.

- `app/pages/` enthält die Routen, `app/features/` die fachlichen Komponenten und `app/shared/` die gemeinsame Infrastruktur.
- `public/` wird öffentlich ausgeliefert. Dort liegen ausschließlich Vorlagen und Beispieldaten. Bewahre persönliche Exporte außerhalb der Anwendung auf.
- `tests/` umfasst Web- und Vertragstests mit synthetischen Testdaten.
- `scripts/generate-api.mjs` erzeugt den TypeScript-Client aus dem [OpenAPI-Vertrag](../core/src/main/resources/META-INF/openapi.json).

Mit `npm run build` oder `docker build .` lässt sich Web eigenständig bauen. Der generierte Client ist eingecheckt. Die [Vertragsprüfung](../docs/development.md#api-vertrag-ändern) liest zusätzlich die Spezifikation aus Core.
