# Zu Stockify beitragen

[Projektübersicht](README.md) · [Architektur](docs/architecture.md) · [Entwicklungsumgebung](docs/development.md) · [Dokumentation](docs/README.md)

Du kannst mit einem reproduzierbaren Fehlerbericht, einem verständlicheren Beispiel, einem Test oder einer Codeänderung helfen. Für die Dokumentation genügt ein Markdown-Editor. Wenn du dich in der Anwendung orientieren möchtest, starte mit dem [Beispieldepot](docs/getting-started.md).

## Einen Fehler melden

Beschreibe möglichst den kleinsten Ablauf, mit dem sich das Problem wiederholen lässt.

- **Umgebung** – Version oder Git-Commit, Betriebssystem, bei Anzeigeproblemen auch Browser.
- **Startart** – lokaler Build oder Release-Images, direkter Anbieterzugriff oder angebundenes Market Data.
- **Schritte** – Ausgangszustand, Eingaben, Reihenfolge und betroffene Seite.
- **Ergebnis** – was du erwartet hast, was du beobachtet hast und gegebenenfalls HTTP-Status oder gekürzte Fehlermeldung.

Verwende [synthetische Buchungen](web/public/demo-transaktionen.csv) oder die [Testdatei im Trade-Republic-Format](web/tests/fixtures/trade-republic-synthetic.csv). Veröffentliche keine echten Brokerdateien, Depotstände, Dumps, Cookies oder Schlüssel. Auch Dateinamen, Screenshots und die Ausgabe von `docker compose config` können private Angaben enthalten.

## Die richtige Stelle finden

| Änderung | Einstieg | Erste Prüfung aus dem Hauptverzeichnis |
| --- | --- | --- |
| Anleitung oder Beispiel | [Themenübersicht](docs/README.md) und zugehörige Markdown-Datei | Links und Beispiele in der Vorschau prüfen, `git diff --check` |
| Darstellung oder CSV-Parser | [Web-Features](web/app/features/) und [Tests](web/tests/) | Nach `npm --prefix web ci` mit `npm --prefix web test` prüfen |
| Buchungen, Rechte oder Depotberechnung | [Java-Pakete](core/src/main/java/de/stockify/) und [Tests](core/src/test/java/de/stockify/) | `mvn -f core/pom.xml test` |
| Core-API | [Vertrag und Client gemeinsam ändern](docs/development.md#api-vertrag-ändern) | `npm --prefix web run api:check` und Core-Tests |
| Go-Dienst oder dessen API | [Market Data](market-data/README.md#entwicklung-und-tests) und [OpenAPI](market-data/openapi.yaml) | `(cd market-data && go test ./...)` |
| Compose oder Umgebungsvariablen | [Konfiguration](docs/configuration.md), Compose-Dateien und betroffene `.env.example` | `python3 tests/integration/test_configuration.py -v` |

### Beispiel für eine erste Änderung

Angenommen, eine CSV mit zwei gültigen und einer fehlerhaften Zeile verliert beim Import die letzte gültige Buchung.

1. Lege auf einem eigenen Branch einen kleinen Test in [web/tests/](web/tests/) an. Nutze erfundene Werte und prüfe sowohl die importierbaren Buchungen als auch die gemeldete Zeilennummer.
2. Führe `npm --prefix web test` aus und prüfe, ob der Test das beobachtete Problem trifft.
3. Passe den [Parser](web/app/features/transactions/utils/transaction-csv.ts) an. Prüfe bei Änderungen an der Vorschau auch den [Importdialog](web/app/features/transactions/components/TransactionsImport.vue) und die [Importregeln in Core](core/src/main/java/de/stockify/ledger/).
4. Wiederhole die Tests und prüfe die Vorschau mit der synthetischen Datei. Aktualisiere die [Bedienungsanleitung](docs/usage.md#trade-republic-regelmäßig-importieren), falls sich das sichtbare Verhalten ändert.

## Einen Pull Request vorbereiten

- Halte die Änderung auf eine Aufgabe begrenzt. Beschreibe im Pull Request das Problem, die Lösung und wie andere sie prüfen können.
- Prüfe die betroffenen Komponenten mit den [lokalen Befehlen](docs/development.md#prüfungen). Nenne die ausgeführten Tests und offene Prüfungen. Verwende für [Integrationstests](docs/development.md#integrationstests) eine eigene Testdatenbank.
- Wenn sich ein API-Vertrag ändert, aktualisiere Beispiele, Verbraucher und Vertragstests. Erzeuge den Web-Client mit dem Generator. Halte nötige Migrations- oder Konfigurationsschritte in der passenden Anleitung fest.
- Verwende in der deutschsprachigen Dokumentation die Bezeichnungen der Oberfläche. Gib bei Befehlen den Arbeitsordner, Voraussetzungen und ein erkennbares Ergebnis an. Verlinke ausführliche Referenzen von der [Themenübersicht](docs/README.md) aus.
- Prüfe mit `git status --short`, `git diff --check` und vor dem Commit mit `git diff --cached`, welche Änderungen du weitergibst. Achte besonders auf lokale Konfiguration, Testdaten und unbeabsichtigte Änderungen.

Die [CI](.github/workflows/ci.yml) prüft Web, Core, Market Data und deren Zusammenspiel. Details zu [Tests und Releases](docs/development.md#integrationstests) stehen in der Entwicklungsanleitung.
