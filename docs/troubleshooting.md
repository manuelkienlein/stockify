# Fehlersuche

[Dokumentation](README.md) · [Start und Anmeldung](#start-und-anmeldung) · [Import und Bewertung](#import-und-bewertung) · [Marktdaten](#marktdaten) · [API](#api-und-berechtigungen)

## Start und Anmeldung

Führe die Prüfungen im selben Ordner und mit denselben Compose-Dateien und Profilen wie beim Start aus. Die folgenden Beispiele passen zum [lokalen Schnellstart](../README.md#lokal-ausprobieren). Bei Release-Images entfallen beide `-f`-Angaben. Verwende bei Bedarf zusätzlich `--profile market-data` vor dem Unterbefehl.

```sh
docker compose -f compose.yaml -f compose.dev.yaml config --quiet
docker compose -f compose.yaml -f compose.dev.yaml ps -a
docker compose -f compose.yaml -f compose.dev.yaml logs --tail=100 web core db
curl -fsS http://127.0.0.1:3000/backend/q/health/ready
```

Der letzte Aufruf sollte `UP` melden. Bei geändertem Web-Port passe die Adresse an. Mit `python3 scripts/check-config.py -f compose.yaml -f compose.dev.yaml` kannst du zusätzlich die wirksamen Optionen prüfen, ohne Schlüssel auszugeben.

| Symptom | So grenzt du es ein |
| --- | --- |
| Compose meldet ein fehlendes Passwort | Prüfe, ob die Datei neben `compose.yaml` wirklich `.env` heißt und `STOCKIFY_DB_PASSWORD` gesetzt ist. Beim eigenständigen Go-Dienst gilt stattdessen `market-data/.env` mit `POSTGRES_PASSWORD`. |
| Image fehlt oder die Registry verweigert den Zugriff | Prüfe Registry, Version ohne führendes `v` und Plattform. Für den lokalen Build werden beide Compose-Dateien und der vollständige Quellcode benötigt. |
| Ein Port ist belegt | Ändere den betroffenen [Hostport](configuration.md#startart-und-ports). Passe bei einem anderen Web-Port auch den Browser-Ursprung an. Die Ports im Compose-Netz bleiben gleich. |
| Web meldet Fehler, die Datenbank läuft | Prüfe zuerst die Core-Logs. Beim lokalen Build teste zusätzlich `http://127.0.0.1:8080/q/health/ready`. Funktioniert nur dieser Aufruf, prüfe die Verbindung von Nuxt zu Core. |
| PostgreSQL lehnt das Passwort nach einer Änderung ab | Die Initialisierung setzt Passwörter nur für neue Rollen. Verwende für ein bestehendes Volume die bisherigen Zugangsdaten. Lösche das Volume nicht. |
| Anmeldung hinter dem Proxy funktioniert nicht | Vergleiche Protokoll, Host und Port mit `STOCKIFY_CORS_ORIGINS`. Bei `STOCKIFY_AUTH_SECURE_COOKIE=true` über HTTPS anmelden. Der Proxy muss auch `/backend/` weiterleiten. [Zugriff von außen](installation.md#zugriff-von-außen) |
| Einstellungen aus der Datei greifen nicht | Prüfe Startverzeichnis, exportierte Shell-Variablen und aktive Profile. Erstelle die betroffenen Container mit [Compose neu](configuration.md#prüfen-und-übernehmen). |

### Nach dem Update ist das Depot leer

1. Prüfe in **Einstellungen → Konto & Sicherheit** die E-Mail-Adresse und unter **Einstellungen → Depots** das aktive Depot.
2. Erscheint eine unerwartet leere Installation, pausiere neue Registrierungen und Importe. Prüfe mit `docker compose ls` und `docker volume ls` den früheren Projektnamen und das Volume. Ein anderer Ordnername kann ein neues Compose-Projekt erzeugen.
3. Vergleiche Datenbankname und Compose-Dateien mit dem Stand vor dem Update. Stelle die bisherige Zuordnung wieder her. Fehlen Daten auch dort, prüfe die [Sicherung in einer neuen Datenbank](backup.md).

**Verwende zur Fehlersuche kein `docker compose down -v`.** Das kann im gemeinsamen Stack beide Datenbanken entfernen.

## Import und Bewertung

| Symptom | Nächster Schritt |
| --- | --- |
| Die Demo erkennt nur die Einzahlung | Prüfe, ob [Apple mit der richtigen ISIN](getting-started.md#apple-im-katalog-prüfen) im Katalog steht. Öffne die CSV danach erneut. |
| Die CSV wird abgelehnt | Prüfe die Zeichenkodierung UTF-8 und die Depotwährung. Pro Import verarbeitet Core bis zu 20.000 Buchungen und 2.000 mitgelieferte Instrumente. Brokerbuchungen gehören zu **Transaktionen**, eine Kursdatei zu **Admin → Import & Export**. |
| HTTP 413 beim Upload | Vergleiche die Grenzen des Proxys mit der Anwendung. Eine Datei mit Depotbuchungen darf bis zu 10 MiB groß sein. Für den Marktdatenimport in Core gelten bis zu 512 MiB pro Datei. Die [Go-API](../market-data/README.md#rest-api) hat eigene Grenzen. |
| Der Brokerimport wartet auf die Verwaltung | Unter **Admin → Zuordnungen** die [Kennung klären](administration.md#offene-zuordnungen). Danach im betroffenen Depot **Transaktionen → Vorgemerkte Importe → Status prüfen** wählen. |
| Die Verbindung brach beim Import ab | Im Dialog **Buchungsstand prüfen** wählen. Bei bereits gespeichertem Original kannst du die [fehlenden Buchungen übernehmen](usage.md#trade-republic-regelmäßig-importieren). |
| Die Aktienzahl ist nach einem Split unerwartet | Prüfe Vorbestand, Ex-Tag und Brokerdatum. Eine Buchung ersetzt die automatische Anpassung nur beim selben Instrument und Ex-Tag. [Splits verstehen](usage.md#aktiensplits-und-reverse-splits) |
| Research zeigt einen Kurs, die Performance hat Lücken | Prüfe die Währung des Kurses und einen verfügbaren Wechselkurs bis zum Kurstag. Für jede offene Position werden ein bekannter Bestand und ein nutzbarer Marktkurs benötigt. [Bewertung im Detail](usage.md#welcher-kurs-zählt) |

## Marktdaten

### Market Data startet mit einem Migrationsfehler

Bei `42P16` in Migration 003 hat die ältere Sicht `instrument_details` an dritter Stelle die Spalte `kind`. Bei `42P07` in Migration 002 ist `split_check` bereits vorhanden, obwohl der Dienst die Migration noch ausführen will. Meldet eine frühere Fassung zusätzlich `P0001` mit `Incompatible split_check table`, kann der Fremdschlüssel auf `instrument` fehlen. Die korrigierten Migrationen unterstützen beide Spaltenreihenfolgen und ergänzen den fehlenden Fremdschlüssel für die vorhandenen Prüfstände.

[Sichere die Market-Data-Datenbank](backup.md#market-data-sichern). Lass das Volume, die Tabellen und die Einträge in `market_data_migrations` unverändert. Die Migrationen sind ins Programm eingebettet. Starte den Dienst daher mit dem neu gebauten Image. Die folgenden Beispiele setzen eine laufende Datenbank voraus.

Für den gemeinsamen lokalen Stack mit `stockify-market-data:dev` führst du diese Befehle im Projektordner aus.

```sh
docker compose -f compose.yaml -f compose.dev.yaml --profile market-data up -d --build --no-deps --wait market-data
docker compose -f compose.yaml -f compose.dev.yaml --profile market-data logs --tail=30 market-data
curl -fsS http://127.0.0.1:8081/health
```

Für den eigenständigen Stack arbeitest du im Ordner `market-data/`.

```sh
docker compose up -d --build --no-deps --wait market-data
docker compose logs --tail=30 market-data
curl -fsS http://127.0.0.1:8081/health
```

Bei Erfolg meldet der Dienst `{"status":"ready"}`. Falls du den Port geändert hast, passe die Adresse an. Falls das Ergänzen des Fremdschlüssels mit `23503` scheitert, verweist mindestens ein Prüfstand auf ein fehlendes Instrument. Die Transaktion wird zurückgerollt. Prüfe dann zuerst, ob du das richtige Volume verwendest und ob der Katalog vollständig ist. Im gemeinsamen lokalen Stack findest du die betroffenen IDs mit folgender Abfrage.

```sh
docker compose -f compose.yaml -f compose.dev.yaml exec -T db psql -X -U stockify -d marketdata \
  -c 'SELECT sc.instrument_id FROM split_check sc LEFT JOIN instrument i ON i.id=sc.instrument_id WHERE i.id IS NULL'
```

### Der Dienst läuft, aber der Katalog ist leer

1. Prüfe, ob du den Katalog in **Stockify** oder in **Market Data** meinst. Beide haben eigene Datenbanken. Das Compose-Profil allein startet nur den Go-Dienst.
2. Prüfe lokal `curl -fsS http://127.0.0.1:8081/health`. Der Dienst sollte `{"status":"ready"}` melden. Ist der Tab **Market Data** unter **Admin → Datenabrufe** deaktiviert, prüfe [URL und Leseschlüssel in Core](installation.md#core-mit-market-data-verbinden).
3. Öffne **Datenabrufe → Market Data** und prüfe, ob das gesuchte Instrument im Dienst eine Notierung oder Berichtswährung hat. Wähle **Abrufen** für diese Zeile und prüfe **Letzter Abgleich**. Suche danach in Research nach der ISIN.
4. Fehlen Instrumente schon in Market Data, prüfe den [Erstimport](../market-data/README.md#einmalige-initialisierung). Nach seiner erfolgreichen Ausführung wirken spätere Änderungen an `init/` nur auf neue Installationen. Ergänze vorhandene Kataloge per [CSV-Import](../market-data/README.md#csv-import-in-market-data) oder [API](../market-data/README.md#stammdaten-per-api-verwalten).

### Ein Kurs oder Bericht fehlt

Bei angebundenem Market Data kannst du mit dem Leseschlüssel [das Instrument, die Notierung und den letzten Kurs prüfen](../market-data/docs/trace-a-price.md). So erkennst du, ob der Wert schon vor dem Import in Core fehlt.

| Beobachtung | Was du prüfen kannst |
| --- | --- |
| **Keine Änderung** beim Einzelabruf | Vergleiche den letzten gelieferten Kurstag mit dem gespeicherten Kurs. Ist schon der gelieferte Stand alt, prüfe den Anbieterabruf in Market Data oder wähle bewusst **EODHD direkt**. |
| **EODHD direkt** ist nicht verfügbar | Prüfe den Core-Token `STOCKIFY_MARKET_EODHD_API_TOKEN` und speichere Symbol und Kurswährung unter **EODHD-Zuordnung**. Der Token des Go-Dienstes gilt nur dort. |
| **Keine passenden Daten in Market Data** | Prüfe Zeitraum, ISIN oder Coin-Kürzel, Quelle und Anbietersymbol. Erst in Market Data den [Anbieterabruf](../market-data/README.md#synchronisierungen-starten-und-prüfen) prüfen, danach in Core erneut übernehmen. |
| Mehrere Kursreihen passen | Lade das Instrument unter **Datenabrufe → Market Data** mit **Alle Daten**. Prüfe anschließend [Notierung und Kurspräferenz](administration.md#bevorzugte-kursquelle). |
| Nur manche Instrumente werden aktualisiert | Prüfe [Abrufintervall](../market-data/README.md#abrufintervall-pro-kursquelle), letzte Versuche und [Tagesbudget](../market-data/README.md#eodhd-kontingent). Splits, Wiederholungen und Berichte können zusätzliche Einheiten verbrauchen. |
| **SEC EDGAR direkt** ist nicht verfügbar | Für den Direktabruf braucht Core eine Kontakt-E-Mail in `STOCKIFY_MARKET_SEC_CONTACT`. Die Einstellung im Go-Dienst gilt nur dort. |
| SEC-Berichte fehlen | Prüfe die CIK der Gesellschaft, die [Kontaktvariable für die Startart](configuration.md#welche-zugangsdaten-gehören-wohin) und den Zeitplan. In der Go-Vorlage ist der Berichtszeitplan deaktiviert. |
| Manuelle Kurse fehlen nach dem Abgleich | Verwende für manuelle Kurse, Wechselkurse und Berichte den [ZIP-Import mit Vorschau](../market-data/README.md#manueller-import-in-stockify). Manuelle Splits nimmt der automatische Abgleich mit. |

## API und Berechtigungen

- **401** – Prüfe, ob der Schlüssel zum angesprochenen Dienst gehört und noch gültig ist. Ein fehlerhafter Authorization-Header hat in Core Vorrang vor einem gültigen Cookie.
- **403** – Prüfe die Rolle und ob die Operation eine Sitzung voraussetzt. Für Änderungen mit Sitzung braucht Core `X-Stockify-Request: 1`. Für schreibende Zugriffe auf Market Data brauchst du dessen Admin-Schlüssel.
- **404** – Prüfe den Pfad. Über Web beginnt die Core-API mit `/backend/api/v1`. Eine fremde Depot-ID liefert ebenfalls 404.
- **409** – Lies die Fehlerdetails. Prüfe bei Abrufen laufende Aufträge, bei Buchungen die Referenz und bei Berichten die aktuelle Revision.
- **429** – Warte vor dem nächsten Versuch. Berücksichtige `Retry-After`, falls angegeben, und prüfe beim Anbieterabruf das verbleibende Kontingent.

Falls das Problem bleibt, helfen ein [reproduzierbares Beispiel und bereinigte Fehlermeldungen](../CONTRIBUTING.md#einen-fehler-melden). Entferne persönliche Daten, Tokens, Cookies und Zugangsdaten vor dem Teilen.
