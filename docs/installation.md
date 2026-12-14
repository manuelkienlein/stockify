# Installation und Updates

Stockify verwendet drei Linux-Container. Web liefert die Oberfläche aus und leitet API-Anfragen an Core weiter. Core verwaltet die Daten in PostgreSQL 17. Docker Compose legt dafür das benannte Volume `stockify_data` an. Der tatsächliche Volume-Name enthält auch den Compose-Projektnamen.

## Neue Installation

1. Installiere Docker mit Compose v2 und verwende Linux-Container. Das gilt auch für Docker Desktop unter Windows.
2. Lege einen festen Ordner für die Installation an. Kopiere [compose.yaml](../compose.yaml) und [.env.example](../.env.example) aus derselben Version hinein. Für den lokalen Build brauchst du das gesamte Repository.
3. Speichere die Vorlage als `.env`. Setze ein eigenes `STOCKIFY_DB_PASSWORD`. Ein Beispiel für einen Passwortgenerator ist `openssl rand -hex 32`. Konfiguriere optional die [Marktdatenanbieter](configuration.md).
4. Für den Image-Betrieb wähle eine veröffentlichte Version, beispielsweise `STOCKIFY_VERSION=1.2.3` für den Git-Tag `v1.2.3`. Die Angabe dient als Beispiel. Solange keine Images veröffentlicht sind, verwende den [lokalen Build](development.md).

Führe im Installationsordner mit veröffentlichten Images diese Befehle aus.

```sh
docker compose config --quiet
docker compose pull
docker compose up --wait
docker compose ps
```

Öffne [localhost:3000](http://localhost:3000) und erstelle das Administratorkonto. Unter [Bereitschaft](http://localhost:3000/backend/q/health/ready) meldet die API bei erfolgreicher Datenbankverbindung `UP`. Bei Problemen zeigt `docker compose logs --tail=100 web core db` die letzten Meldungen.

Nur der Web-Port ist über die Loopback-Adresse des Hosts erreichbar. Für einen entfernten Server kannst du zunächst einen SSH-Tunnel verwenden, etwa `ssh -L 3000:127.0.0.1:3000 nutzer@server`. Bei einem Reverse Proxy auf dem Host leite die gesamte Domain an den Web-Port weiter. Richte HTTPS, sichere Cookies und den korrekten Ursprung ein. Die Registrierung weiterer Benutzer ist offen. Beschränke den Zugang für eine private Instanz auch am Proxy.

## Umstieg von frontend und backend auf web und core

Führe vor dem Wechsel eine [Sicherung](backup.md) durch. Verwende denselben Projektordner oder denselben Compose-Projektnamen wie bisher, damit Compose weiter dasselbe Volume einbindet. Der Dienst `db`, der Benutzer, der Datenbankname und der Volume-Schlüssel bleiben gleich.

- Verwende deine bestehende `.env`. Falls du das bisherige Standardpasswort genutzt hast, ergänze `STOCKIFY_DB_PASSWORD=stockify-local`. Ein anderer Eintrag ändert das Passwort im vorhandenen Volume nicht.
- Stoppe die alten Dienste vor dem ersten Start der neuen Version. Wenn die neue Compose-Datei bereits vorliegt, räumt `docker compose down --remove-orphans` im bisherigen, ausschließlich für Stockify genutzten Compose-Projekt auch die früheren Container auf. Verwende **kein** `-v`.
- Starte die gewünschte Variante und prüfe das vorhandene Depot. Erscheint unerwartet die Ersteinrichtung, kontrolliere zuerst Projektnamen und Volume.

Der Webpfad `/backend/api/v1` bleibt erhalten. Direkte Zugriffe über die Ports 8080 und 5432 sind in der [Entwicklungsvariante](development.md) verfügbar.

## Updates

1. Plane eine Schreibpause ein und erstelle eine [geprüfte Sicherung](backup.md). Notiere die bisherige Version.
2. Übernimm Änderungen der Compose-Datei und der [Konfigurationsvorlage](../.env.example) aus dem neuen Release. Setze beide Images über `STOCKIFY_VERSION` auf dieselbe Version.
3. Führe `docker compose pull` und `docker compose up --wait` aus. Flyway migriert beim Start von Core automatisch das Schema.
4. Prüfe Status, Anmeldung und Depot. Nach einem Schemawechsel erfordert eine Rückkehr gegebenenfalls die passende Sicherung und die dazugehörige Anwendungsversion.

Mit `docker compose down` stoppst du die Installation und behältst das Volume. `docker compose down -v` löscht auch die Datenbank.
