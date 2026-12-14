# Backup und Wiederherstellung

Die Skripte [backup.sh](../scripts/backup.sh) und [restore-check.sh](../scripts/restore-check.sh) benötigen eine POSIX-Shell und Docker Compose. Bei einer Installation nur mit Images kannst du den Ordner `scripts/` aus der passenden Version neben die Compose-Datei kopieren. Führe die Befehle im Projektordner bei laufendem PostgreSQL-Container aus. Im Entwicklungsbetrieb verwende dieselben Compose-Dateien wie beim Start, etwa mit `export COMPOSE_FILE=compose.yaml:compose.dev.yaml` unter Linux oder macOS.

```bash
mkdir -p backups
stamp=$(date +%Y%m%d_%H%M%S)
dump="backups/stockify-$stamp.dump"
sh scripts/backup.sh "$dump"
sh scripts/restore-check.sh "$dump" "stockify_restore_$stamp"
```

Die Wiederherstellungsprobe legt eine neue Datenbank an, lädt den Dump transaktional und zählt Depots, Buchungen und Kurse. Ab V18 prüft sie zusätzlich die Kurszuordnung, die Eigentümer der Berichtsreihen und die Zuordnung jeder Revision zum richtigen Kennzahlensatz. Wähle pro Probe einen frischen Namen mit Präfix `stockify_restore_`. Das Volume und die Dumps enthalten echte Finanzdaten. Bewahre die Sicherung getrennt vom Docker-Volume auf. Die Probe lässt die neue Datenbank für eine manuelle Prüfung bestehen. Sie überschreibt die aktive Datenbank nicht.

Ab V19 prüft die Wiederherstellungsprobe auch die Stückzahl gebuchter Splits und den Ausschluss zukünftiger Wechselkurse. Mit `STOCKIFY_NATIVE_PG=1` verwenden Sicherung und Wiederherstellung lokale PostgreSQL-Programme und die üblichen PG-Verbindungsvariablen. Für die Sicherung ist `PGDATABASE` erforderlich. Das Restore-Ziel muss ein neuer Name mit dem Präfix `stockify_restore_` sein.

## Eine Wiederherstellung übernehmen

Unterbrich vor dem Umstieg die Schreibzugriffe und sichere den aktuellen Stand. Prüfe, ob die eingesetzte Core-Version zur Sicherung passt. Trage in der Compose-Konfiguration für Core bei `STOCKIFY_JDBC_URL` den Namen der erfolgreich geprüften Datenbank anstelle von `stockify` ein. Verwende denselben Namen bei `POSTGRES_DB` für den Dienst `db`, damit spätere Backups und der Healthcheck auf die richtige Datenbank zugreifen. Behalte das bestehende Volume und die Zugangsdaten bei.

Starte den Stack mit `docker compose up --wait` und vergleiche vor der Freigabe Depotbestand, letzte Buchungen und Kurse. Dokumentiere den geänderten Datenbanknamen auch für das nächste Update. Die zuvor aktive Datenbank bleibt erhalten.
