# Stockify

Stockify ist eine selbst gehostete Portfolio- und Research-Anwendung. Du kannst dein Trade-Republic-Depot per CSV importieren, Käufe und Verkäufe nach FIFO auswerten und Aktien anhand ihrer Kurse und Unternehmensberichte untersuchen. Jedes Konto hat ein privates Depot. Instrumentenkatalog, Kursreihen und Kennzahlen werden innerhalb der Instanz gemeinsam gepflegt.

## Mit Docker Compose starten

Du brauchst Docker mit dem Compose-v2-Plugin. Klone das Repository oder entpacke den GitHub-Download. Führe im Ordner mit der Datei `compose.yaml` folgenden Befehl aus:

```bash
docker compose up --build --wait
```

Compose baut die Weboberfläche und die API und startet PostgreSQL. Der erste Build lädt die Abhängigkeiten herunter. Sobald die Dienste bereit sind, öffne **[Stockify auf localhost:3000](http://localhost:3000)**. Wähle **Konto erstellen**. Das erste Konto erhält Administratorrechte, weitere Konten erhalten Benutzerrechte. Für den Einstieg brauchst du keinen Marktdaten-API-Schlüssel.

Unter **Transaktionen → CSV importieren** kannst du deinen Brokerexport prüfen und anschließend übernehmen. Zum Ausprobieren liegt eine [Demo-CSV](public-assets/demo-transaktionen.csv) bei. Unter **Einstellungen → Admin → Import & Export** kannst du [Marktdaten als CSV oder ZIP teilen](docs/nutzung.md#marktdaten-teilen). Private Depots und Benutzerkonten sind vom Marktdatenexport ausgeschlossen.

Unten links unter **Einstellungen** kannst du [dein Passwort ändern und persönliche API-Schlüssel verwalten](docs/nutzung.md#einstellungen). Admins finden hier auch die Benutzerverwaltung und die gemeinsamen Katalogdaten.

## Konfigurieren und betreiben

Die Dienste sind standardmäßig nur auf dem lokalen Rechner erreichbar. Für eigene Ports, ein eigenes Datenbankpasswort oder optionale Marktdatenzugänge kopiere vor dem ersten Start `.env.example` nach `.env` und passe die gewünschten Werte an. Das Datenbankpasswort wird beim Anlegen des PostgreSQL-Volumes gesetzt. [Konfigurationsvorlage](.env.example)

| Aufgabe | Befehl im Projektordner |
| --- | --- |
| Status prüfen | `docker compose ps` |
| Startprobleme untersuchen | `docker compose logs --tail=100 frontend backend db` |
| Stoppen und Depotdaten behalten | `docker compose down` |
| Nach einem Update neu bauen und starten | `docker compose up --build --wait` |
| Datenbank sichern | `mkdir -p backups && sh backend/scripts/backup.sh backups/stockify.dump` |

PostgreSQL speichert die Daten im benannten Volume `stockify_data`. Beim Backendstart aktualisiert Flyway das Schema automatisch. Sichere die Datenbank vor einem Update. [Backup und Wiederherstellung](backend/README.md#backup-und-wiederherstellung)

## Projektstruktur

Der Browser spricht mit dem Nuxt-Server. Dieser leitet Anfragen unter `/backend` an die Quarkus-API weiter. Die API liest und schreibt in PostgreSQL.

| Pfad | Inhalt |
| --- | --- |
| [app/pages/](app/pages/) | Nuxt-Routen und Seiten |
| [app/features/](app/features/) | Komponenten, API-Zugriffe und Logik je Fachbereich |
| [app/shared/](app/shared/) | Gemeinsame Datentypen, HTTP-Client und generierte API-Modelle |
| [server/](server/) | Serverseitige Weiterleitung von Nuxt zur API |
| [backend/](backend/) | Java-API, Datenmodell, SQL-Migrationen und Betriebsskripte |
| [public-assets/](public-assets/) | Öffentlich ausgelieferte Vorlagen und Beispieldaten |
| [tests/](tests/) | Tests für Import und Auswertungen im Frontend |
| [docs/](docs/) | Bedienung und lokale Entwicklung |
| [compose.yaml](compose.yaml) | Start und Zusammenspiel der drei Dienste |

## Weiterführende Dokumentation

- [Bedienung, Depotbewertung und Trade-Republic-Import](docs/nutzung.md)
- [Externe Systeme anbinden, API-Token ausstellen und Depot abrufen](docs/api.md)
- [Lokale Entwicklung und Tests](docs/entwicklung.md)
- [Backend, REST-API, Marktdatenanbieter und Datenmodell](backend/README.md)
