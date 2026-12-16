# Stockify

Mit Stockify verwaltest du dein Depot auf einem eigenen Server oder deinem Rechner. Importiere Buchungen von Trade Republic, erfasse Käufe und Verkäufe von Hand und verfolge, wie sich dein Vermögen entwickelt. In **Research** kannst du Kurse, Dividenden und Unternehmensberichte mit deinen eigenen Transaktionen vergleichen.

Jedes Konto verwaltet eigene Depots mit jeweils einer Watchlist. Den Wertpapierkatalog, Kurse und Unternehmensdaten teilen sich alle Konten einer Installation. Für den Einstieg genügen deine Buchungen. Kurse kannst du später von Hand, per Datei oder automatisch ergänzen.

**[Dokumentation](docs/README.md)** · [Erste Schritte](docs/getting-started.md) · [Self-Hosting](docs/installation.md) · [Mitwirken](CONTRIBUTING.md)

## Lokal ausprobieren

Du brauchst den vollständigen Quellcode und Docker mit Compose ab Version 2 für Linux-Container. Führe die Befehle im Hauptverzeichnis aus. Node.js, Java und Go werden für diesen Start auf dem Rechner nicht benötigt.

1. Kopiere bei der **ersten Einrichtung** [.env.example](.env.example) als `.env`, zum Beispiel mit `cp -n .env.example .env` unter Linux oder macOS. Behalte bei einer bestehenden Installation die Datei und das bisherige Datenbankpasswort.
2. Trage in der Zeile `STOCKIFY_DB_PASSWORD=` ein eigenes Passwort ein. Mit `openssl rand -hex 32` kannst du eines erzeugen. Das ist die einzige Pflichtangabe.
3. Starte die Weboberfläche, die API und PostgreSQL aus dem Quellcode.

```sh
docker compose -f compose.yaml -f compose.dev.yaml up --build --wait
```

Öffne [Stockify auf localhost:3000](http://localhost:3000) und wähle **Konto erstellen**. **Das erste Konto erhält Adminrechte.** Lege es an, bevor du anderen Zugriff gibst. Die [Bereitschaftsprüfung](http://localhost:3000/backend/q/health/ready) sollte `UP` melden. Bei Problemen hilft die [Fehlersuche](docs/troubleshooting.md).

Im leeren Depot kannst du **Beispiel ohne Buchung ansehen** öffnen oder mit der [Demo-Anleitung](docs/getting-started.md#beispieldepot-mit-drei-buchungen) drei Buchungen in einem separaten Depot ausprobieren.

Mit diesem Befehl beendest du die lokale Installation. Die Datenbank bleibt im Docker-Volume erhalten.

```sh
docker compose -f compose.yaml -f compose.dev.yaml down
```

## Welche Daten brauche ich?

| Was du tun möchtest | Was du dafür brauchst |
| --- | --- |
| Einzahlungen, Bestände, Dividenden und realisierte Gewinne prüfen | [Buchungen importieren oder erfassen](docs/usage.md) |
| Depotwert und Performance im Zeitverlauf sehen | [Historische Kurse](docs/administration.md#kurse-aus-einer-anderen-anwendung-importieren) und bei Fremdwährungen [Wechselkurse](docs/usage.md#fremdwährungen) |
| Kurse und Berichte automatisch aktualisieren | [Anbieter direkt in Core einrichten](docs/configuration.md#direkte-anbieter-in-core) oder den [optionalen Dienst Market Data anbinden](docs/installation.md#core-mit-market-data-verbinden) |
| Ein eigenes Skript anbinden | [Persönlicher API-Schlüssel und erste Abfrage](docs/api.md#erste-abfrage) |

## Projektaufbau

[Web](web/README.md) liefert die Nuxt-Oberfläche. [Core](core/README.md) verwaltet Konten, Buchungen und Bewertungen mit Quarkus und PostgreSQL. [Market Data](market-data/README.md) ist ein eigenständig nutzbarer Go-Dienst für Kurse, Splits, Wechselkurse und Berichte.

Das [Architekturbild](docs/architecture.md) zeigt, wie die Teile zusammenarbeiten. Das [Datenmodell](docs/data-model.md) erklärt am Beispiel einer Aktie, was Instrument, Listing und Feed bedeuten und wie daraus ein Depotwert entsteht.

Für den dauerhaften Betrieb findest du Anleitungen zu [Konfiguration](docs/configuration.md), [Administration](docs/administration.md), [Sicherungen](docs/backup.md) und [Updates](docs/installation.md#updates). Wer am Projekt arbeitet, findet hier die [lokale Entwicklungsumgebung und Tests](docs/development.md).

**Private Daten schützen.** Lege echte Brokerexporte außerhalb von Web und Core ab, zum Beispiel im lokal ignorierten Ordner `private/`. Alles unter `web/public/` ist öffentlich abrufbar. Teile keine Zugangsdaten, Datenbanksicherungen oder persönlichen Depotdaten in Issues und Pull Requests.
