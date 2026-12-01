# RFID-Terminal (JavaFX)

Desktop-Anwendung, an die ein ESP32 mit RFID-Leser per USB hängt. Sie erfasst
Scans, puffert sie auf der Platte und stellt sie per HTTPS mit Clientzertifikat
an den Server zu.

## Starten

Voraussetzung sind die lokalen Zertifikate aus [Lokales mTLS](#lokales-mtls);
ohne Client-PKCS#12 und Truststore bricht der Start ab. Im Verzeichnis
`terminal/`:

```bash
cp terminal.properties.example terminal.properties
mvn javafx:run
```

In der IDE die Klasse `Launcher` mit dem Arbeitsverzeichnis `terminal/`
starten, denn `terminal.properties` und die Zertifikatspfade sind relativ dazu.

> Nicht `TerminalApp` direkt starten. Die Klasse erbt von
> `javafx.application.Application` und verlangt beim Start einen `--module-path`;
> ohne ihn bricht sie mit „JavaFX-Runtime-Komponenten fehlen“ ab. `Launcher`
> umgeht das.

Bleiben `serial.port` und die Umgebungsvariable `TERMINAL_SERIAL_PORT` leer,
liest die Anwendung Scans **von der Konsole** statt vom ESP32. Eine Zeile
eintippen und Enter drücken:

```
{"rfidUid":"04A3B2C1","terminalNumber":23102003}
```

Die Oberfläche hat dafür bewusst **keinen Knopf**: Laut Issue #37 darf sie
keine Bedienelemente enthalten.

## Mit echtem ESP32

Verkabelung des RC522 am ESP32:

| RC522 | ESP32 |
| --- | --- |
| SDA/SS | GPIO 5 |
| SCK | GPIO 18 |
| MOSI | GPIO 23 |
| MISO | GPIO 19 |
| 3.3V | 3V3 |
| GND | GND |
| RST | nicht angeschlossen, Reset per SPI |

1. Einmalig die Werkzeuge zum Flashen einrichten (Arch/CachyOS):
   ```bash
   sudo pacman -S --needed arduino-cli
   arduino-cli config init
   arduino-cli config add board_manager.additional_urls \
     https://espressif.github.io/arduino-esp32/package_esp32_index.json
   arduino-cli core update-index
   arduino-cli core install esp32:esp32
   arduino-cli lib install MFRC522
   ```
   Der ESP32-Core belegt rund 1 GB unter `~/.arduino15`.
2. Firmware bauen und aufspielen:
   ```bash
   arduino-cli compile --fqbn esp32:esp32:esp32 firmware/esp32-rfid-reader
   arduino-cli upload -p /dev/ttyUSB0 --fqbn esp32:esp32:esp32 firmware/esp32-rfid-reader
   ```
3. Einmalig Zugriff auf den seriellen Port freischalten:
   ```bash
   sudo usermod -aG uucp $USER   # unter Arch/CachyOS; anderswo: dialout
   ```
   Danach ab- und wieder anmelden.
4. Port herausfinden und eintragen:
   ```bash
   ls /dev/ttyUSB* /dev/ttyACM*
   ```
   ```properties
   serial.port=/dev/ttyUSB0
   ```

Die Firmware gibt je Karte genau eine JSON-Zeile in UTF-8 aus:

```json
{"rfidUid":"04A3B2C1","terminalNumber":23102003}
```

Die Terminalnummer `23102003` steckt fest in der Firmware (`TERMINAL_NUMBER`
im Sketch). Zeilen, die sich nicht als solches JSON lesen lassen, verwirft die
Anwendung. So geht die Startmeldung `# RFID-Leser bereit` nicht als Scan durch.

Ein ACK über das Kabel gibt es nicht: Läuft die Anwendung beim Scan nicht, ist
dieser Scan weg. So ist es in #29 festgelegt.

## Selbsttest beim Start

Direkt nach dem Einschalten meldet die Firmware zwei Kommentarzeilen:

```
# RC522 VersionReg 0x92
# RFID-Leser bereit
```

`VersionReg` sagt, ob der Leser überhaupt antwortet:

| Wert | Bedeutung |
| --- | --- |
| `0x91` | MFRC522 Version 1.0, alles in Ordnung |
| `0x92` | MFRC522 Version 2.0, alles in Ordnung |
| `0x00` oder `0xFF` | Leser antwortet nicht, Verkabelung prüfen |

Bei `0x00` oder `0xFF` steht statt „bereit“ die Zeile
`# RFID-Leser antwortet nicht, Verkabelung pruefen`. Ohne diese Meldung sieht
ein falsch verdrahteter Leser genauso aus wie eine Karte, die nicht erkannt
wird.

## Kartenverhalten

Am Versuchsaufbau gemessen, mit einer MIFARE-Classic-Karte:

| Merkmal | Wert |
| --- | --- |
| UID-Format | 8 Zeichen, reines Hex in Großbuchstaben (4 Byte) |
| Felder je Zeile | genau `rfidUid` und `terminalNumber`, sonst nichts |
| Terminalnummer | Zahl, fest in der Firmware hinterlegt |

Karten mit 7 Byte langer UID, etwa NTAG, liefern entsprechend 14 Zeichen. Die
Anwendung rechnet deshalb nirgends mit einer festen Länge.

Die Firmware meldet eine aufliegende Karte einmal. Sie erkennt das Entfernen
nach drei Abfragen ohne Kartenantwort. Danach löst dieselbe Karte beim
erneuten Auflegen einen neuen Scan aus.

## Stolperfallen beim Aufbau

**Nach dem Flashen startet das Board nicht von allein.** `arduino-cli upload`
meldet zwar `Hard resetting via RTS pin`, danach hängt der ESP32 aber oft in
einem Zustand, in dem er nichts sendet. Die Sendeleitung liegt dann dauerhaft
auf Low, was am Rechner als endloser Strom aus `0x00` und `0x80` ankommt. Abhilfe:
`EN`-Taste am Board drücken oder das USB-Kabel kurz abziehen.

**Beim Öffnen des Ports startet die Anwendung das Board neu.** Das Öffnen
allein würde den ESP32 im Reset hängen lassen, er sendet dann gar nichts. Die
Anwendung schickt deshalb selbst einen Resetpuls über DTR und RTS. Wer mit
eigenen Werkzeugen am Port mitliest, muss dasselbe tun, sonst wirkt der ESP32
tot, obwohl er in Ordnung ist.

**Die Startmeldung kommt nur ein einziges Mal.** Wer den seriellen Port erst
nach dem Boot öffnet, sieht sie nicht mehr, weil danach nur noch Scans
gesendet werden. Der Port muss also schon offen sein, wenn der ESP32 startet.

**Es gibt kein automatisches Wiederverbinden.** Wird das USB-Kabel im Betrieb
abgezogen, muss die Anwendung nach dem Wiedereinstecken neu gestartet werden.

**Getestet mit:** ESP32-D0WD-V3 (Revision 3.1, 40 MHz Quarz, 4 MB Flash) am
CP210x-USB-Adapter, RC522 Version 2.0, arduino-cli 1.4.1, Core `esp32:esp32`
3.3.11, Bibliothek `MFRC522` 1.4.12.

## Was passiert bei einem Scan

```
ESP32 ──USB──> ScanSource ──> Puffer (Platte) ──> DeliveryWorker ──HTTPS──> Server
                                   ↑                      │
                                   └── bleibt liegen ─────┘
                                       solange unerreichbar
```

Ein Scan wird **zuerst gepuffert und dann erst gesendet**. Stürzt die Anwendung
direkt nach dem Auflegen der Karte ab, ist der Scan trotzdem gespeichert. Jeder
Scan erhält dabei eine eigene Scan-ID und den sekundengenauen Scanzeitpunkt;
bei jedem weiteren Versuch werden dieselben Werte gesendet.

Eine Buchung, eine bestätigte Ablehnung oder eine bereits verarbeitete Scan-ID
schließt die Zustellung ab. Bei Netzwerkfehlern oder anderen Antworten bleibt
der Scan im Puffer, und neuere Scans warten dahinter. Die Anwendung versucht die
Zustellung fünf Sekunden nach dem letzten Durchlauf erneut, bei einem neuen
Scan sofort.

Liegt der Zeitpunkt eines Scans höchstens eine Minute nach dem Eingang im
Backend, zählt der Scan zur Eingangszeit; bei größerer Abweichung lehnt das
Backend ihn endgültig ab. Die Uhr des Terminalrechners deshalb per NTP stellen.

## Zustände der Anzeige

| Anzeige | Bedeutung |
| --- | --- |
| ⌾ Karte auflegen | bereit, wartet auf eine Karte; zeigt die aktuelle Uhrzeit |
| ⧗ Wird verarbeitet | Scan ist gespeichert und geht gerade raus |
| ⇄ Lokal vorgemerkt | Zustellung wird erneut versucht |
| ✓ Buchung erfolgreich | Backend bestätigt die Buchung mit HTTP 204 |
| ⓘ Scan bereits verarbeitet | Backend kennt die Scan-ID bereits |
| ✕ Nicht gebucht | endgültig abgelehnt oder lokal nicht speicherbar, mit öffentlichem Fehlercode |

„Wird verarbeitet“ steht mindestens 1 Sekunde, sonst blitzt es nur auf: Eine
Absage des Servers kommt oft schon nach gut hundert Millisekunden zurück. Jede
Rückmeldung danach steht 2 Sekunden, dann springt die Anzeige zurück auf
bereit. So sieht der nächste Schüler am eigenen Scan, dass etwas passiert,
statt auf die Rückmeldung seines Vorgängers zu schauen. Unten rechts steht
dauerhaft, wie viele Scans noch auf Zustellung warten.

Beim Fehler steht der öffentliche Code dabei: `SCAN_REJECTED` für eine
endgültige Ablehnung durch das Backend, auch wenn die Terminalnummer im Scan
nicht zum Clientzertifikat passt, `LOCAL_STORAGE_FAILED`, wenn der Puffer nicht
beschreibbar ist. Ist das Terminal im Backend noch nicht eingetragen oder fehlt
dort der Proxy-Schlüssel, antwortet es mit `TERMINAL_NOT_VERIFIED`; solche
Scans bleiben im Puffer und werden erneut gesendet. Namen, Klassen,
Kartenkennungen oder Ablehnungsgründe zeigt das Terminal nie an; eine
unbekannte Karte und eine falsche Klasse sehen für den Schüler gleich aus.

## Lokales mTLS

Im Repository-Hauptverzeichnis einmal `docker compose up tls-init` ausführen.
Das erzeugt unter `.local/tls/` die lokale Server-CA, das Client-PKCS#12 für
`terminal-23102003` und den Java-Truststore mit der Server-CA. Diese Dateien bleiben lokal und
dürfen nie in Git, Logs oder Screenshots erscheinen.

Die Beispielkonfiguration enthält die passenden relativen Pfade und das lokale
Testpasswort. Der Host in `server.url` muss exakt `TLS_HOST` entsprechen, weil
die JVM den Namen beziehungsweise die IP im Serverzertifikat prüft.

nginx leitet `POST /api/scans` nach erfolgreicher Prüfung des
Clientzertifikats ans Backend weiter. Das Backend prüft, ob die Terminalnummer
im Scan zum Zertifikatsnamen passt und dem Terminal ein Raum zugeordnet ist.

## Tests

Die Prüfbefehle für das Terminal stehen in
[CONTRIBUTING.md](../CONTRIBUTING.md#qualitätsprüfungen).
