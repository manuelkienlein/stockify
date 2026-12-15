# Konfiguration

Compose liest die lokale `.env` neben [compose.yaml](../compose.yaml). Verwende [.env.example](../.env.example) als Vorlage und bewahre die Datei mit den Zugangsdaten privat auf. Nach Änderungen aktualisiert `docker compose up --wait` die betroffenen Container. In der Entwicklung verwende zusätzlich [compose.dev.yaml](../compose.dev.yaml).

| Variable | Standard | Bedeutung |
| --- | --- | --- |
| `STOCKIFY_DB_PASSWORD` | erforderlich | Passwort für Core und PostgreSQL, mit `compose.dev.yaml` auch für Market Data. PostgreSQL setzt es beim Erstellen des Volumes. |
| `STOCKIFY_VERSION` | `latest` | Gemeinsames Image-Tag für Web, Core und Market Data. Für kontrollierte Updates eine feste Version wählen. |
| `STOCKIFY_REGISTRY` | `ghcr.io/manuelkienlein` | Registry mit Namespace, ohne abschließenden Schrägstrich |
| `STOCKIFY_WEB_PORT` | `3000` | Webzugriff auf dem Host über 127.0.0.1 |
| `STOCKIFY_API_PORT` | `8080` | Direkter Core-Zugriff in der Entwicklung |
| `STOCKIFY_DB_PORT` | `5432` | Direkter PostgreSQL-Zugriff in der Entwicklung |
| `STOCKIFY_AUTH_SECURE_COOKIE` | `false` | Bei HTTPS auf `true` setzen |
| `STOCKIFY_CORS_ORIGINS` | lokale Ursprünge auf Port 3000 | Erlaubte Ursprünge mit Protokoll und ggf. Port, durch Kommas getrennt |
| `STOCKIFY_MARKET_DATA_URL` | leer | Basis-URL für Core, im gemeinsamen Compose-Netz `http://market-data:8080`. Auch mit `/api/v1` möglich. |
| `STOCKIFY_MARKET_DATA_API_KEY` | leer | Leseschlüssel der Zielinstanz ohne `Bearer`. Nur zusammen mit der URL setzen. |
| `STOCKIFY_MARKET_DATA_FULL_SYNC` | `false` | Mit `true` übernimmt Core bei jedem geplanten Katalogabgleich die gesamte verfügbare Historie aus Market Data. |
| `STOCKIFY_MARKET_EODHD_API_TOKEN` | leer | Optionaler Schlüssel für Kurse und Unternehmensberichte |
| `STOCKIFY_MARKET_EODHD_DAILY_CALLS` | `20` | Tagesbudget in Credits |
| `STOCKIFY_MARKET_EODHD_REQUESTS_PER_MINUTE` | `20` | Anfragelimit pro Minute und Core-Instanz |
| `STOCKIFY_MARKET_SEC_CONTACT` | leer | Kontaktadresse für SEC EDGAR |
| `STOCKIFY_MARKET_SYNC_CRON` | `0 0 23 * * ?` | Täglich um 23:00 UTC den Katalog aus Market Data abgleichen oder im Direktbetrieb Kurse abrufen. `off` deaktiviert diesen Zeitplan. |
| `STOCKIFY_MARKET_SEC_REPORT_CRON` | `off` | Optionaler Zeitplan für SEC-Berichte in UTC |

Web erreicht Core intern über `NUXT_BACKEND_BASE=http://core:8080`. Core verwendet `STOCKIFY_JDBC_URL=jdbc:postgresql://db:5432/stockify` und `STOCKIFY_DB_USER=stockify`. Diese internen Adressen sind unabhängig von den veröffentlichten Ports. Nur Core erhält die `STOCKIFY_MARKET_*`-Werte. Symbole, Handelswährungen, SEC-CIK und aktive Feeds verwaltest du im [Instrumentenkatalog](usage.md#gemeinsamer-instrumentenkatalog).

## Market Data

Für das [optionale Profil](installation.md#market-data-aktivieren) gilt die `.env` im Hauptverzeichnis. Der [eigenständige Betrieb](../market-data/README.md#eigenständiger-betrieb) verwendet eine separate `market-data/.env` und einen eigenen PostgreSQL-Container.

| Variable | Standard | Bedeutung |
| --- | --- | --- |
| `COMPOSE_PROFILES` | leer | Mit `market-data` startet der Dienst bei `docker compose up` mit. |
| `MARKET_DATA_DB_PASSWORD` | nur beim Self-Hosting erforderlich | Passwort der Rolle `marketdata`. Muss sich von `STOCKIFY_DB_PASSWORD` unterscheiden. Die Entwicklungsdatei verwendet immer den Zugang von Core. |
| `MARKET_DATA_API_KEY` | bei Aktivierung erforderlich | Bearer-Token für die Lese-API und den ZIP-Download |
| `MARKET_DATA_ADMIN_KEY` | leer | Separater Bearer-Token für [Katalogänderungen](../market-data/README.md#stammdaten-per-api-verwalten), [CSV-Importe](../market-data/README.md#csv-import-in-market-data) und den [Start von Abrufen](../market-data/README.md#synchronisierungen-starten-und-prüfen). Ohne diesen Wert bleibt die API schreibgeschützt. |
| `MARKET_DATA_PORT` | `8081` | Hostport auf 127.0.0.1 |
| `MARKET_DATA_EODHD_API_TOKEN` | `demo` | Für weitere Symbole eigenen Anbieterschlüssel verwenden. |
| `MARKET_DATA_SEC_CONTACT` | leer | Kontakt-E-Mail für SEC EDGAR. [Unternehmensprofile und Berichte](../market-data/README.md#unternehmensprofile-und-berichte) werden nur nach Aktivierung oder manuellem Aufruf abgerufen. |
| `MARKET_DATA_LOG_LEVEL` | `info` | Protokollstufe des Go-Dienstes |
| `MARKET_DATA_CONFIG_FILE` | `./market-data/config.yaml` | Hostdatei für Zeitpläne, Anbieter und Archiv |
| `MARKET_DATA_INIT_DIR` | `./market-data/init` | Hostordner mit `instruments.csv` und `currencies.csv` für die einmalige Initialisierung |
| `MARKET_DATA_AWS_ACCESS_KEY_ID`, `MARKET_DATA_AWS_SECRET_ACCESS_KEY`, `MARKET_DATA_AWS_SESSION_TOKEN` | leer | Optionale Zugangsdaten für das S3-Archiv |

Die Konfigurationsdatei und der Startordner werden schreibgeschützt eingebunden. Für private Startdaten verwende z. B. `MARKET_DATA_INIT_DIR=./private/market-data-init`. Nach der [Initialisierung](../market-data/README.md#einmalige-initialisierung) verwaltest du den Katalog über die API. Zeitpläne und Anbieter bleiben in `config.yaml`. Erstelle den Container nach Änderungen an den Betriebsparametern mit `docker compose --profile market-data up -d --force-recreate --no-deps market-data` neu, wenn die Datenbank bereits eingerichtet ist.

Ohne [Anbindung von Core](installation.md#core-mit-market-data-verbinden) planen beide Dienste ihre Anbieterabrufe unabhängig voneinander und zählen ihre Anfragen getrennt. Das Compose-Profil allein ändert den Abrufweg in Core nicht.

Mit Anbindung löst jeder aktive Core-Zeitplan einen Abgleich des gesamten Katalogs aus. Plane ihn nach den Anbieterabrufen des Go-Dienstes. Ein in der `.env` gesetzter Zeitplan hat Vorrang vor dem Standard. Für ausschließlich manuelle Starts setze `STOCKIFY_MARKET_SYNC_CRON` und `STOCKIFY_MARKET_SEC_REPORT_CRON` auf `off`.

Der erste Import enthält die gesamte Historie. Danach übernimmt Core standardmäßig die Änderungen seit dem letzten erfolgreichen Abgleich mit einer Stunde Überlappung. Für einen regelmäßigen Vollimport setze `STOCKIFY_MARKET_DATA_FULL_SYNC=true`. Einen einmaligen Vollimport kannst du unabhängig davon unter [Datenabrufe](usage.md#datenabrufe) starten. Core liest dabei nur gespeicherte Daten.
