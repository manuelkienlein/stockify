# Konfiguration

Für Stockify genügt **eine `.env` im Hauptverzeichnis**. Kopiere bei der Ersteinrichtung [.env.example](../.env.example) und setze `STOCKIFY_DB_PASSWORD`. Für Web, Core und PostgreSQL brauchst du sonst keine Angaben. Auch ein manueller CSV-Import funktioniert ohne Anbieterzugang.

| Was möchtest du ändern? | Wo? |
| --- | --- |
| [Ports und Images](#startart-und-ports), [Zeitpläne in Core](#zeitpläne-in-core) oder [Verbindung zu Market Data](#market-data) | [`.env` im Hauptverzeichnis](../.env.example) |
| [Zugänge für Market Data](#zugänge-und-dateien-des-go-dienstes) beim eigenständigen Start aus `market-data/` | [`market-data/.env`](../market-data/.env.example) |
| Anbieter, Zeitpläne, Limits oder Archiv des Go-Dienstes in beiden Startarten | [`market-data/config.yaml`](../market-data/config.yaml) oder [gezielte ENV-Überschreibungen](#einstellungen-in-market-data-überschreiben) |
| Instrumente und Währungen für die erste Initialisierung | [`market-data/init/`](../market-data/init/) |
| Bestehende Stammdaten, Notierungen und Feeds | [Instrumentenkatalog in Core](usage.md#gemeinsamer-instrumentenkatalog) oder [Market-Data-API](../market-data/README.md#stammdaten-per-api-verwalten) |

Mit `python3 scripts/check-config.py` kannst du die [aktiven Einstellungen prüfen](#prüfen-und-übernehmen), ohne Dienste zu starten.

Erzeuge für jedes Passwort und jeden Schlüssel einen eigenen Wert, etwa mit `openssl rand -hex 32`. Behalte bei bestehenden Volumes die bisherigen Passwörter bei. Eine Änderung in der Datei ändert kein PostgreSQL-Passwort. Private Werte gehören ausschließlich in die lokale Konfiguration. Die Vorlagen und die mitgelieferte YAML-Datei werden veröffentlicht.

## Startart und Ports

| Variable im Hauptverzeichnis | Standard | Verwendung |
| --- | --- | --- |
| `STOCKIFY_DB_PASSWORD` | Pflicht | Core und PostgreSQL, in der Entwicklung auch Market Data |
| `STOCKIFY_WEB_PORT` | `3000` | Webzugriff über 127.0.0.1 |
| `STOCKIFY_VERSION` | `latest` | Gemeinsames Image-Tag ohne führendes `v` |
| `STOCKIFY_REGISTRY` | `ghcr.io/manuelkienlein` | Registry mit Namespace, ohne abschließenden Schrägstrich |
| `COMPOSE_FILE` | `compose.yaml` | Für [lokale Builds](development.md#lokaler-stack) zusätzlich `compose.dev.yaml` laden |
| `STOCKIFY_API_PORT` | `8080` | Direkter Core-Zugriff, nur mit `compose.dev.yaml` |
| `STOCKIFY_DB_PORT` | `5432` | PostgreSQL, nur mit `compose.dev.yaml` |
| `STOCKIFY_CORS_ORIGINS` | `localhost`, `127.0.0.1` und `[::1]` auf Port 3000 über HTTP | Erlaubte Browser-Ursprünge mit Protokoll und ggf. Port, durch Kommas getrennt |
| `STOCKIFY_AUTH_SECURE_COOKIE` | `false` | Bei HTTPS auf `true` setzen |

**Beispiel für einen lokalen Build auf Port 3100.** Mit `COMPOSE_FILE` gilt die Dateiauswahl auch für weitere Aufrufe wie `docker compose logs` und die Backup-Skripte. Unter Windows verwende als Trennzeichen `;`. Alternativ gib beide Dateien mit `-f` an.

```dotenv
COMPOSE_FILE=compose.yaml:compose.dev.yaml
STOCKIFY_WEB_PORT=3100
STOCKIFY_CORS_ORIGINS=http://localhost:3100,http://127.0.0.1:3100
```

**Beispiel für einen [Reverse Proxy](installation.md#neue-installation) mit HTTPS.** Trage die öffentliche Adresse ohne Pfad und ohne abschließenden Schrägstrich ein.

```dotenv
STOCKIFY_AUTH_SECURE_COOKIE=true
STOCKIFY_CORS_ORIGINS=https://stockify.example.com
```

## Market Data

**Das Profil startet den Go-Dienst. URL und Leseschlüssel verbinden Core mit ihm.** Diese Entscheidungen sind unabhängig. So kannst du auch eine externe Instanz verwenden oder den Go-Dienst zunächst getrennt testen.

| Ziel | Einträge in der `.env` im Hauptverzeichnis |
| --- | --- |
| Nur Dateien in Stockify importieren | Keine weiteren Einträge |
| Anbieter direkt aus Core abrufen | [Zugänge für Core](#direkte-anbieter-in-core) |
| Market Data zusätzlich starten | `COMPOSE_PROFILES=market-data`, `MARKET_DATA_API_KEY` und bei Release-Images `MARKET_DATA_DB_PASSWORD` |
| Core mit dem lokalen Dienst verbinden | Zusätzlich die zwei Zeilen aus dem folgenden Beispiel |
| Externe Instanz verwenden | Nur `STOCKIFY_MARKET_DATA_URL` mit der HTTPS-Adresse und `STOCKIFY_MARKET_DATA_API_KEY` mit ihrem Leseschlüssel |

**Gemeinsamer Stack.** Setze die beiden Zeilen unterhalb von `MARKET_DATA_API_KEY`. Compose übernimmt den Schlüssel automatisch. Der Hostport spielt für die interne Verbindung keine Rolle.

```dotenv
STOCKIFY_MARKET_DATA_URL=http://market-data:8080
STOCKIFY_MARKET_DATA_API_KEY=${MARKET_DATA_API_KEY}
```

Die URL darf auf `/api/v1` enden. Trage den Schlüssel ohne `Bearer` ein. Ist nur einer der beiden Werte gesetzt, startet Core nicht. Mit aktiver Verbindung liest Core ausschließlich gespeicherte Daten aus Market Data. Auch bei einem Ausfall erfolgt kein direkter Anbieterabruf. Ohne Verbindung können beide Dienste getrennt Kontingent verbrauchen.

### Zeitpläne in Core

Die Zeitpläne verwenden **sechs Felder mit Sekunden in UTC**. In der YAML-Datei des Go-Dienstes gelten [fünf Felder ohne Sekunden](../market-data/README.md#zeitplanung) und die dort gewählte Zeitzone.

| Variable | Standard | Ohne Verbindung | Mit Verbindung |
| --- | --- | --- | --- |
| `STOCKIFY_MARKET_SYNC_CRON` | `0 0 23 * * ?` | Tageskurse um 23 Uhr | Katalogabgleich um 23 Uhr |
| `STOCKIFY_MARKET_SEC_REPORT_CRON` | `off` | Fällige SEC-Berichte | Weiterer Katalogabgleich |

Für ausschließlich manuelle Starts in Core setze beide Werte auf `off`. Die Zeitpläne des Go-Dienstes laufen unabhängig. Die Vorlage lädt Kurse um 22:30 UTC, eine halbe Stunde vor dem regulären Abgleich in Core.

Der erste Abgleich übernimmt die gesamte Historie, danach nur Änderungen seit dem letzten Erfolg mit einer Stunde Überlappung. Mit `STOCKIFY_MARKET_DATA_FULL_SYNC=true` führt jeder Termin einen Vollimport aus (Standard `false`). Einmalig geht das unter [Datenabrufe](usage.md#datenabrufe).

### Zugänge und Dateien des Go-Dienstes

Verwende nur die Spalte für deine Startart. Der [eigenständige Stack](../market-data/README.md#eigenständiger-betrieb) hat eine eigene Datenbank. Die dortige `.env` hat keine Wirkung auf das Stockify-Profil.

| Hauptverzeichnis | Eigenständig in `market-data/` | Verwendung |
| --- | --- | --- |
| `MARKET_DATA_DB_PASSWORD` | `POSTGRES_PASSWORD` | Eigenes Passwort für `marketdata`. Bei `compose.dev.yaml` gilt stattdessen `STOCKIFY_DB_PASSWORD`. |
| `MARKET_DATA_API_KEY` | `MARKET_DATA_API_KEY` | Pflicht für die Lese-API und Exporte |
| `MARKET_DATA_ADMIN_KEY` | `MARKET_DATA_ADMIN_KEY` | Optionaler eigener Schlüssel für Stammdaten, CSV-Importe und Abrufe über die API. Ohne ihn bleibt die API schreibgeschützt. |
| `MARKET_DATA_PORT` | `MARKET_DATA_PORT` | Hostport auf 127.0.0.1, Standard `8081` |
| `MARKET_DATA_CONFIG_FILE` | `MARKET_DATA_CONFIG_FILE` | Hostpfad zur YAML-Datei, standardmäßig `./market-data/config.yaml` bzw. `./config.yaml` |
| `MARKET_DATA_INIT_DIR` | `MARKET_DATA_INIT_DIR` | Startdaten, standardmäßig `./market-data/init` bzw. `./init` |
| `MARKET_DATA_EODHD_API_TOKEN` | `EODHD_API_TOKEN` | Im Profil standardmäßig `demo`. Eigenständig setzt die Vorlage `demo` für Apple und Amazon. |
| `MARKET_DATA_SEC_CONTACT` | `SEC_CONTACT` | Kontakt-E-Mail für SEC EDGAR |
| `MARKET_DATA_LOG_LEVEL` | `LOG_LEVEL` | Protokollstufe, z. B. `debug`, `info` (Standard), `warn` oder `error` |
| `MARKET_DATA_AWS_ACCESS_KEY_ID` | `AWS_ACCESS_KEY_ID` | Optionaler Zugang zum [S3-Archiv](../market-data/README.md#optionales-archiv) |
| `MARKET_DATA_AWS_SECRET_ACCESS_KEY` | `AWS_SECRET_ACCESS_KEY` | Zugehöriger geheimer Schlüssel |
| `MARKET_DATA_AWS_SESSION_TOKEN` | `AWS_SESSION_TOKEN` | Zusätzlicher Token bei temporären Zugangsdaten |

### Einstellungen in Market Data überschreiben

Für jede Einstellung verwendet Viper den ersten verfügbaren Wert in dieser Reihenfolge.

1. **Umgebungsvariable** im Go-Prozess. Compose reicht die ausgewählten Werte aus der Shell oder der passenden `.env` weiter.
2. **YAML-Datei** unter `MARKET_DATA_CONFIG_FILE`, im Normalfall [config.yaml](../market-data/config.yaml).
3. **Standardwert im Dienst**, falls der Eintrag auch in der Datei fehlt. Die [Viper-Standardwerte](../market-data/internal/config/settings.go) gelten auch für eine minimale Datei mit dem Inhalt `{}`.

Ein leerer ENV-Wert lässt die YAML-Einstellung bestehen. `false` und `0` überschreiben sie ausdrücklich. Ungültige Werte führen zu einer Fehlermeldung. Die Datei muss vorhanden sein und genau ein YAML-Dokument mit bekannten Feldern enthalten. Datenbankzugang, API-Schlüssel, Anbietertoken und SEC-Kontakt gehören ausschließlich in die Umgebung.

In beiden Compose-Varianten gilt für die 26 überschreibbaren YAML-Einstellungen dasselbe Schema. Setze vor den großgeschriebenen Pfad `MARKET_DATA_` und ersetze Punkte durch Unterstriche. Die vollständige Liste steht in beiden `.env.example`-Dateien.

| YAML-Pfad | Variable | Beispiel |
| --- | --- | --- |
| `server.max_exports` | `MARKET_DATA_SERVER_MAX_EXPORTS` | `2` |
| `retention.run_days` | `MARKET_DATA_RETENTION_RUN_DAYS` | `90` |
| `retention.job_days` | `MARKET_DATA_RETENTION_JOB_DAYS` | `365` |
| `scheduler.timezone` | `MARKET_DATA_SCHEDULER_TIMEZONE` | `Europe/Berlin` |
| `providers.eodhd.daily_limit` | `MARKET_DATA_PROVIDERS_EODHD_DAILY_LIMIT` | `20` |
| `providers.eodhd.reserve` | `MARKET_DATA_PROVIDERS_EODHD_RESERVE` | `0` |
| `providers.eodhd.check_usage` | `MARKET_DATA_PROVIDERS_EODHD_CHECK_USAGE` | `false` |
| `sync.prices.default_interval` | `MARKET_DATA_SYNC_PRICES_DEFAULT_INTERVAL` | `DAILY` |
| `sync.prices.cron` | `MARKET_DATA_SYNC_PRICES_CRON` | `"15 21 * * 1-5"` |
| `sync.fundamentals.providers` | `MARKET_DATA_SYNC_FUNDAMENTALS_PROVIDERS` | `sec` |
| `sync.fx.timeout` | `MARKET_DATA_SYNC_FX_TIMEOUT` | `45s` |
| `archive.enabled` | `MARKET_DATA_ARCHIVE_ENABLED` | `true` |

Das [Abrufintervall pro Kursquelle](../market-data/README.md#abrufintervall-pro-kursquelle) greift beim Anlegen einer Quelle ohne eigenes Intervall. Änderungen am Standard lassen vorhandene Zuordnungen unberührt. Für EODHD bleibt der [Kontingentabgleich](../market-data/README.md#eodhd-kontingent) optional. Die mitgelieferte Konfiguration erlaubt EODHD nur für Kursdaten.

Ein Beispiel für die Rangfolge ist das EODHD-Zeitlimit. Mit `MARKET_DATA_PROVIDERS_EODHD_TIMEOUT=60s` gilt eine Minute. Ohne diese Variable gilt der Eintrag `30s` der mitgelieferten Datei. Fehlt auch der YAML-Eintrag, verwendet der Dienst `15s`.

Compose lässt den internen Port `8080`, den Archivpfad `/data/archive` und das Archivformat `csv.gz` in der YAML-Datei. Ändere den veröffentlichten Port über `MARKET_DATA_PORT`. Beim direkten Aufruf des Go-Programms kannst du auch `MARKET_DATA_SERVER_PORT`, `MARKET_DATA_ARCHIVE_PATH` und `MARKET_DATA_ARCHIVE_FORMAT` setzen.

### Archivziel wählen

Das Archiv ist standardmäßig ausgeschaltet. Beide Startarten verwenden dieselben Einstellungen für das Ziel.

- [Lokal im Docker-Volume](../market-data/README.md#lokal-im-docker-volume) genügt mit der mitgelieferten YAML-Datei `MARKET_DATA_ARCHIVE_ENABLED=true`. Der Pfad im Container ist `/data/archive`.
- [Für S3](../market-data/README.md#in-einem-s3-bucket) setze zusätzlich `MARKET_DATA_ARCHIVE_STORAGE=s3`, `MARKET_DATA_ARCHIVE_BUCKET` und `MARKET_DATA_ARCHIVE_REGION`. Der Präfix ist optional. Zugangsdaten und Beispiele für beide Startarten stehen in der Anleitung.

[Änderungen übernehmen und das Archiv prüfen](../market-data/README.md#übernehmen-und-prüfen)

### Nur CSV und API

Für den Betrieb ohne automatische Anbieterabrufe ergänze in der jeweiligen `.env` diese vier Zeilen. Die mitgelieferte YAML-Datei bleibt unverändert.

```dotenv
MARKET_DATA_PROVIDERS_EODHD_ENABLED=false
MARKET_DATA_SYNC_PRICES_ENABLED=false
MARKET_DATA_SYNC_FUNDAMENTALS_ENABLED=false
MARKET_DATA_SYNC_FX_ENABLED=false
```

Damit sind EODHD und die EZB deaktiviert. Lasse auch den SEC-Kontakt leer, um manuelle SEC-Abrufe auszuschließen. Für [CSV-Importe über die API](../market-data/README.md#csv-import-in-market-data) brauchst du den Admin-Schlüssel. Der Abgleich gespeicherter Daten mit Core bleibt möglich.

### Eigene Dateien

- **Eigene Zeitpläne** – Kopiere [config.yaml](../market-data/config.yaml) nach `market-data/config.local.yaml` und setze z. B. im Hauptverzeichnis `MARKET_DATA_CONFIG_FILE=./market-data/config.local.yaml`. Git ignoriert die lokale Variante. Lasse `server.port` für Compose auf `8080`.
- **Eigene Startdaten** – Lege `currencies.csv` und `instruments.csv` z. B. unter `private/market-data-init/` ab. Verwende im Hauptverzeichnis `MARKET_DATA_INIT_DIR=./private/market-data-init`. Die Dateien werden [einmalig eingelesen](../market-data/README.md#einmalige-initialisierung).

### Direkte Anbieter in Core

Diese Einstellungen gelten nur ohne Verbindung zu Market Data. Die zugehörigen Symbole, Handelswährungen, SEC-Kennungen und Feeds pflegst du im Instrumentenkatalog.

| Variable | Standard | Verwendung |
| --- | --- | --- |
| `STOCKIFY_MARKET_EODHD_API_TOKEN` | leer | EODHD für Kurse und je nach Tarif auch Unternehmensberichte |
| `STOCKIFY_MARKET_EODHD_DAILY_CALLS` | `20` | Credits pro UTC-Tag, 1 für Tageskurse und 10 für Berichte |
| `STOCKIFY_MARKET_EODHD_REQUESTS_PER_MINUTE` | `20` | 1 bis 1.000 HTTP-Anfragen pro Core-Prozess im gleitenden 60-Sekunden-Fenster |
| `STOCKIFY_MARKET_SEC_CONTACT` | leer | Kontakt-E-Mail für SEC EDGAR |

## Prüfen und übernehmen

Führe die Befehle im jeweiligen Startverzeichnis aus. Exportierte Shell-Variablen haben Vorrang vor den Werten in `.env`. Verwende dieselben Compose-Dateien und Profile wie beim Start.

```sh
docker compose config --quiet
docker compose config --services
```

Mit dem optionalen [Konfigurationscheck](../scripts/check-config.py) und Python 3 prüfst du zusätzlich die Verbindungseinstellungen, getrennte Schlüssel und die Pfade der eingebundenen Dateien. Er zeigt die Namen aktiver ENV-Überschreibungen für Market Data an, startet keine Container und gibt keine Zugangsdaten aus. Führe die passende Variante aus.

```sh
# Use the current .env at the project root
python3 scripts/check-config.py

# Select the local build and Market Data profile explicitly
python3 scripts/check-config.py -f compose.yaml -f compose.dev.yaml --profile market-data

# Run from market-data/ for the standalone deployment
python3 ../scripts/check-config.py
```

Der Check prüft keine laufenden Verbindungen. `docker compose config` ohne Ausgabeoption kann Passwörter und Schlüssel anzeigen. Teile diese Ausgabe nicht.

Nach Änderungen der `.env` führe `docker compose up --wait` für Release-Images oder `docker compose up --build --wait` für lokale Builds aus. Ein bloßer Neustart übernimmt keine neuen Umgebungsvariablen. Mit `validate-config` prüfst du die aus ENV und YAML ermittelten Einstellungen sowie beide Startdateien. Dafür braucht der Dienst keine Datenbank oder Anbieterabfragen. Bei bereits eingerichteter, laufender Datenbank erstelle anschließend den Go-Container neu.

```sh
docker compose run --rm --no-deps market-data validate-config
docker compose up -d --force-recreate --no-deps --wait market-data
```

Für Programme außerhalb von Compose siehe [lokale Entwicklung](development.md#einzelne-dienste-ohne-compose).
