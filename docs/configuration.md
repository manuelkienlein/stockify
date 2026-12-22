# Konfiguration

[Dokumentation](README.md) · [Installation](installation.md) · [Datenquellen im Vergleich](architecture.md#woher-kommen-die-marktdaten) · [Konfiguration prüfen](#prüfen-und-übernehmen)

Für Stockify genügt **eine `.env` im Hauptverzeichnis**. Kopiere bei der Ersteinrichtung [.env.example](../.env.example) und setze `STOCKIFY_DB_PASSWORD`. Für Web, Core und PostgreSQL brauchst du sonst keine Angaben. Auch ein manueller CSV-Import funktioniert ohne Anbieterzugang.

| Was möchtest du ändern? | Wo? |
| --- | --- |
| [Ports und Images](#startart-und-ports), [Zeitpläne in Core](#zeitpläne-in-core) oder [Verbindung zu Market Data](#market-data) | [`.env` im Hauptverzeichnis](../.env.example) |
| [Zugänge für Market Data](#zugänge-und-dateien-des-go-dienstes) beim eigenständigen Start aus `market-data/` | [`market-data/.env`](../market-data/.env.example) |
| Anbieter, Zeitpläne und Limits des Go-Dienstes in beiden Startarten | [`market-data/config.yaml`](../market-data/config.yaml) oder [gezielte ENV-Überschreibungen](#einstellungen-in-market-data-überschreiben) |
| Instrumente und Währungen für die erste Initialisierung | [`market-data/init/`](../market-data/init/) |
| Bestehende Stammdaten, Notierungen und Feeds | [Instrumentenkatalog in Core](administration.md#gemeinsamer-instrumentenkatalog) oder [Market-Data-API](../market-data/README.md#stammdaten-per-api-verwalten) |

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

**Beispiel für einen [Reverse Proxy](installation.md#zugriff-von-außen) mit HTTPS.** Trage die öffentliche Adresse ohne Pfad und ohne abschließenden Schrägstrich ein.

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

Die URL darf auf `/api` enden. Entferne beim Update einen alten Versionszusatz in der URL, sonst lehnt Core die Konfiguration beim Start ab. Trage den Schlüssel ohne `Bearer` ein. Ist nur einer der beiden Werte gesetzt, startet Core nicht. Mit aktiver Verbindung liest Core standardmäßig gespeicherte Daten aus Market Data. Bei Ausfällen erfolgt kein automatischer Wechsel zu einem direkten Anbieter.

Für die [globale Verwaltung](administration.md#dienst-verwalten) vergib in Market Data einen separaten `MARKET_DATA_ADMIN_KEY`. Gib ihn nur einer vertrauenswürdigen Stockify-Instanz mit. Im gemeinsamen Stack ergänze in der `.env` unterhalb der Schlüsseldefinitionen die folgende Zeile und erstelle die betroffenen Container neu.

```dotenv
STOCKIFY_MARKET_DATA_ADMIN_KEY=${MARKET_DATA_ADMIN_KEY}
```

Der Schlüssel bleibt im Core. Alle dort angemeldeten Stockify-Admins können dann über **Dienst verwalten** den gemeinsamen Dienst ändern. Persönliche API-Tokens haben darauf keinen Zugriff. Ohne diese zusätzliche Variable bleibt die Anbindung lesend.

### Welche Zugangsdaten gehören wohin?

Die ähnlich benannten Variablen gelten für verschiedene Prozesse. Verwende nur die Spalte deiner Startart.

| Zweck | Core mit direktem Anbieterzugriff | Market Data im Profil | Market Data eigenständig |
| --- | --- | --- | --- |
| Datei | `.env` im Hauptverzeichnis | `.env` im Hauptverzeichnis | `market-data/.env` |
| EODHD | `STOCKIFY_MARKET_EODHD_API_TOKEN` | `MARKET_DATA_EODHD_API_TOKEN` | `EODHD_API_TOKEN` |
| SEC EDGAR | `STOCKIFY_MARKET_SEC_CONTACT` | `MARKET_DATA_SEC_CONTACT` | `SEC_CONTACT` |

Bei verbundenem Core liegen die Anbieterzugänge beim Go-Dienst. Core erhält als `STOCKIFY_MARKET_DATA_API_KEY` den **Leseschlüssel** des Dienstes. Der [persönliche API-Schlüssel](api.md#erste-abfrage) aus der Weboberfläche gilt nur für die Core-API.

### Zeitpläne in Core

Die Zeitpläne verwenden **sechs Felder mit Sekunden in UTC**. In der YAML-Datei des Go-Dienstes gelten [fünf Felder ohne Sekunden](../market-data/README.md#zeitplanung) und die dort gewählte Zeitzone.

| Variable | Standard | Ohne Verbindung | Mit Verbindung |
| --- | --- | --- | --- |
| `STOCKIFY_MARKET_SYNC_CRON` | `0 30 23 * * ?` | Tageskurse um 23:30 Uhr | Katalogabgleich um 23:30 Uhr |
| `STOCKIFY_MARKET_SEC_REPORT_CRON` | `off` | Fällige SEC-Berichte | Weiterer Katalogabgleich |

Für ausschließlich manuelle Starts in Core setze beide Werte auf `off`. Die Zeitpläne des Go-Dienstes laufen unabhängig. Die Vorlage lädt Kurse um 22:30 UTC, eine Stunde vor dem regulären Abgleich in Core.

Für eine neue Dienstadresse ist die automatische Übernahme zunächst pausiert. Unter [Datenabrufe → Market Data](administration.md#market-data) aktiviert ein Klick auf die Wolke den regelmäßigen Abruf eines Eintrags. **Alle hinzufügen** aktiviert ihn für den gesamten Katalog. Bei einem Update behalten bereits verwendete Verbindungen ihren bisherigen Gesamtabgleich. Der erste Lauf für eine neue Auswahl übernimmt die gesamte Historie, danach nur Änderungen seit dem letzten Erfolg mit einer Stunde Überlappung. Mit `STOCKIFY_MARKET_DATA_FULL_SYNC=true` lädt jeder Termin die volle Historie des gespeicherten Umfangs (Standard `false`).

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

### Einstellungen in Market Data überschreiben

Für jede Einstellung verwendet Viper den ersten verfügbaren Wert in dieser Reihenfolge.

1. **Umgebungsvariable** im Go-Prozess. Compose reicht die ausgewählten Werte aus der Shell oder der passenden `.env` weiter.
2. **YAML-Datei** unter `MARKET_DATA_CONFIG_FILE`, im Normalfall [config.yaml](../market-data/config.yaml).
3. **Standardwert im Dienst**, falls der Eintrag auch in der Datei fehlt. Die [Viper-Standardwerte](../market-data/internal/config/settings.go) gelten auch für eine minimale Datei mit dem Inhalt `{}`.

Ein leerer ENV-Wert lässt die YAML-Einstellung bestehen. `false` und `0` überschreiben sie ausdrücklich. Ungültige Werte führen zu einer Fehlermeldung. Die Datei muss vorhanden sein und genau ein YAML-Dokument mit bekannten Feldern enthalten. Datenbankzugang, API-Schlüssel, Anbietertoken und SEC-Kontakt gehören ausschließlich in die Umgebung.

In beiden Compose-Varianten gilt für die überschreibbaren YAML-Einstellungen dasselbe Schema. Setze vor den großgeschriebenen Pfad `MARKET_DATA_` und ersetze Punkte durch Unterstriche. Die vollständige Liste steht in beiden `.env.example`-Dateien.

| YAML-Pfad | Variable | Beispiel |
| --- | --- | --- |
| `server.max_exports` | `MARKET_DATA_SERVER_MAX_EXPORTS` | `2` |
| `retention.run_days` | `MARKET_DATA_RETENTION_RUN_DAYS` | `90` |
| `retention.job_days` | `MARKET_DATA_RETENTION_JOB_DAYS` | `365` |
| `scheduler.timezone` | `MARKET_DATA_SCHEDULER_TIMEZONE` | `Europe/Berlin` |
| `scheduler.catch_up_on_startup` | `MARKET_DATA_SCHEDULER_CATCH_UP_ON_STARTUP` | `true` holt den jüngsten verpassten Termin je aktivem Zeitplan nach |
| `scheduler.catch_up_max_age` | `MARKET_DATA_SCHEDULER_CATCH_UP_MAX_AGE` | `24h` ab Termin, zulässig sind `1m` bis `168h` |
| `providers.eodhd.daily_limit` | `MARKET_DATA_PROVIDERS_EODHD_DAILY_LIMIT` | `20` |
| `providers.eodhd.reserve` | `MARKET_DATA_PROVIDERS_EODHD_RESERVE` | `0` |
| `providers.eodhd.check_usage` | `MARKET_DATA_PROVIDERS_EODHD_CHECK_USAGE` | `false` |
| `sync.prices.splits` | `MARKET_DATA_SYNC_PRICES_SPLITS` | `true` |
| `sync.prices.split_interval_days` | `MARKET_DATA_SYNC_PRICES_SPLIT_INTERVAL_DAYS` | `7` |
| `sync.prices.default_interval` | `MARKET_DATA_SYNC_PRICES_DEFAULT_INTERVAL` | `DAILY` |
| `sync.prices.cron` | `MARKET_DATA_SYNC_PRICES_CRON` | `"15 21 * * 1-5"` |
| `sync.fundamentals.providers` | `MARKET_DATA_SYNC_FUNDAMENTALS_PROVIDERS` | `sec` |
| `sync.metadata.enabled` | `MARKET_DATA_SYNC_METADATA_ENABLED` | `false` |
| `sync.metadata.cron` | `MARKET_DATA_SYNC_METADATA_CRON` | `"0 3 1 * *"` |
| `sync.metadata.providers` | `MARKET_DATA_SYNC_METADATA_PROVIDERS` | `eodhd` |
| `sync.metadata.mode` | `MARKET_DATA_SYNC_METADATA_MODE` | `fill_missing` |
| `sync.fx.timeout` | `MARKET_DATA_SYNC_FX_TIMEOUT` | `45s` |

Das [Abrufintervall pro Kursquelle](../market-data/README.md#abrufintervall-pro-kursquelle) greift beim Anlegen einer Quelle ohne eigenes Intervall. Änderungen am Standard lassen vorhandene Zuordnungen unberührt. Für EODHD bleibt der [Kontingentabgleich](../market-data/README.md#eodhd-kontingent) optional. Die mitgelieferte Konfiguration nutzt EODHD für Kurse und [Splits](../market-data/README.md#aktiensplits-und-reverse-splits). Eine Split-Prüfung verbraucht eine zusätzliche Einheit je ISIN. Sie erfolgt beim ersten Abruf, danach alle sieben Tage oder vorzeitig nach einem Kurssprung ab 30 %.

Für die monatliche [Ergänzung der Stammdaten](../market-data/README.md#stammdaten-einmalig-ergänzen) setze `MARKET_DATA_SYNC_METADATA_ENABLED=true`. Der Zeitplan unterstützt `eodhd`, `sec` oder `eodhd,sec`. Der Modus `overwrite` kann auch manuell gepflegte Werte ersetzen.

Für wöchentliche SEC-Berichte setze `MARKET_DATA_SYNC_FUNDAMENTALS_ENABLED=true`. Trage deine Kontaktadresse im Hauptverzeichnis als `MARKET_DATA_SEC_CONTACT` oder beim eigenständigen Start in `market-data/.env` als `SEC_CONTACT` ein. Die Vorlage verwendet ausschließlich SEC für Berichte und startet sonntags um 05:00 UTC. Dieser Abruf verbraucht keine EODHD-Einheiten.

Ein Beispiel für die Rangfolge ist das EODHD-Zeitlimit. Mit `MARKET_DATA_PROVIDERS_EODHD_TIMEOUT=60s` gilt eine Minute. Ohne diese Variable gilt der Eintrag `30s` der mitgelieferten Datei. Fehlt auch der YAML-Eintrag, verwendet der Dienst `15s`.

Compose verwendet im Container den Port `8080`. Ändere den veröffentlichten Port über `MARKET_DATA_PORT`. Beim direkten Aufruf des Go-Programms kannst du den internen Port über `MARKET_DATA_SERVER_PORT` setzen.

### Nur CSV und API

Für den Betrieb ohne automatische Anbieterabrufe ergänze in der jeweiligen `.env` diese fünf Zeilen. Die mitgelieferte YAML-Datei bleibt unverändert.

```dotenv
MARKET_DATA_PROVIDERS_EODHD_ENABLED=false
MARKET_DATA_SYNC_PRICES_ENABLED=false
MARKET_DATA_SYNC_FUNDAMENTALS_ENABLED=false
MARKET_DATA_SYNC_METADATA_ENABLED=false
MARKET_DATA_SYNC_FX_ENABLED=false
```

Damit sind EODHD und die EZB deaktiviert. Lasse auch den SEC-Kontakt leer, um manuelle SEC-Abrufe auszuschließen. Für [CSV-Importe über die API](../market-data/README.md#csv-import-in-market-data) brauchst du den Admin-Schlüssel. Der Abgleich gespeicherter Daten mit Core bleibt möglich.

### Eigene Dateien

- **Eigene Zeitpläne** – Kopiere [config.yaml](../market-data/config.yaml) nach `market-data/config.local.yaml` und setze z. B. im Hauptverzeichnis `MARKET_DATA_CONFIG_FILE=./market-data/config.local.yaml`. Git ignoriert die lokale Variante. Lasse `server.port` für Compose auf `8080`.
- **Eigene Startdaten** – Lege `currencies.csv` und `instruments.csv` z. B. unter `private/market-data-init/` ab. Verwende im Hauptverzeichnis `MARKET_DATA_INIT_DIR=./private/market-data-init`. Die Dateien werden [einmalig eingelesen](../market-data/README.md#einmalige-initialisierung).

### Direkte Anbieter in Core

Ohne Verbindung zu Market Data gelten die Einstellungen für manuelle und geplante Abrufe. Mit Verbindung nutzt Core die eigenen Anbieterzugänge nur bei manueller Auswahl von **EODHD direkt** oder **SEC EDGAR direkt**. Beide Dienste zählen ihren Verbrauch getrennt, auch wenn sie denselben Token verwenden. Die zugehörigen Symbole, Handelswährungen, SEC-Kennungen und Feeds pflegst du im Instrumentenkatalog.

| Variable | Standard | Verwendung |
| --- | --- | --- |
| `STOCKIFY_MARKET_EODHD_API_TOKEN` | leer | EODHD für Kurse und je nach Tarif auch Unternehmensberichte |
| `STOCKIFY_MARKET_EODHD_DAILY_CALLS` | `20` | Credits pro UTC-Tag, 1 für Tageskurse, zusätzlich 1 für Splits bei Wertpapieren und 10 für Berichte |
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
# Im Hauptverzeichnis mit der aktuellen .env
python3 scripts/check-config.py

# Lokaler Build mit Market-Data-Profil
python3 scripts/check-config.py -f compose.yaml -f compose.dev.yaml --profile market-data

# Für den eigenständigen Betrieb aus market-data/ starten
python3 ../scripts/check-config.py
```

Der Check prüft keine laufenden Verbindungen. `docker compose config` ohne Ausgabeoption kann Passwörter und Schlüssel anzeigen. Teile diese Ausgabe nicht.

Nach Änderungen der `.env` führe `docker compose up --wait` für Release-Images oder `docker compose -f compose.yaml -f compose.dev.yaml up --build --wait` für lokale Builds im Hauptverzeichnis aus. Ein bloßer Neustart übernimmt keine neuen Umgebungsvariablen. Mit `validate-config` prüfst du die aus ENV und YAML ermittelten Einstellungen sowie beide Startdateien. Dafür braucht der Dienst keine Datenbank oder Anbieterabfragen. Bei bereits eingerichteter, laufender Datenbank erstelle anschließend den Go-Container neu.

```sh
docker compose run --rm --no-deps market-data validate-config
docker compose up -d --force-recreate --no-deps --wait market-data
```

Für Programme außerhalb von Compose siehe [lokale Entwicklung](development.md#einzelne-dienste-ohne-compose).
