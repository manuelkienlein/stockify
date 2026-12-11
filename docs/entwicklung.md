# Lokal entwickeln

Für die Arbeit am Frontend kannst du Nuxt mit Hot Reload auf dem Host ausführen. Die folgenden Befehle laufen im Projektordner. Verwende Node.js 24 LTS ab 24.15 und Docker Compose.

```bash
docker compose up -d --build db backend
npm ci
npm run dev
```

Falls die Compose-Weboberfläche bereits läuft, gibt `docker compose stop frontend` deren Port frei. Öffne anschließend die von Nuxt ausgegebene URL. Der Entwicklungsserver leitet API-Anfragen standardmäßig an `http://127.0.0.1:8080` weiter. Bei geändertem Backend-Port setze `NUXT_BACKEND_BASE` auf die entsprechende Adresse.

| Prüfung | Befehl |
| --- | --- |
| Frontend-Tests | `npm test` |
| TypeScript und Vue | `npm run typecheck` |
| Produktionsbuild der Weboberfläche | `npm run build` |
| Backend-Tests und Build (JDK 25 und Maven) | `mvn -f backend/pom.xml verify` |

Die GitHub-Prüfungen bauen zusätzlich den Compose-Stack und testen unter anderem die Verbindung von der Weboberfläche zur API, den Katalogaustausch und die Wiederherstellung einer Datenbanksicherung. [CI-Workflow](../.github/workflows/ci.yml)
