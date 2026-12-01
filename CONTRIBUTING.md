# Git- und Pull-Request-Konventionen

## Branches

Wenn ein Issue existiert, muss der Branch dessen Nummer enthalten.

```text
feat/<issue>-<kurze-beschreibung>
fix/<issue>-<kurze-beschreibung>
```

Beispiele:

```text
feat/16-git-konventionen
fix/42-rfid-scan-validierung
```

Branchwechsel erfolgen nur mit Zustimmung. `git worktree` wird nur auf ausdrückliche Anfrage verwendet.

## Commits

Commit-Nachrichten folgen Conventional Commits und sind auf Deutsch formuliert.

```text
<typ>: <kurze deutsche beschreibung>
```

Zulässige Typen:

```text
feat | fix | refactor | build | ci | chore | docs | style | perf | test
```

Beispiele:

```text
docs: Git-Konventionen ergänzen
fix: doppelte RFID-Scans verhindern
test: Anwesenheitsvalidierung abdecken
```

Commits werden nicht ohne ausdrückliche Anfrage geändert (`git commit --amend`).

## Pull Requests

Vor dem Pull Request:

- den aufgabenspezifischen Diff auf unbeabsichtigte Änderungen prüfen;
- eigenen und generierten Code auf Korrektheit, Sicherheit, Datenschutz, Duplikate und unnötige Komplexität prüfen;
- alle relevanten Prüfungen und Tests erfolgreich ausführen;
- die Akzeptanzkriterien des Issues gegen die Implementierung prüfen;
- keine Geheimnisse, personenbezogenen Daten, lokalen Datenbanken, Debug-Dateien oder temporären Artefakte einschließen;
- bei UI-Änderungen bereinigte Vorher-/Nachher-Bilder beifügen; keine sensiblen Daten, internen Kennungen oder RFID-UIDs hochladen.

Vor dem Merge wird die PR geprüft und bei Qualitätsmängeln überarbeitet oder neu strukturiert. Eine vorhandene PR wird verbessert und anschließend gemergt, statt sie zu schließen und dieselbe Änderung als direkten Commit zu duplizieren.

Commits und Pushes erfolgen nur mit ausdrücklicher Freigabe.

## Qualitätsprüfungen

Das Projekt verwendet System-Maven; ein Maven Wrapper ist nicht eingecheckt. Befehle werden aus dem Repository-Hauptverzeichnis ausgeführt. Damit Wartezeit und doppelte Prüfungen klein bleiben, gilt diese Reihenfolge:

1. Spotless und Checkstyle ausführen.
2. Betroffene Tests gezielt ausführen.
3. Nach dem Review den vollständigen Build des Moduls ausführen.

```sh
# Backend: schnelle Prüfungen
mvn -pl backend spotless:check
mvn -pl backend org.apache.maven.plugins:maven-checkstyle-plugin:3.6.0:check "-Dcheckstyle.config.location=config/checkstyle/checkstyle.xml"

# Backend: gezielter Test und vollständiger Build (verify enthält spotless:check)
mvn -pl backend "-Dtest=Testklasse#testmethode" test
mvn -pl backend verify

# Terminal: Tests und Build (verify enthält spotless:check)
mvn -pl terminal verify
mvn -pl terminal org.apache.maven.plugins:maven-checkstyle-plugin:3.6.0:check "-Dcheckstyle.config.location=$PWD/backend/config/checkstyle/checkstyle.xml"

# Frontend-Abhängigkeiten und Prüfungen
npm --prefix frontend ci
npm --prefix frontend run lint
npm --prefix frontend run format:check
npm --prefix frontend run typecheck
npm --prefix frontend test
npm --prefix frontend run build
```

Die Backend-Integrationstests verwenden MySQL 8 über Testcontainers und benötigen Docker; H2 ist kein Ersatz. Der Test der Terminalidentität startet zusätzlich einen nginx-Container mit `infra/nginx/development.conf` und erzeugt seine Zertifikate mit `infra/tls/generate-certificates.sh`; dafür braucht er `sh`, OpenSSL 3 und `keytool` aus dem JDK. Diese Zertifikate sind nur Testdaten.

Checkstyle erfasst Produktions- und Testquellen beider Java-Module. Formatierung bei Bedarf mit `mvn -pl 'backend,terminal' spotless:apply` korrigieren und danach erneut prüfen.

JavaFX-Tests benötigen eine Anzeige. Unter Linux ohne Desktop `xvfb-run -a mvn -pl terminal verify` verwenden.

Die Zertifikatserzeugung lässt sich ohne laufendes Backend oder Frontend prüfen:

```sh
docker compose build tls-init
docker compose run --rm --no-deps --entrypoint /usr/local/bin/test-generate-certificates tls-init
```

Für die TLS-Verbindungsprüfung müssen Infrastruktur, lokales Backend und Frontend laufen:

```sh
sh scripts/verify-local-tls.sh
```

Zusätzlich nach Änderungsumfang prüfen:

- UI: Playwright und lokale, von personenbezogenen Daten bereinigte Screenshots verwenden.
- RFID: USB-Zustellung, Client- und Serverzertifikatsprüfung, gültige HTTPS-Zustellung, Bindung der Terminalidentität und Idempotenz doppelter Scans nachweisen.
- Terminal: erfolgreiche Zustellung, persistierte und wiederholte Scans, neutrale synchrone Erfolgs- und Fehlerrückmeldungen sowie fehlende RFID-UIDs in UI, Logs, Browser-Speichern und Screenshots nachweisen.

## GitHub Actions

Der Workflow [Quality checks](.github/workflows/quality.yml) startet bei Pushes auf alle Branches. Er prüft:

- Backend: Spotless, Checkstyle, Maven-Tests und Build;
- Terminal: Spotless, Checkstyle, JavaFX-Tests unter Xvfb und Build;
- Frontend: ESLint, Prettier, TypeScript-Typecheck, Vitest und Buildprüfung.

Auf `main` lädt er die Backend-JAR und den Frontend-Build als Artefakte hoch. Der Workflow [Release terminal Maven project](.github/workflows/release-terminal.yml) startet bei Tags `terminal-v*`, wiederholt die Terminalprüfungen und veröffentlicht ein ZIP mit Terminal-JAR und Laufzeitbibliotheken als GitHub-Release.

Security-Scans sind derzeit nicht Bestandteil der Pipeline. Backend und Frontend werden nicht von der CI betrieben, sondern lokal gestartet; Einrichtung und Start stehen in der [README](README.md#starten).
