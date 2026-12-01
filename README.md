<h1 align="center">Anwesenheitserfassung</h1>

<p align="center">Schulklassen erfassen ihre Anwesenheit per Chip-Scan.</p>

<p align="center">
  <a href="https://github.com/fes-wiesbaden/p4-gr5_schuelerzeiterfassung/actions/workflows/quality.yml?query=branch%3Amain"><img src="https://github.com/fes-wiesbaden/p4-gr5_schuelerzeiterfassung/actions/workflows/quality.yml/badge.svg?branch=main" alt="Quality checks auf main"></a>
  <a href="https://github.com/fes-wiesbaden/p4-gr5_schuelerzeiterfassung/actions/workflows/quality.yml?query=branch%3Amain"><img src="https://img.shields.io/badge/Artefakte-Backend%20%26%20Frontend-0969DA" alt="Build-Artefakte für Backend und Frontend"></a>
  <a href="https://github.com/fes-wiesbaden/p4-gr5_schuelerzeiterfassung/releases/latest"><img src="https://img.shields.io/badge/Release-Terminal%20ZIP-0969DA" alt="Neuestes Terminal-Release"></a>
</p>

<p align="center">
  <img src="https://img.shields.io/badge/Java-21-B07219" alt="Java 21">
  <img src="https://img.shields.io/badge/Spring%20Boot-3.5.16-6DB33F?logo=springboot&amp;logoColor=white" alt="Spring Boot 3.5.16">
  <img src="https://img.shields.io/badge/JavaFX-21-B07219" alt="JavaFX 21">
  <img src="https://img.shields.io/badge/Vue.js-3-3FB27F?logo=vuedotjs&amp;logoColor=white" alt="Vue.js 3">
  <img src="https://img.shields.io/badge/TypeScript-5-3178C6?logo=typescript&amp;logoColor=white" alt="TypeScript 5">
</p>

<p align="center">
  <img src="https://img.shields.io/badge/Arduino-C%2B%2B-008184?logo=arduino&amp;logoColor=white" alt="Arduino-Firmware in C++">
  <img src="https://img.shields.io/badge/nginx-009639?logo=nginx&amp;logoColor=white" alt="nginx">
  <img src="https://img.shields.io/badge/Docker-2496ED?logo=docker&amp;logoColor=white" alt="Docker">
  <img src="https://img.shields.io/badge/GitHub%20Actions-2088FF?logo=githubactions&amp;logoColor=white" alt="GitHub Actions">
  <img src="https://img.shields.io/badge/MySQL-8.0-4479A1?logo=mysql&amp;logoColor=white" alt="MySQL 8.0">
</p>

<p align="center">
  <a href="#starten">Starten</a> ·
  <a href="#tls-und-terminal">TLS und Terminal</a> ·
  <a href="#dokumentation">Dokumentation</a> ·
  <a href="#codex-demo">Codex-Demo</a> ·
  <a href="#prüfungen">Prüfungen</a>
</p>

## Starten

Du brauchst Git, Docker mit Compose, JDK 21, Maven ab 3.8 und Node.js 22 ab 22.22.2 mit npm.

### Infrastruktur

```sh
git clone https://github.com/fes-wiesbaden/p4-gr5_schuelerzeiterfassung.git
cd p4-gr5_schuelerzeiterfassung
cp .env.example .env
```

Kopiere `.env.example` nur bei der ersten Einrichtung. Setze unter Linux
`HOST_UID` und `HOST_GID` in `.env` auf die Werte von `id -u` und `id -g`.

```sh
docker compose up --build --wait
```

Compose startet MySQL und nginx und erzeugt die lokalen Zertifikate.

### Backend und Frontend

Starte beide Prozesse in getrennten Terminals aus dem Repository-Hauptverzeichnis.

```sh
mvn -pl backend spring-boot:run
```

```sh
npm --prefix frontend ci
npm --prefix frontend run dev
```

Wenn du die MySQL-Zugangsdaten in `.env` änderst, setze beim Backendstart
auch `DB_NAME`, `DB_USER` und `DB_PASSWORD`.

Importiere die [lokale CA](#tls-und-terminal) und öffne
[https://127.0.0.1:5173/](https://127.0.0.1:5173/). Verwende bei geändertem
`TLS_HOST` genau den eingetragenen Host. Für die Anmeldung brauchst du ein
Lehrkraft- oder Verwaltungskonto. Eine frische Datenbank enthält keine Konten.

### Beenden

Stoppe Backend und Frontend mit `Strg+C` und fahre die Container herunter.

```sh
docker compose down
```

## TLS und Terminal

Importiere `.local/tls/ca.crt` im Browser als vertrauenswürdige Stamm-CA
([Chromium unter Linux](https://chromium.googlesource.com/chromium/src/+/HEAD/docs/linux/cert_management.md)).
Die [Terminal-Anleitung](terminal/README.md) beschreibt den Start mit mTLS
und die [Einrichtung des ESP32](terminal/README.md#mit-echtem-esp32).

## Dokumentation

- [Backend](backend/) · [Anmeldung und Sitzungen](backend/src/main/java/de/feswiesbaden/attendance/login/login.md)
- [Weboberfläche für Lehrkräfte und Verwaltung](frontend/)
- [Datenbankschema](diagramme/ERM/database-schema.md) · [Diagramme](diagramme/)
- [Projektanforderungen auf GitHub](https://github.com/fes-wiesbaden/p4-gr5_schuelerzeiterfassung/issues)

## Codex-Demo

Für den Klassenlotsen-Chat und den Stundenplanimport aus Bildern brauchst du
`codex` im `PATH` und eine aktive Anmeldung (`codex login status`).
Starte das Backend für die Demo so und verwende ausschließlich fiktive Daten.

```sh
ATTENDANCE_ASSISTANT_DEMO=true mvn -pl backend spring-boot:run
```

[Funktionen und Datenfluss des Klassenlotsen](docs/klassenlotse.md)

## Prüfungen

Prüfbefehle und Git-Konventionen stehen in [CONTRIBUTING.md](CONTRIBUTING.md#qualitätsprüfungen).
Öffne einen erfolgreichen [Quality-Checks-Lauf auf `main`](https://github.com/fes-wiesbaden/p4-gr5_schuelerzeiterfassung/actions/workflows/quality.yml?query=branch%3Amain).
Unter **Artifacts** findest du die Backend-JAR und den Frontend-Build.
