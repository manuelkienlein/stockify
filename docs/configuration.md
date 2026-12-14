# Konfiguration

Compose liest die lokale `.env` neben [compose.yaml](../compose.yaml). Verwende [.env.example](../.env.example) als Vorlage und bewahre die Datei mit den Zugangsdaten privat auf. Nach Änderungen aktualisiert `docker compose up --wait` die betroffenen Container. In der Entwicklung verwende zusätzlich [compose.dev.yaml](../compose.dev.yaml).

| Variable | Standard | Bedeutung |
| --- | --- | --- |
| `STOCKIFY_DB_PASSWORD` | erforderlich | Passwort für Core und PostgreSQL. PostgreSQL setzt es beim Erstellen des Volumes. |
| `STOCKIFY_VERSION` | `latest` | Gemeinsames Image-Tag für Web und Core. Für kontrollierte Updates eine feste Version wählen. |
| `STOCKIFY_REGISTRY` | `ghcr.io/manuelkienlein` | Registry mit Namespace, ohne abschließenden Schrägstrich |
| `STOCKIFY_WEB_PORT` | `3000` | Webzugriff auf dem Host über 127.0.0.1 |
| `STOCKIFY_API_PORT` | `8080` | Direkter Core-Zugriff in der Entwicklung |
| `STOCKIFY_DB_PORT` | `5432` | Direkter PostgreSQL-Zugriff in der Entwicklung |
| `STOCKIFY_AUTH_SECURE_COOKIE` | `false` | Bei HTTPS auf `true` setzen |
| `STOCKIFY_CORS_ORIGINS` | lokale Ursprünge auf Port 3000 | Erlaubte Ursprünge mit Protokoll und ggf. Port, durch Kommas getrennt |
| `STOCKIFY_MARKET_EODHD_API_TOKEN` | leer | Optionaler Schlüssel für Kurse und Unternehmensberichte |
| `STOCKIFY_MARKET_EODHD_DAILY_CALLS` | `20` | Tagesbudget in Credits |
| `STOCKIFY_MARKET_EODHD_REQUESTS_PER_MINUTE` | `20` | Anfragelimit pro Minute und Core-Instanz |
| `STOCKIFY_MARKET_SEC_CONTACT` | leer | Kontaktadresse für SEC EDGAR |
| `STOCKIFY_MARKET_SYNC_CRON` | `0 30 22 * * ?` | Kursabgleich täglich um 22:30 UTC. `off` deaktiviert ihn. |
| `STOCKIFY_MARKET_SEC_REPORT_CRON` | `off` | Optionaler Zeitplan für SEC-Berichte in UTC |

Web erreicht Core intern über `NUXT_BACKEND_BASE=http://core:8080`. Core verwendet `STOCKIFY_JDBC_URL=jdbc:postgresql://db:5432/stockify` und `STOCKIFY_DB_USER=stockify`. Diese internen Adressen sind unabhängig von den veröffentlichten Ports. Nur Core erhält die Anbieterzugänge. Symbole, Handelswährungen, SEC-CIK und aktive Feeds verwaltest du im [Instrumentenkatalog](usage.md#gemeinsamer-instrumentenkatalog).
