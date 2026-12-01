# Datenschutz

Die Anwendung verarbeitet Anwesenheitsdaten von Schülerinnen und Schülern. Diese Daten behandeln wir besonders sorgfältig. Datenschutz ist kein nachträgliches Zusatzthema, sondern Teil von Datenmodell, Benutzeroberfläche, Berechtigungen und Betrieb.

## Datenminimierung und Zweckbindung

Wir verarbeiten nur Daten, die für die Anwesenheitserfassung erforderlich sind: Stammdaten (vollständiger Name und Geburtsdatum zur besseren Identifizierung), Klassenzuordnung, RFID-UID, Unterrichtsplanung, Anwesenheiten sowie getrennte Konten für nicht entschuldigte und entschuldigte Minuten.

Das JavaFX-Terminal zeigt ausschließlich neutrale Statusmeldungen, etwa „Buchung erfolgreich“ oder „Nicht gebucht“, und die Zahl noch nicht zugestellter Scans. Es zeigt keine Namen, Klassen, Ablehnungsgründe oder RFID-UIDs.

## Datenmodell und Trennung der Daten

Personenbezogene Stammdaten werden zentral gespeichert. Anwesenheiten referenzieren Schülerinnen und Schüler über interne IDs.
Das ist aber keine Anonymisierung oder vollständige Pseudonymisierung: Mit Zugriff auf die Stammdaten kann eine interne ID einer Person zugeordnet werden. Die Daten bleiben deshalb personenbezogen und werden entsprechend geschützt.

## Schutz der RFID-UID

Die RFID-UID wird direkt am Schülerdatensatz gespeichert und serverseitig für die Zuordnung eines Scans verarbeitet. JavaFX darf sie nur vorübergehend in einer lokal zugriffsbeschränkten Warteschlange halten, bis eine endgültige Backend-Antwort vorliegt. Sie darf nicht in Browser-Speicher, Terminaloberfläche, API-Antworten für das Terminal, Konsolenausgaben, technische Logs oder Screenshots gelangen.

Die Terminal-ID identifiziert das Terminal und wird mit dessen mTLS-Identität abgeglichen. Jedes Terminal gehört genau einem Raum und jeder Raum besitzt höchstens ein Terminal. Die Zuordnung einer Klasse erfolgt immer anhand der aktuellen Unterrichtsplanung auf dem Server.

## Zugriff und sichere Übertragung

- Die Kommunikation zwischen Weboberfläche und Backend erfolgt über HTTPS. JavaFX kommuniziert über mTLS mit nginx; der ESP32 ist ausschließlich per USB-Serial mit JavaFX verbunden.
- Die JVM prüft Serverzertifikat und IP beziehungsweise Hostnamen gegen die installierte Server-CA. nginx prüft das installationsbezogene JavaFX-Clientzertifikat gegen die Terminal-Client-CA.
- Spring Boot gleicht die von nginx geprüfte Zertifikatsidentität mit der gemeldeten Terminal-ID und der gespeicherten Terminalzuordnung ab. Es übernimmt diese Identität nur zusammen mit einem geheimen Proxy-Schlüssel, den ausschließlich nginx und das Backend kennen.
- Passwörter werden nicht im Klartext gespeichert, sondern mit BCrypt gehasht.
- Sitzungen werden mittels Spring Security verwaltet und abgesichert: HttpOnly, Secure, SameSite=Strict, Sitzungsrotation bei Anmeldung, Ablauf nach 30 Minuten Inaktivität, serverseitige Abmeldung und CSRF-Schutz.
- Berechtigungen werden im Backend geprüft. Administratoren verwalten alle Daten; Lehrkräfte erhalten nur Zugriff auf zugeordnete Klassen. Das gilt auch für Live-Anzeige, Historie, Auswertungen und CSV-Exporte.

## Aufbewahrung und Löschung

- Ein stündlicher Lauf löscht Rohscans 14 Tage nach ihrem Eingang.
- Beim Erstellen eines Blockplans berechnet das Backend dessen Löschdatum als sechs Kalendermonate nach `ends_on`. Es speichert dieses Datum ohne direkte Blockplanbeziehung in `deletion_date`; jedes Änderungsprotokoll referenziert seine Frist.
- Um 00:00 Uhr Europe/Berlin löscht der automatische Lauf fällige Änderungsprotokolle und die darüber ermittelten Anwesenheiten. Klassen und ihre Schülerzuordnungen bleiben erhalten.

## Nachvollziehbarkeit und Datenqualität

Jede automatische, terminalbasierte oder manuelle Anwesenheits- und Minutenänderung erzeugt einen unveränderbaren und nur durch das System löschbaren Protokolleintrag mit Ereignisart, optionalem Auslöser und den entstandenen Minutendeltas. JavaFX versieht RFID-Scans mit einer eindeutigen Scan-ID; das Backend verarbeitet Wiederholungen idempotent. Wiederholte Übertragungen ändern daher keine bestehende Anwesenheit. Diese Maßnahmen schützen vor doppelten, unberechtigten oder nicht nachvollziehbaren Änderungen.

## Entwicklung und Betrieb

Der Codex-Chat ist als optionale Entwicklungsdemo mit fiktiven Testdaten vorgesehen. Bei aktivierter Demo gehen die Texteingabe mit einem kurzen Chatverlauf, die aktuelle Seite, die Rolle und das Datum zur Verarbeitung an OpenAI, beim Stundenplanimport zusätzlich das hochgeladene Bild. Klassenlisten, Vorschauen und die Buchung bestätigter Entschuldigungen verarbeitet die Anwendung über ihr eigenes Backend. Eine später zugestellte gültige Anwesenheitsbuchung kann den Umfang einer befristeten Entschuldigung im Änderungsprotokoll korrigieren. Einzelheiten beschreibt [docs/klassenlotse.md](docs/klassenlotse.md).

Während der Entwicklung verwenden wir ausschließlich fiktive Testdaten. Echte Schülerdaten, RFID-UIDs, Zugangsdaten und sensible Screenshots gehören nicht in Quellcode, Git, Tickets oder Dokumentation. Jede neue Schnittstelle und Anzeige wird darauf geprüft, nur die für ihre Aufgabe notwendigen Daten bereitzustellen.

## Teil für Dokumentation

Da das System personenbezogene Daten verarbeitet (Namen, Geburtsdaten, Anwesenheitsdaten), hat der Schutz seiner Daten hohe Priorität. Dafür greifen wir auf organisatorische und technische Maßnahmen zurück.

Zu den organisatorischen gehören die Datenminimierung (wir nutzen nur Daten, die für die Funktion und die eindeutige Zuordnung relevant sind), die Zugriffsbeschränkungen (Lehrkräfte haben nur Zugriff auf die ihnen zugeordneten Klassen) sowie die Löschfristen (Rohscans werden 14 Tage nach Eingang gelöscht, Anwesenheiten und Änderungsprotokolle sechs Monate nach Ende des Blockplans).

Die technischen beinhalten unter anderem eine beidseitige Zertifikatsprüfung und verschlüsselte Kommunikation (HTTPS für Backend ↔ Frontend, mTLS für JavaFX-Terminal ↔ nginx), eine passwortgeschützte Datenbank und gehashte Passwörter sowie effektives Sitzungsmanagement durch das Backend (Inaktivitäts-Logout, Sitzungsrotation, HttpOnly-Flag am Cookie, CSRF-Schutz).
