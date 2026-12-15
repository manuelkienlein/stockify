# Installation und Updates

Stockify verwendet standardmäßig drei Linux-Container. Web liefert die Oberfläche aus und leitet API-Anfragen an Core weiter. Core verwaltet die Daten in PostgreSQL 17. Docker Compose legt dafür das benannte Volume `stockify_data` an. Der tatsächliche Volume-Name enthält auch den Compose-Projektnamen.

## Neue Installation

1. Installiere Docker mit Compose v2 und verwende Linux-Container. Das gilt auch für Docker Desktop unter Windows.
2. Lege einen festen Ordner für die Installation an. Kopiere [compose.yaml](../compose.yaml) und [.env.example](../.env.example) aus derselben Version hinein. Für den lokalen Build brauchst du das gesamte Repository.
3. Speichere die Vorlage als `.env`. Setze ein eigenes `STOCKIFY_DB_PASSWORD`. Ein Beispiel für einen Passwortgenerator ist `openssl rand -hex 32`. Alle weiteren [Einstellungen](configuration.md) sind optional.
4. Für den Image-Betrieb wähle eine veröffentlichte Version, beispielsweise `STOCKIFY_VERSION=1.2.3` für den Git-Tag `v1.2.3`. Die Angabe dient als Beispiel. Solange keine Images veröffentlicht sind, verwende den [lokalen Build](development.md).

Führe im Installationsordner mit veröffentlichten Images diese Befehle aus.

```sh
docker compose config --quiet
docker compose pull
docker compose up --wait
docker compose ps
```

Öffne [localhost:3000](http://localhost:3000) und erstelle das Administratorkonto. Unter [Bereitschaft](http://localhost:3000/backend/q/health/ready) meldet die API bei erfolgreicher Datenbankverbindung `UP`. Bei Problemen zeigt `docker compose logs --tail=100 web core db` die letzten Meldungen.

Nur der Web-Port ist über die Loopback-Adresse des Hosts erreichbar. Für einen entfernten Server kannst du zunächst einen SSH-Tunnel verwenden, etwa `ssh -L 3000:127.0.0.1:3000 nutzer@server`. Bei einem Reverse Proxy auf dem Host leite die gesamte Domain an den Web-Port weiter. Richte HTTPS ein und setze [Cookie und Ursprung](configuration.md#startart-und-ports) für die öffentliche Adresse. Die Registrierung weiterer Benutzer ist offen. Beschränke den Zugang für eine private Instanz auch am Proxy.

## Market Data aktivieren

Das optionale Profil startet [Market Data](../market-data/README.md) mit einer eigenen Datenbank auf dem PostgreSQL-Server von Stockify. Beim Self-Hosting erhält der Dienst einen eigenen Benutzer. In der [lokalen Entwicklung](development.md#lokaler-stack) verwenden beide Dienste den Benutzer `stockify` und sein Passwort.

Für den Wechsel von einer älteren Market-Data-Version auf das [neue Initialschema](../market-data/README.md#einmalige-initialisierung) muss die Datenbank `marketdata` leer sein. Die Core-Datenbank bleibt erhalten. Lösche dafür keinesfalls das gemeinsame PostgreSQL-Volume.

1. Bei einer Installation mit veröffentlichten Images lege neben `compose.yaml` einen Ordner `market-data/` an. Kopiere [config.yaml](../market-data/config.yaml) sowie den Ordner [init/](../market-data/init/) mit `instruments.csv` und `currencies.csv` aus derselben Version hinein. Auch für [reinen CSV-Betrieb](configuration.md#nur-csv-und-api) genügt dieselbe YAML-Datei. Im Quellcode sind die Dateien bereits enthalten.
2. Setze in der **.env im Hauptverzeichnis** den Wert `MARKET_DATA_API_KEY` und beim Self-Hosting zusätzlich `MARKET_DATA_DB_PASSWORD`. Erzeuge für jeden Wert ein eigenes Geheimnis mit `openssl rand -hex 32`. Behalte `STOCKIFY_DB_PASSWORD` bei. Setze zusätzlich `MARKET_DATA_ADMIN_KEY`, wenn du über die [Market-Data-API](../market-data/README.md#rest-api) Stammdaten ändern, CSV-Dateien importieren oder Abrufe starten möchtest.
3. Ergänze `COMPOSE_PROFILES=market-data`, wenn das Profil bei allen Compose-Aufrufen aktiv sein soll. Alternativ gib es wie unten beim Aufruf an.

```sh
docker compose --profile market-data up --wait
curl -fsS http://127.0.0.1:8081/health/ready
```

Beim Self-Hosting prüft `market-data-init` die Rolle und die Datenbank `marketdata`, legt fehlende Einträge an und beendet sich. Das funktioniert auch bei einem vorhandenen Stockify-Volume. Ein vorhandenes Passwort bleibt erhalten. Der Go-Dienst erhält nur seine eigenen Zugangsdaten. Die bestehende PostgreSQL-Administratorrolle `stockify` hat weiterhin Zugriff auf den gesamten Server.

Die [Zeitpläne in Market Data](../market-data/README.md#zeitplanung) laufen unabhängig von Core. Für eine sofortige Abfrage verwende `docker compose --profile market-data exec market-data market-data sync`. Du kannst Daten [manuell als ZIP importieren](../market-data/README.md#manueller-import-in-stockify) oder Core mit dem Dienst verbinden.

Ist Core bereits verbunden, entferne zuerst wie [unten beschrieben](#core-mit-market-data-verbinden) die Verbindung. Zum Abschalten stoppe den Dienst mit `docker compose --profile market-data stop market-data` und entferne bei Bedarf `COMPOSE_PROFILES` aus der `.env`. Beide Datenbanken bleiben erhalten. Sichere sie [getrennt](backup.md#market-data-sichern).

### Core mit Market Data verbinden

Für den gemeinsamen Stack ergänze in der `.env` im Hauptverzeichnis **unterhalb** von `MARKET_DATA_API_KEY` diese beiden Zeilen. Compose setzt den bereits vorhandenen Leseschlüssel ein.

```dotenv
STOCKIFY_MARKET_DATA_URL=http://market-data:8080
STOCKIFY_MARKET_DATA_API_KEY=${MARKET_DATA_API_KEY}
```

Starte den Stack mit dem aktualisierten Core und Web erneut. Für veröffentlichte Images verwende `docker compose --profile market-data up -d --wait`. Beim [lokalen Build](development.md#lokaler-stack) verwende aus dem Hauptverzeichnis

```sh
docker compose -f compose.yaml -f compose.dev.yaml --profile market-data up -d --build --wait
```

Bei einer separaten Instanz trägst du ihre von Core aus erreichbare URL und direkt ihren Leseschlüssel ein. Für externe Verbindungen verwende HTTPS. `127.0.0.1` in einem Container bezeichnet den Container selbst. Das Profil ist bei einem externen Dienst entbehrlich.

Starte unter **Einstellungen → Admin → Datenabrufe → Mit Market Data synchronisieren** den ersten Import oder warte auf den nächsten [geplanten Abgleich](configuration.md#zeitpläne-in-core). Core verwendet den Dienst auch für Einzelabrufe. Bei einem Fehler erscheint eine Meldung und Core löst keinen kostenpflichtigen Direktabruf aus.

Für den Wechsel zurück entferne `STOCKIFY_MARKET_DATA_URL` und `STOCKIFY_MARKET_DATA_API_KEY` und erstelle den Core-Container mit den bisherigen Anbieterzugängen neu. Ein einzelner gesetzter Wert verhindert den Core-Start. Die bereits gespeicherten Daten bleiben erhalten.

## Umstieg von frontend und backend auf web und core

Führe vor dem Wechsel eine [Sicherung](backup.md) durch. Verwende denselben Projektordner oder denselben Compose-Projektnamen wie bisher, damit Compose weiter dasselbe Volume einbindet. Der Dienst `db`, der Benutzer, der Datenbankname und der Volume-Schlüssel bleiben gleich.

- Verwende deine bestehende `.env`. Falls du das frühere Standardpasswort genutzt hast, übernimm dessen Wert aus der bisherigen `application.properties` in `STOCKIFY_DB_PASSWORD`. Ein anderer Eintrag ändert das Passwort im vorhandenen Volume nicht. Ersetze den früheren Standardwert vor einer Freigabe sowohl in PostgreSQL als auch in der `.env`.
- Stoppe die alten Dienste vor dem ersten Start der neuen Version. Wenn die neue Compose-Datei bereits vorliegt, räumt `docker compose down --remove-orphans` im bisherigen, ausschließlich für Stockify genutzten Compose-Projekt auch die früheren Container auf. Verwende **kein** `-v`.
- Starte die gewünschte Variante und prüfe das vorhandene Depot. Erscheint unerwartet die Ersteinrichtung, kontrolliere zuerst Projektnamen und Volume.

Der Webpfad `/backend/api/v1` bleibt erhalten. Direkte Zugriffe über die Ports 8080 und 5432 sind in der [Entwicklungsvariante](development.md) verfügbar.

## Updates

1. Plane eine Schreibpause ein und erstelle eine [geprüfte Sicherung](backup.md). Notiere die bisherige Version.
2. Übernimm Änderungen der Compose-Datei und der [Konfigurationsvorlage](../.env.example) aus dem neuen Release. Setze über `STOCKIFY_VERSION` die gemeinsame Version der Images. Erhalte eigene Änderungen an der Instrumentenliste und der YAML-Konfiguration.
3. Führe `docker compose pull` und `docker compose up --wait` mit den gewünschten Profilen aus. Core und Market Data migrieren beim Start jeweils ihre eigene Datenbank.
4. Prüfe Status, Anmeldung und Depot. Nach einem Schemawechsel erfordert eine Rückkehr gegebenenfalls die passende Sicherung und die dazugehörige Anwendungsversion.

Mit `docker compose down` stoppst du die Installation und behältst das Volume. Bei aktivem Profil verwenden beide Datenbanken dasselbe Volume. **`docker compose down -v` löscht damit auch beide Datenbanken.**
