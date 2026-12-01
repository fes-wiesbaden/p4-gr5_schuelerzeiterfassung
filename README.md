# Anwesenheitserfassung

RFID-basierte Anwesenheitserfassung für Schulklassen mit wechselnden
Raumbelegungen. Das Repository enthält Spring-Backend, Vue-Weboberfläche,
JavaFX-Terminal und ESP32-Firmware. Diese Anleitung richtet sich an
Projektentwickler.

[![Qualitätsprüfungen](https://github.com/fes-wiesbaden/p4-gr5_schuelerzeiterfassung/actions/workflows/quality.yml/badge.svg?branch=main)](https://github.com/fes-wiesbaden/p4-gr5_schuelerzeiterfassung/actions/workflows/quality.yml)

## Entwicklungsumgebung

| Komponente | Ausführung | Aufgabe/Zugang |
| --- | --- | --- |
| `tls-init` | Docker, einmalig | Lokale Zertifikate und Truststore erzeugen |
| MySQL 8 | Docker | Datenbank auf `127.0.0.1:3306` |
| nginx | Docker | JavaFX-mTLS auf Port `8444`; Proxy zum lokalen Backend |
| Spring Boot | Lokal, Java 21 | Backend auf Port `8080` |
| Vue/Vite | Lokal, Node.js | Browser über `https://<TLS_HOST>:5173/`; `/api/`-Proxy zum Backend |
| JavaFX | Lokal, Java 21 | RFID-Terminal; [Einrichtung](terminal/README.md) |

Der Browser verwendet Vite. nginx ist für den Terminalzugang bestimmt und
leitet `POST /api/scans` an `host.docker.internal:8080` weiter. Port `8444`
ist keine Browser-Oberfläche.

## Starten

Voraussetzungen: Docker Engine mit Docker Compose, Java 21, Maven 3.8+,
Node.js 22.12+ und npm. Befehle aus dem Repository-Hauptverzeichnis ausführen.

### Konfiguration

Bei der ersten Einrichtung, sofern `.env` noch nicht existiert:

```sh
cp .env.example .env
```

Vor dem Start `.env` prüfen:

| Einstellung | Bedeutung |
| --- | --- |
| `TLS_HOST` | Host/IP in den Zertifikaten; Standard `127.0.0.1` |
| `HOST_UID`, `HOST_GID` | Unter Linux Werte aus `id -u` und `id -g`; unter Docker Desktop für Windows Standard `1000` |
| `MYSQL_DATABASE`, `MYSQL_USER`, `MYSQL_PASSWORD` | Zugangsdaten für die lokale Datenbank |
| `MYSQL_ROOT_PASSWORD` | Root-Passwort des MySQL-Containers, auch für dessen Healthcheck |

Das Backend liest `.env` nicht. Seine Standardwerte entsprechen
`.env.example`; geänderte Zugangsdaten beim Backendstart über `DB_NAME`,
`DB_USER` und `DB_PASSWORD` übergeben.

### Infrastruktur

```sh
docker compose up --build -d
docker compose ps
```

Vor dem Backendstart muss MySQL `healthy` sein. `tls-init` beendet sich nach
der Zertifikatserzeugung; MySQL und nginx laufen weiter.

### Backend und Frontend

In getrennten Terminals starten:

```sh
mvn -pl backend spring-boot:run
```

```sh
npm --prefix frontend ci
npm --prefix frontend run dev
```

Vite leitet `/api/` an `http://127.0.0.1:8080` weiter. Nach dem
[CA-Import](#tls-und-terminal) die Weboberfläche auf `https://<TLS_HOST>:5173/`
öffnen, standardmäßig `https://127.0.0.1:5173/`.

### Codex-Demo

Die Schaltfläche für den Chat-Assistenten Klassenlotse erscheint unten rechts im
angemeldeten Webbereich. Ohne Codex stehen dort die Formulare für Aufträge und
für „Fehlzeit entschuldigen“ bereit: Sie zeigen zuerst eine Vorschau und
speichern erst nach Bestätigung.

Für den Chat und für „Stundenplan aus Bild“ (nur Verwaltung) das Backend auf dem
Entwicklungsrechner mit einer Datenbank für fiktive Testdaten starten. Das
Backend benötigt `codex` im `PATH` und eine bestehende ChatGPT-Anmeldung,
sichtbar mit `codex login status`.

```sh
ATTENDANCE_ASSISTANT_DEMO=true mvn -pl backend spring-boot:run
```

Im Chat ausschließlich fiktive Angaben verwenden. Codex erhält die Chat-Anfrage,
einen begrenzten Verlauf und beim Bildimport das Bild; eine Antwort dauert bis
zu 40 Sekunden, das Auslesen eines Bildes bis zu 90 Sekunden. Klassen- und
Schülerlisten lädt der Browser selbst über die API; das Backend prüft jede
Buchung mit den Rechten der angemeldeten Person. Bei Bedarf lässt sich das
verfügbare Codex-Modell mit `ATTENDANCE_ASSISTANT_MODEL` vorgeben. Funktionen,
Datenfluss und Grenzen beschreibt [docs/klassenlotse.md](docs/klassenlotse.md).

## Lokal debuggen

Für IntelliJ IDEA die Root-`pom.xml` importieren; sie enthält `backend` und
`terminal`. Java 21 als Project SDK verwenden und `AttendanceApplication`
mit dem Arbeitsverzeichnis `backend/` starten oder debuggen. Das Terminal
startet entsprechend über `Launcher` aus `terminal/`.

## Komponenten und Dokumentation

| Verzeichnis | Inhalt | Weiterführend |
| --- | --- | --- |
| `backend/` | Datenmodell, Dienste und Login | [Login und Sitzungen](backend/src/main/java/de/feswiesbaden/attendance/login/login.md) |
| `frontend/` | Vue 3 / TypeScript für Lehrkraft- und Verwaltungsansichten | [Lokaler Start](#backend-und-frontend) |
| `docs/` | Chat-Assistent Klassenlotse, Architekturentscheidungen, PR-Bildschirmfotos | [Klassenlotse](docs/klassenlotse.md) |
| `diagramme/` | ERM, UML-Diagramme und Beschreibung des Datenbankschemas | [Datenbankschema](diagramme/ERM/database-schema.md) |
| `terminal/` | JavaFX, USB-Scans und persistente Zustellwarteschlange | [Terminal-Anleitung](terminal/README.md) |
| `terminal/firmware/` | ESP32-RFID-Leser mit USB-Serial | [ESP32-Einrichtung](terminal/README.md#mit-echtem-esp32) |
| `infra/` | TLS-Erzeugung und nginx | [TLS und Terminal](#tls-und-terminal) |

## TLS und Terminal

`tls-init` erzeugt beim ersten Start die lokale Server-CA `.local/tls/ca.crt`.
Diese im Browser als vertrauenswürdige Stammzertifizierungsstelle für Websites
[importieren](https://chromium.googlesource.com/chromium/src/+/HEAD/docs/linux/cert_management.md "Offizielle Chromium-Anleitung für Linux") und den Browser neu starten. Vite verwendet das erzeugte
Serverzertifikat für HTTPS auf Port `5173`.

Immer exakt `TLS_HOST` öffnen: `localhost` und `127.0.0.1` sind unterschiedliche
Zertifikatsnamen. Das TLS-Verzeichnis bleibt bei einem Neustart erhalten.

Für JavaFX entstehen Clientzertifikat, privater Schlüssel, Client-PKCS#12 und
Java-Truststore unter `.local/tls/`. In `terminal/` die Beispiel-Properties
kopieren, `server.url` auf exakt diesen Host setzen und dort `mvn javafx:run`
starten. Zertifikate lassen sich auch separat erzeugen:

```sh
docker compose up tls-init
```

JavaFX prüft Serverzertifikat und Hostnamen; nginx prüft das Clientzertifikat
gegen die Terminal-Client-CA. Private Schlüssel und Speicher nie in Git,
Logs oder Screenshots aufnehmen. Trust-all und deaktivierte Hostnamenprüfung
sind verboten. Die [Terminal-README](terminal/README.md) beschreibt USB,
Firmware und Konfiguration.

nginx reicht Prüfergebnis und Zertifikatsnamen als Header an das Backend
weiter. Damit niemand diese Header direkt an Port `8080` schicken kann, legt
`tls-init` zusätzlich einen zufälligen Proxy-Schlüssel in
`.local/tls/terminal-proxy.properties` an. nginx sendet ihn mit, und das
Backend liest ihn beim Start aus `../.local/tls/`, also relativ zu `backend/`.
Fehlt er dort, antwortet das Backend mit 403 `TERMINAL_NOT_VERIFIED`; das
Terminal behält die Scans, bis der Schlüssel vorhanden ist.

## Prüfungen

Prüfbefehle, CI und Git-Regeln stehen in [CONTRIBUTING.md](CONTRIBUTING.md);
die [GitHub-Issues](https://github.com/fes-wiesbaden/p4-gr5_schuelerzeiterfassung/issues)
enthalten die Projektanforderungen.

## Beenden

Backend und Frontend mit `Strg+C` beenden, beziehungsweise die Backend-
Anwendung in IntelliJ stoppen. Danach die Infrastruktur beenden:

```sh
docker compose down
```

`docker compose down -v` löscht die lokale MySQL-Datenbank. Die Zertifikate
unter `.local/tls/` bleiben bestehen.
