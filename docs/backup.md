# Backup und Wiederherstellung

[Dokumentation](README.md) · [Administration](administration.md) · [Updates](installation.md#updates)

## Was gehört zur Sicherung?

| Bestandteil | Inhalt | Vorgehen |
| --- | --- | --- |
| Core-Datenbank | Konten, Depots, Journal, hochgeladene Originale, Katalog und lokale Marktdaten | [Backup-Skript und Wiederherstellungsprobe](#core-sichern-und-prüfen) |
| Optionale Market-Data-Datenbank | Eigener Katalog, Kursquellen, Historie und Synchronisierungsaufträge | [Separater Dump und Test](#market-data-sichern) |
| Betriebsdaten | Version oder Commit, Compose-Dateien, Projektname, Profile, `.env`, eigene YAML und Startdateien | Getrennt und zugriffsgeschützt ablegen. Halte die verwendeten Pfade fest. |

Ein [Katalogexport](administration.md#marktdaten-teilen) lässt Konten und Depotbuchungen aus. Für den Umzug einer Installation brauchst du die Datenbanksicherungen. Plane bei einem gemeinsamen Sicherungszeitpunkt eine Schreibpause ein und lasse laufende Importe abschließen. Zwei einzelne Dumps können sonst unterschiedliche Stände enthalten.

## Core sichern und prüfen

Die Skripte [backup.sh](../scripts/backup.sh) und [restore-check.sh](../scripts/restore-check.sh) benötigen eine POSIX-Shell und Docker Compose. Bei einer Installation nur mit Images kannst du den Ordner `scripts/` aus der passenden Version neben die Compose-Datei kopieren. Führe die Befehle im Projektordner bei laufendem PostgreSQL-Container aus. Im Entwicklungsbetrieb verwende dieselben Compose-Dateien wie beim Start, etwa mit `export COMPOSE_FILE=compose.yaml:compose.dev.yaml` unter Linux oder macOS.

```bash
(
  set -eu
  umask 077
  mkdir -p backups
  stamp=$(date +%Y%m%d_%H%M%S)
  dump="backups/stockify-$stamp.dump"
  sh scripts/backup.sh "$dump"
  sh scripts/restore-check.sh "$dump" "stockify_restore_$stamp"
)
```

**Erfolg prüfen.** Beide Skripte müssen ohne Fehler enden. Vergleiche die ausgegebenen Werte für `portfolios`, `entries` und `prices` mit dem erwarteten Datenbestand. Prüfe bei einem Fehler zuerst die letzte Meldung und verwende für den nächsten Versuch einen neuen Zielnamen.

Die Wiederherstellungsprobe legt eine neue Datenbank an, lädt den Dump transaktional und zählt Depots, Buchungen und Kurse. Sie prüft zusätzlich die Kurszuordnung, die Eigentümer der Berichtsreihen und die Zuordnung jeder Revision zum richtigen Kennzahlensatz. Wähle pro Probe einen frischen Namen mit Präfix `stockify_restore_`. Das Volume und die Dumps enthalten echte Finanzdaten. Bewahre die Sicherung getrennt vom Docker-Volume auf. Die Probe lässt die neue Datenbank für eine manuelle Prüfung bestehen. Sie überschreibt die aktive Datenbank nicht.

Die Probe setzt das aktuelle Core-Schema voraus. Sie prüft die Stückzahl gebuchter Splits und das Datum der Wechselkurse für jede im Backup enthaltene Depotwährung. Fehlt für einen Kurstag ein passender Wechselkurs, überspringt die Prüfung diese Umrechnung. Liefert die Umrechnung einen Wechselkurs ohne Datum oder mit einem Datum nach dem Kurstag, schlägt die Prüfung fehl.

Mit `STOCKIFY_NATIVE_PG=1` verwenden Sicherung und Wiederherstellung lokale PostgreSQL-Programme und die üblichen PG-Verbindungsvariablen. Für die Sicherung ist `PGDATABASE` erforderlich. Das Restore-Ziel muss ein neuer Name mit dem Präfix `stockify_restore_` sein.

## Market Data sichern

Im gemeinsamen Compose-Stack liegen `stockify` und `marketdata` im selben Volume. Das Stockify-Skript sichert ausschließlich die Datenbank von Core. Für Market Data erstellst du einen zweiten Dump und prüfst ihn in einer neuen Datenbank mit den Tabellen des Go-Dienstes.

Wähle die passenden Rollen im folgenden Beispiel. Der Dateipfad ist relativ zum Ordner, in dem du den Befehl ausführst.

| Startart | Arbeitsordner | `db_user` für die Sicherung | `owner` für die Probe |
| --- | --- | --- | --- |
| Gemeinsamer Stack mit Release-Images | Projektordner | `stockify` | `marketdata` |
| Gemeinsamer lokaler Build | Projektordner | `stockify` | `stockify` |
| Eigenständiger Go-Dienst | `market-data/` | `marketdata` | `marketdata` |

Das Beispiel verwendet die Rollen für Release-Images. Die Testdatenbank bleibt für die Prüfung erhalten. Für eine bereits vorhandene Sicherung setze `dump` auf deren Pfad und überspringe die Zeile mit `pg_dump`.

```sh
(
  set -eu
  umask 077
  set -C
  db_user=stockify
  owner=marketdata
  mkdir -p backups
  stamp=$(date +%Y%m%d_%H%M%S)
  dump="backups/marketdata-$stamp.dump"
  target="marketdata_restore_$stamp"
  docker compose exec -T db pg_dump -U "$db_user" -d marketdata -Fc > "$dump"
  docker compose exec -T db pg_restore --list < "$dump" > /dev/null
  docker compose exec -T db createdb -U "$db_user" -O "$owner" -T template0 "$target"
  docker compose exec -T db pg_restore -U "$db_user" --role="$owner" \
    --single-transaction --no-owner --no-acl -d "$target" < "$dump"
  docker compose exec -T db psql -X -v ON_ERROR_STOP=1 -U "$db_user" -d "$target" \
    -c 'SELECT (SELECT count(*) FROM instrument) AS instruments,
               (SELECT count(*) FROM daily_price) AS prices,
               (SELECT count(*) FROM exchange_rate) AS rates'
)
```

Vergleiche die Anzahlen mit dem Bestand zum Sicherungszeitpunkt. Bei einer frischen Installation können Kurse und Wechselkurse noch fehlen. Eine abgebrochene Sicherung kann eine unvollständige Datei hinterlassen. Bewahre die letzte erfolgreich geprüfte Kopie weiter auf.

## Eine Wiederherstellung übernehmen

Unterbrich vor dem Umstieg die Schreibzugriffe und sichere den aktuellen Stand. Verwende die zur Sicherung passende Anwendungsversion. Die folgenden Werte stehen direkt in den Compose-Dateien. Eine neue Variable nur in `.env` ändert sie nicht.

- **Core.** Ersetze bei `core.environment.STOCKIFY_JDBC_URL` den Datenbanknamen am Ende der URL durch den geprüften Namen. Aktualisiere auch `db.environment.POSTGRES_DB` für das Backup-Skript und den Datenbanknamen im Healthcheck von `db`. Der Benutzer bleibt `stockify`.
- **Market Data.** Ändere bei `market-data.environment.DATABASE_URL` nur `dbname=marketdata` auf den geprüften Namen. Beim lokalen Build überschreibt `compose.dev.yaml` die Verbindung. Beim eigenständigen Betrieb passe zusätzlich `POSTGRES_DB` und den Healthcheck in `market-data/compose.yaml` an. Der Hilfsdienst im gemeinsamen Stack prüft weiterhin die ursprüngliche Datenbank `marketdata`. Berücksichtige den abweichenden Namen bei künftigen Dumps und Updates.

Behalte das bestehende Volume und die Zugangsdaten bei. Prüfe mit `docker compose config --quiet` die Dateisyntax.

Starte den Stack mit `docker compose up --wait` und den bisherigen Dateien und Profilen. Vergleiche vor der Freigabe Depotbestand, letzte Buchungen und Kurse. Prüfe bei Market Data zusätzlich den [Status](../market-data/README.md#status-und-prometheus). Dokumentiere den geänderten Datenbanknamen auch für das nächste Update. Die zuvor aktive Datenbank bleibt erhalten.
