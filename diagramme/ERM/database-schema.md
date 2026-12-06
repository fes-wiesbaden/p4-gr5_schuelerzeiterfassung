# Database Schema

Dieses Dokument beschreibt das MySQL-8-Schema und die ergänzenden Fachregeln
des Tagesanwesenheitsmodells. Die Flyway-Migrationen V1–V14 unter
`backend/src/main/resources/db/migration` setzen das Schema um; maßgeblich
ist im Zweifel die Migration. Tabellen- und Spaltennamen sind Englisch,
fachliche Statuswerte Deutsch.

## Grundregeln

- Eine `attendance` gilt für einen Schüler und Kalendertag. Die
  Unterrichtsintervalle stammen aus den `timetable_slot`-Einträgen ihrer
  Klasse. Die aktive `block_assignment` bestätigt, dass an diesem Datum ein
  Block des Klassen-`block_plan` läuft. So wird nur ein Tageszustand geführt.
- Ein Schüler beginnt seinen Schultag implizit als `ABWESEND`. Statuswechsel
  stehen unveränderlich in `attendance_audit`.
- Planungsdatum und Anzeige verwenden `Europe/Berlin`. Ereigniszeitpunkte
  werden als UTC in `DATETIME` gespeichert, damit Zeitumstellungen eindeutig
  bleiben.
- Zeitintervalle sind am Anfang einschließlich, am Ende ausschließlich:
  `[start_time, end_time)`. Die Datumsgrenzen einer Blockzuordnung sind beide
  einschließlich.
- Pausen und Feiertage erzeugen keine Sonderlogik. Nur Überschneidungen mit
  geplanten Slots zählen als Unterrichtszeit.
- `student.unexcused_minutes_account` und
  `student.excused_minutes_account` sind nichtnegative aktuelle Kontostände.
  Jede Änderung erhält in derselben Transaktion ein Audit mit signierten
  Deltas.
- Ganz versäumte Schultage zählen getrennt: `student` führt dafür Tageskonten
  und die Minuten dieser Tage. Eine Zeugnisstunde entspricht `45` Minuten der
  übrigen, teilweisen Fehlzeit; das Schema speichert keine Stundensumme.
- Veränderbare Tabellen besitzen `created_at` und `changed_at`,
  außer `teacher_class`, `class_block_assignment`, `deletion_date` und
  `timetable_period`. Die nur angelegten oder gelöschten Tabellen `raw_scan`,
  `attendance_audit`, `planned_attendance_status` und `lesson_cancellation`
  besitzen nur `created_at`. Diese technischen Felder fehlen im Chen-ERM
  zugunsten der Lesbarkeit.

## Tables

### `staff`

Personal mit Anmeldung. `role` unterscheidet Lehrkräfte und Administratoren.

| Column | MySQL type | Rules | Example |
| --- | --- | --- | --- |
| `id` | `BIGINT` | primary key, auto increment | `1` |
| `first_name` | `VARCHAR(100)` | not null | `Anna` |
| `last_name` | `VARCHAR(100)` | not null | `Muster` |
| `username` | `VARCHAR(120)` | not null, unique | `anna.muster` |
| `password_hash` | `VARCHAR(60)` | not null, BCrypt hash | `<bcrypt-hash>` |
| `role` | `ENUM('LEHRKRAFT', 'ADMINISTRATOR')` | not null | `LEHRKRAFT` |
| `created_at` | `DATETIME` | not null, UTC | `2026-09-01 06:00:00` |
| `changed_at` | `DATETIME` | not null, UTC | `2026-09-01 06:00:00` |

Der Benutzername folgt `vorname.nachname`; Kollisionen erhalten einen
numerischen Suffix. Diese Regel verhindert manuelle uneinheitliche Namen.

### `school_class`

Eine Klasse bleibt vom Eintrittsjahr bis zum Abschluss drei Jahre bestehen.
Der Klassencode enthält das Eintrittsjahr und die Fachrichtung, zum Beispiel
`24BE13`. Die Klasse wird nicht jährlich neu angelegt.

| Column | MySQL type | Rules | Example |
| --- | --- | --- | --- |
| `id` | `BIGINT` | primary key, auto increment | `13` |
| `class_code` | `VARCHAR(30)` | not null, unique | `24BE13` |
| `class_teacher_id` | `BIGINT` | not null, foreign key to `staff.id`; staff role must be `LEHRKRAFT` | `1` |
| `block_plan_id` | `BIGINT` | not null, foreign key to `block_plan.id` | `1` |
| `timetable_id` | `BIGINT` | not null, foreign key to `timetable.id` | `1` |
| `created_at` | `DATETIME` | not null, UTC | `2026-09-01 06:00:00` |
| `changed_at` | `DATETIME` | not null, UTC | `2026-09-01 06:00:00` |

`class_code` ist global eindeutig. Jede Klasse verweist auf genau einen
aktuellen `block_plan` und genau einen `timetable`. Mehrere Klassen dürfen
denselben Blockplan verwenden. Nach Ende aller Blöcke und einem abschließenden
Kontenreset wird der Blockplan für das nächste Schuljahr ersetzt; die Klasse
und ihre Schülerzuordnungen bleiben bestehen. Eine Klasse wird nur manuell und erst
ohne Schüler, `teacher_class` oder aufzubewahrende `attendance` gelöscht.

Nur Administratoren oder der eingetragene Klassenlehrer dürfen Schüler der
Klasse anlegen oder löschen. `teacher_class` allein reicht nicht, weil eine
Unterrichtszuordnung keine Verwaltungsberechtigung ist.

### `student`

Schüler bleiben während ihrer dreijährigen Ausbildung derselben Klasse
zugeordnet. Ein Klassenwechsel ist nicht vorgesehen. Die Klasse einer
Attendance ergibt sich über `student.school_class_id`.

| Column | MySQL type | Rules | Example |
| --- | --- | --- | --- |
| `id` | `BIGINT` | primary key, auto increment | `101` |
| `first_name` | `VARCHAR(100)` | not null | `Erika` |
| `last_name` | `VARCHAR(100)` | not null | `Beispiel` |
| `birth_date` | `DATE` | not null | `2008-05-14` |
| `school_class_id` | `BIGINT` | not null, foreign key to `school_class.id` | `13` |
| `rfid_uid` | `VARCHAR(64)` | nullable, unique, plaintext | `TEST-UID-001` |
| `unexcused_minutes_account` | `INT` | not null, default `0`; backend checks `>= 0` | `0` |
| `excused_minutes_account` | `INT` | not null, default `0`; backend checks `>= 0` | `0` |
| `unexcused_days_account` | `INT` | not null, default `0`; ganz unentschuldigt versäumte Schultage (V7) | `1` |
| `excused_days_account` | `INT` | not null, default `0`; ganz entschuldigt versäumte Schultage (V7) | `0` |
| `full_unexcused_minutes_account` | `INT` | not null, default `0`; Anteil von `unexcused_minutes_account` aus ganzen Fehltagen (V7) | `360` |
| `full_excused_minutes_account` | `INT` | not null, default `0`; Anteil von `excused_minutes_account` aus ganzen Fehltagen (V7) | `0` |
| `created_at` | `DATETIME` | not null, UTC | `2026-09-01 06:05:00` |
| `changed_at` | `DATETIME` | not null, UTC | `2026-09-07 08:45:00` |

Die teilweise Fehlzeit eines Kontos ist die Differenz aus Minutenkonto und
Anteil der ganzen Fehltage; das Backend rundet sie für das Zeugnis auf volle
45-Minuten-Stunden ab.

Eine neue RFID-UID überschreibt die alte. Es gibt keine `card`-Tabelle und
keine UID-Historie, weil beides fachlich nicht benötigt wird.

### `teacher_class`

M:N-Zuordnung zwischen Lehrkräften und konkreten Klassen für Unterricht und
Planung.

| Column | MySQL type | Rules | Example |
| --- | --- | --- | --- |
| `staff_id` | `BIGINT` | primary key part, foreign key to `staff.id`; role must be `LEHRKRAFT` | `1` |
| `school_class_id` | `BIGINT` | primary key part, foreign key to `school_class.id` | `13` |

Der Primärschlüssel
`(staff_id, school_class_id)` verhindert doppelte Zuordnungen.

### `room`

Stammdaten der Unterrichtsräume.

| Column | MySQL type | Rules | Example |
| --- | --- | --- | --- |
| `id` | `BIGINT` | primary key, auto increment | `2` |
| `room_number` | `VARCHAR(30)` | not null, unique | `A123` |
| `created_at` | `DATETIME` | not null, UTC | `2026-09-01 06:00:00` |
| `changed_at` | `DATETIME` | not null, UTC | `2026-09-01 06:00:00` |

### `terminal`

Ein Terminal kann einem Raum zugeordnet sein. Jeder Raum hat höchstens ein
Terminal. Ohne Raumzuordnung kann ein Terminal keine Anwesenheiten buchen.
Die Klasse ergibt sich aus Raum, Scanzeit und Planung.

| Column        | MySQL type | Rules | Example |
|---------------| --- | --- | --- |
| `terminal_id` | `INT` | primary key | `3` |
| `room_id`     | `BIGINT` | nullable, unique, foreign key to `room.id` (V13) | `2` |
| `created_at`  | `DATETIME` | not null, UTC | `2026-09-01 06:10:00` |
| `changed_at`  | `DATETIME` | not null, UTC | `2026-09-01 06:10:00` |

### `timetable`

Wiederverwendbare Wochenvorlage. Unterschiedliche Klassen können denselben
Stundenplan nur nacheinander nutzen.

| Column | MySQL type | Rules | Example |
| --- | --- | --- | --- |
| `id` | `BIGINT` | primary key, auto increment | `1` |
| `name` | `VARCHAR(150)` | not null | `Fachinformatik AE 2026/27` |
| `created_at` | `DATETIME` | not null, UTC | `2026-09-01 06:00:00` |
| `changed_at` | `DATETIME` | not null, UTC | `2026-09-01 06:00:00` |

### `timetable_slot`

Eine Fassung eines wiederkehrenden Unterrichtsintervalls. Bei einer Änderung
endet die alte Fassung vor dem ersten betroffenen Termin. Eine neue Fassung
beschreibt die künftigen Termine. Scanprüfung und Abrechnung lesen die Fassung,
die am betroffenen Berliner Kalendertag galt.
Neue Slots beginnen beim nächsten künftigen Termin. Änderungen und Löschungen
greifen in der nächsten Woche, wenn ein betroffener Termin dieser Woche bereits
begonnen hat.

| Column | MySQL type | Rules | Example |
| --- | --- | --- | --- |
| `id` | `BIGINT` | primary key, auto increment | `12` |
| `timetable_id` | `BIGINT` | not null, foreign key to `timetable.id` | `1` |
| `room_id` | `BIGINT` | not null, foreign key to `room.id` | `2` |
| `weekday` | `ENUM('MONTAG', 'DIENSTAG', 'MITTWOCH', 'DONNERSTAG', 'FREITAG')` | not null | `MONTAG` |
| `start_time` | `TIME` | not null | `07:30:00` |
| `end_time` | `TIME` | not null; DB CHECK `start_time <= end_time` (V5) | `09:00:00` |
| `valid_from` | `DATE` | first valid date, null for legacy slots (V6) | `2026-09-21` |
| `valid_until` | `DATE` | exclusive end, null if open; when both dates are set, `valid_from < valid_until` (V6) | `2026-10-05` |
| `series_id` | `BIGINT` | ID of the first slot version, null on the first version (V6) | `12` |
| `subject` | `VARCHAR(80)` | nullable, Fach (V9) | `Anwendungsentwicklung` |
| `teacher_id` | `BIGINT` | nullable, foreign key to `staff.id`, `ON DELETE SET NULL` (V9) | `1` |
| `created_at` | `DATETIME` | not null, UTC | `2026-09-01 06:00:00` |
| `changed_at` | `DATETIME` | not null, UTC | `2026-09-01 06:00:00` |

Slots desselben Stundenplans dürfen sich am selben Termin zeitlich nicht
überschneiden. Das Backend prüft Raumüberschneidungen an Terminen, die in
den gleichzeitig aktiven Blöcken ihrer Klassen liegen. Slots ohne Dauer
belegen keine Unterrichtszeit.

### `timetable_period`

Zeitraster eines Stundenplans mit nummerierten Stunden. Die Planung zeigt
damit auch freie Stunden und Pausen; Anwesenheit und Abrechnung lesen nur
die Slots (V8).

| Column | MySQL type | Rules | Example |
| --- | --- | --- | --- |
| `timetable_id` | `BIGINT` | primary key part, foreign key to `timetable.id`, `ON DELETE CASCADE` | `1` |
| `period_number` | `SMALLINT UNSIGNED` | primary key part | `1` |
| `starts_at` | `TIME` | not null | `07:30:00` |
| `ends_at` | `TIME` | not null; DB CHECK `starts_at < ends_at` | `08:15:00` |

### `lesson_cancellation`

Ein **Unterrichtsausfall**: eine für ein Datum als ausgefallen markierte
Unterrichtszeit einer Klasse (V10). Sie zählt nicht als geplanter Unterricht
und greift über die Zeitüberschneidung mit den Slots des Tages. Seit V15 gilt
der Ausfall nur innerhalb des Blockplans, in dem er eingetragen wurde.

| Column | MySQL type | Rules | Example |
| --- | --- | --- | --- |
| `id` | `BIGINT` | primary key, auto increment | `3` |
| `class_id` | `BIGINT` | not null, foreign key to `school_class.id`, `ON DELETE CASCADE` | `13` |
| `block_plan_id` | `BIGINT` | not null, foreign key to `block_plan.id` | `1` |
| `lesson_date` | `DATE` | not null | `2026-10-12` |
| `start_time` | `TIME` | not null | `09:15:00` |
| `end_time` | `TIME` | not null; DB CHECK `start_time < end_time` | `10:45:00` |
| `created_by` | `BIGINT` | nullable, foreign key to `staff.id`, `ON DELETE SET NULL` | `1` |
| `created_at` | `DATETIME` | not null, UTC | `2026-10-12 06:00:00` |

`UNIQUE(class_id, block_plan_id, lesson_date, start_time)` verhindert doppelte Einträge pro Blockplan.
Das Zurücknehmen löscht die Zeile; die Neuberechnung der Fehlzeiten steht als
`LESSON_CANCELLATION` in `attendance_audit`.

### `block_plan`

Rahmen eines Schuljahres oder Planungszeitraums. Jede Klasse gehört genau
einem aktuellen Blockplan. Welche seiner Blöcke für die Klasse gelten,
bestimmt `class_block_assignment`.

| Column | MySQL type | Rules | Example |
| --- | --- | --- | --- |
| `id` | `BIGINT` | primary key, auto increment | `1` |
| `name` | `VARCHAR(150)` | not null | `Blockplan Fachinformatik 2026/27` |
| `starts_on` | `DATE` | not null | `2026-01-01` |
| `ends_on` | `DATE` | not null; DB CHECK `starts_on <= ends_on` (V4) | `2026-12-23` |
| `created_at` | `DATETIME` | not null, UTC | `2025-12-01 08:00:00` |
| `changed_at` | `DATETIME` | not null, UTC | `2025-12-01 08:00:00` |

Beim Anlegen berechnet das Backend aus `ends_on` die Löschfrist und legt die
passende `deletion_date` an oder verwendet eine vorhandene Zeile mit demselben
Datum. Der Kontenreset erfolgt manuell.

### `block_assignment`

Ein Blockzeitraum innerhalb eines Blockplans. Beispiel: Der Plan gilt
`01.01–23.12`; ein Block gilt darin `07.10–10.11`. Mehrere zugeordnete
Klassen können im selben Block parallel in unterschiedlichen Räumen
unterrichtet werden.

| Column | MySQL type | Rules | Example |
| --- | --- | --- | --- |
| `id` | `BIGINT` | primary key, auto increment | `4` |
| `block_plan_id` | `BIGINT` | not null, foreign key to `block_plan.id` | `1` |
| `starts_on` | `DATE` | not null | `2026-10-07` |
| `ends_on` | `DATE` | not null; DB CHECK `starts_on <= ends_on` (V3) | `2026-11-10` |
| `created_at` | `DATETIME` | not null, UTC | `2026-09-01 06:00:00` |
| `changed_at` | `DATETIME` | not null, UTC | `2026-09-01 06:00:00` |

Ein Block muss vollständig innerhalb seines Blockplans liegen; Blöcke eines
Plans dürfen sich nicht überschneiden. Nur über
`class_block_assignment` zugeordnete Klassen sind in diesem Block aktiv. Zwei
Klassen dürfen denselben Stundenplan nur verwenden, wenn sich ihre
zugeordneten Blöcke zeitlich nicht überschneiden.
Ein Schüler darf dadurch an einem Datum nur einem aktiven Block angehören.
Der nächste Blockplan einer Klasse darf erst nach Ende aller Blöcke und dem
abschließenden Kontenreset des vorherigen Plans aktiviert werden; andernfalls
könnte der Reset Minuten des neuen Plans löschen. Diese zeitabhängigen Regeln prüft das Backend transaktional,
da einzelne SQL-Constraints keine Intervallüberschneidung über mehrere Zeilen
ausdrücken.

### `class_block_assignment`

N:M-Zuordnung zwischen Klassen und den einzelnen Blöcken ihres aktuellen
Blockplans. Sie bildet wechselnde Klassengruppen ab.

| Column | MySQL type | Rules | Example |
| --- | --- | --- | --- |
| `school_class_id` | `BIGINT` | primary key part, foreign key to `school_class.id` | `13` |
| `block_assignment_id` | `BIGINT` | primary key part, foreign key to `block_assignment.id` | `4` |

Der zusammengesetzte Primärschlüssel verhindert doppelte Zuordnungen. Das
Backend erzwingt transaktional, dass der Block zum aktuellen Blockplan der
Klasse gehört.

### `attendance`

Aktueller Tagesstatus eines Schülers. Der Datensatz wird beim ersten Vorgang
oder spätestens beim Tagesabschluss angelegt; vor dem ersten Statusereignis
gilt implizit `ABWESEND`.

| Column | MySQL type | Rules | Example |
| --- | --- | --- | --- |
| `id` | `BIGINT` | primary key, auto increment | `900` |
| `student_id` | `BIGINT` | not null, foreign key to `student.id` | `101` |
| `attendance_date` | `DATE` | not null, local date in `Europe/Berlin` | `2026-10-12` |
| `status` | `ENUM('ANWESEND', 'ABWESEND', 'BETRIEB', 'BETRIEBLICH_ENTSCHULDIGT', 'ENTSCHULDIGT', 'MIT_ATTEST_ENTSCHULDIGT')` | not null | `ANWESEND` |
| `full_absence` | `ENUM('ABWESEND', 'ENTSCHULDIGT')` | nullable; gesetzt, wenn der ganze Schultag versäumt wurde (V7) | `NULL` |
| `full_unexcused_minutes` | `INT` | not null, default `0`; unentschuldigte Minuten des ganzen Fehltags (V7) | `0` |
| `full_excused_minutes` | `INT` | not null, default `0`; entschuldigte Minuten des ganzen Fehltags (V7) | `0` |
| `created_at` | `DATETIME` | not null, UTC | `2026-10-12 05:45:00` |
| `changed_at` | `DATETIME` | not null, UTC | `2026-10-12 08:15:12` |

`UNIQUE(student_id, attendance_date)` erzwingt genau einen Tagesdatensatz.
Klassenabfragen verbinden Attendance über `student_id` mit `student` und
filtern nach `student.school_class_id` und `attendance_date`. Eine
Blockzuordnung wird nicht an der Attendance gespeichert: Datum, Klasse
und `class_block_assignment` reichen für die Laufzeitprüfung. Der erste Scan ist ein Audit-Statuswechsel von `ABWESEND` auf
`ANWESEND`.

Status und Minutenwirkung:

| Status | Minutenwirkung |
| --- | --- |
| `ANWESEND`, `BETRIEB` | keine Fehlminuten |
| `ABWESEND` | unentschuldigte Minuten |
| `ENTSCHULDIGT`, `MIT_ATTEST_ENTSCHULDIGT`, `BETRIEBLICH_ENTSCHULDIGT` | entschuldigte Minuten |

Ein ganzer Fehltag liegt vor, wenn der Unterricht des Tages beendet ist, keine
Anwesenheit erfasst ist und alle geplanten Minuten als Fehlminuten gebucht
sind. Bleibt ein Teil unentschuldigt, gilt der Tag als
`ABWESEND`, sonst als `ENTSCHULDIGT`. Das Backend gleicht die Tageskonten in
`student` über die Änderung von `full_absence` und den beiden Minutenspalten
ab.

### `planned_attendance_status`

Eine **Vormerkung**: ein für einen künftigen Zeitraum eingetragener Status,
etwa eine angekündigte Entschuldigung (V8). Der Minutenabgleich blendet sie in
den Statusverlauf des Tages ein; ein tatsächlich erfasstes Statusereignis ab
ihrem Beginn geht vor.

| Column | MySQL type | Rules | Example |
| --- | --- | --- | --- |
| `id` | `BIGINT` | primary key, auto increment | `8` |
| `student_id` | `BIGINT` | not null, foreign key to `student.id` | `101` |
| `attendance_date` | `DATE` | not null, local date in `Europe/Berlin` | `2026-10-19` |
| `starts_at` | `DATETIME` | not null, UTC | `2026-10-19 05:30:00` |
| `ends_at` | `DATETIME` | not null, UTC; DB CHECK `starts_at < ends_at` | `2026-10-19 13:00:00` |
| `status` | `ENUM('ENTSCHULDIGT', 'BETRIEBLICH_ENTSCHULDIGT')` | not null | `ENTSCHULDIGT` |
| `changed_by_staff_id` | `BIGINT` | not null, foreign key to `staff.id` | `1` |
| `deletion_date_id` | `BIGINT` | not null, foreign key to `deletion_date.id` | `5` |
| `created_at` | `DATETIME` | not null, UTC | `2026-10-12 09:00:00` |

`INDEX(student_id, attendance_date, starts_at)` unterstützt die Abfrage je
Schüler und Tag. Der Retention-Job löscht Vormerkungen mit ihrer Löschfrist.

### `attendance_audit`

Unveränderliches Ereignis- und Buchungsprotokoll. Es dokumentiert
Statuswechsel, Kontodeltas, Ereignisart und optionalen Auslöser.

| Column | MySQL type | Rules | Example |
| --- | --- | --- | --- |
| `id` | `BIGINT` | primary key, auto increment | `77` |
| `student_id` | `BIGINT` | not null, foreign key to `student.id` | `101` |
| `attendance_id` | `BIGINT` | nullable, foreign key to `attendance.id`; set for normal attendance audits | `900` |
| `deletion_date_id` | `BIGINT` | not null, foreign key to `deletion_date.id` | `5` |
| `event_type` | `ENUM('SCAN', 'STATUS_CHANGE', 'DAILY_CLOSE', 'ACCOUNT_RESET', 'MANUAL_ABSENCE_MINUTES', 'TIMED_EXCUSAL', 'LESSON_CANCELLATION', 'EXCUSAL_REVOCATION', 'EXCUSAL_PERIOD_END')` | not null; `MANUAL_ABSENCE_MINUTES` und `TIMED_EXCUSAL` seit V7, `LESSON_CANCELLATION` seit V10, `EXCUSAL_REVOCATION` seit V14 | `STATUS_CHANGE` |
| `changed_by_staff_id` | `BIGINT` | nullable, foreign key to `staff.id` | `1` |
| `terminal_id` | `INT` | nullable, foreign key to `terminal.terminal_id` | `NULL` |
| `old_status` | same enum as `attendance.status` | nullable; set only with `new_status` | `ANWESEND` |
| `new_status` | same enum as `attendance.status` | nullable; set only with `old_status`; must differ | `ENTSCHULDIGT` |
| `occurred_at` | `DATETIME` | not null, fachlicher UTC-Zeitpunkt | `2026-10-12 08:15:00` |
| `unexcused_minutes_delta` | `INT` | not null, default `0`, signed | `0` |
| `excused_minutes_delta` | `INT` | not null, default `0`, signed | `45` |
| `request_id` | `CHAR(36)` | nullable; Anfrage-ID einer händischen Buchung, `UNIQUE(attendance_id, request_id)` (V7) | `NULL` |
| `excusal_ends_at` | `DATETIME` | nullable, UTC; Ende einer befristeten Entschuldigung, nach `occurred_at` (V7) | `2026-10-12 10:00:00` |
| `excusal_status` | `ENUM('ENTSCHULDIGT', 'BETRIEBLICH_ENTSCHULDIGT', 'MIT_ATTEST_ENTSCHULDIGT')` | nullable; Status der befristeten Entschuldigung (V7) | `ENTSCHULDIGT` |
| `excusal_reason` | `VARCHAR(250)` | nullable; optionaler Grund der befristeten Entschuldigung (V7) | `Arzttermin` |
| `note` | `VARCHAR(200)` | nullable; Pflichtvermerk händischer Fehlminuten (V11) | `Unterricht verlassen` |
| `created_at` | `DATETIME` | not null, technischer UTC-Zeitpunkt | `2026-10-12 08:16:00` |

Normale Audits setzen `attendance_id`; `ACCOUNT_RESET` lässt sie leer. Bei
gesetzter Attendance muss deren Schüler mit `student_id` übereinstimmen.
`SCAN` setzt nur `terminal_id`; `STATUS_CHANGE`, `ACCOUNT_RESET`,
`MANUAL_ABSENCE_MINUTES`, `TIMED_EXCUSAL`, `LESSON_CANCELLATION`,
`EXCUSAL_REVOCATION` und `EXCUSAL_PERIOD_END` setzen nur `changed_by_staff_id`;
`DAILY_CLOSE` setzt keine der beiden Referenzen. Der `event_type` beschreibt
den Vorgang. Die optionalen Fremdschlüssel zeigen den Auslöser.

Nur `TIMED_EXCUSAL` füllt die drei `excusal_*`-Spalten und setzt keinen
Statuswechsel; das sichert ein DB-CHECK aus V7. `MANUAL_ABSENCE_MINUTES` bucht
**händische Fehlminuten** mit Vermerk; eine Rücknahme ist ein weiterer Audit
mit negativem Delta. `LESSON_CANCELLATION` hält die Neuberechnung nach dem
Eintragen oder Zurücknehmen eines Unterrichtsausfalls fest.
`EXCUSAL_REVOCATION` nimmt alle früheren Entschuldigungen desselben Tages
zurück: Die Anwendung blendet entschuldigende Statuswechsel, befristete
Entschuldigungen und die als `EXCUSAL_PERIOD_END` protokollierten
automatischen Rücksetzungen beim Lesen aus. Die Minutendeltas bleiben in
der Berechnung erhalten. Die Zeilen selbst bleiben unverändert; Vormerkungen
des Tages werden gelöscht.

Bei einem Statuswechsel sind `old_status` und `new_status` gesetzt. Ohne
Statuswechsel sind beide `NULL`. Ein normales Audit muss einen Statuswechsel,
eine befristete Entschuldigung oder mindestens ein Delta ungleich `0`
enthalten. Ein Reset-Audit darf beide
Deltas `0` enthalten: Ohne eigene Reset-Tabelle ist dieser Marker nötig, um
auch den manuellen Reset eines bereits leeren Kontos nachzuweisen. Ebenso darf
`EXCUSAL_REVOCATION` ohne Statuswechsel mit beiden Deltas `0` stehen, denn es
hält die Rücknahme auch fest, wenn sich keine Minuten ändern.

`new_status` gilt ab `occurred_at` bis zum nächsten Ereignis, bei gleichem
Zeitpunkt sortiert nach Audit-`id`. `old_status` dokumentiert den bei
Erstellung bekannten Status vor diesem Ereignis, wird aber nicht zur
Minutenberechnung benutzt.
So bleibt ein rückdatiertes Audit unveränderlich und die Berechnung folgt
allein der Ereignisreihenfolge.

Für denselben Schüler sind mehrere `ACCOUNT_RESET`-Audits mit derselben
`deletion_date_id` zulässig. Jeder manuelle Reset erzeugt einen eigenen Audit;
die Löschfrist der Anwesenheitsdaten bleibt davon unberührt.

### `deletion_date`

Löschfrist für Attendance-Audits und die darüber ermittelten Attendances.

| Column | MySQL type | Rules | Example |
| --- | --- | --- | --- |
| `id` | `BIGINT` | primary key, auto increment | `5` |
| `delete_after` | `DATE` | not null, unique; Löschung um 00:00 Europe/Berlin | `2027-06-23` |

Beim Erstellen eines Blockplans berechnet das Backend `ends_on + 6 Kalendermonate`
und legt diese Zeile transaktional an oder verwendet sie
wieder. Beim Erzeugen eines Audits ermittelt das Backend die zum damaligen Klassenplan
berechnete Frist und setzt `attendance_audit.deletion_date_id`.

### `raw_scan`

Minimaler unveränderter Eingang eines parsebaren Scanauftrags. Er bleibt von
Attendance und Audit getrennt, weil seine technische Aufbewahrungsfrist
kürzer ist.

| Column | MySQL type | Rules | Example |
| --- | --- | --- | --- |
| `scan_id` | `CHAR(36)` | primary key, UUIDv4 from JavaFX | `00000000-0000-4000-8000-000000000001` |
| `rfid_uid` | `VARCHAR(64)` | not null, plaintext | `TEST-UID-001` |
| `scanned_at` | `DATETIME` | not null, unchanged JavaFX UTC instant | `2026-10-12 05:45:12` |
| `created_at` | `DATETIME` | not null, one backend receipt instant in UTC | `2026-10-12 05:45:13` |

Der Rohscan enthält bewusst keine Terminalreferenz. Terminal-ID, mTLS-Identität
und persistierte Zuordnung werden ausschließlich während der Fachvalidierung
verglichen. Ein Ergebniscode oder Ablehnungsgrund gehört ebenfalls nicht in den
Rohscan, weil er erst aus der Fachlogik entsteht.

Das Backend prüft vor der Fachlogik den Primärschlüssel. Existiert die Scan-ID
bereits, endet der Retry neutral mit `SCAN_ALREADY_RECEIVED`; Attendance,
Audit und Konten bleiben unverändert. Der erste Rohscan und alle fachlichen
Änderungen werden in einer gemeinsamen Transaktion erst am Ende committed.
Ein separater früher Commit wäre falsch, weil ein Absturz dann einen Rohscan
ohne abgeschlossene Fachverarbeitung hinterließe und der Retry blockiert wäre.

## Verarbeitung

### Scan

1. JavaFX erzeugt UUIDv4 und sekundengenaue UTC-Scanzeit und sendet sie mit
   UID und Terminal-ID per HTTPS/mTLS.
2. Das Backend lehnt vorhandene Scan-IDs vor der Fachlogik neutral ab und
   legt sonst den `raw_scan` innerhalb der gemeinsamen Transaktion an.
3. Persistiertes Terminal und verifizierte Clientidentität müssen zur
   gemeldeten Nummer passen. Der Terminalraum bestimmt den Scanraum.
4. Die Scanzeit muss in einem stattfindenden Slot liegen oder, ab 07:30 Uhr
   Berliner Zeit, vor einem solchen Slot desselben Tages (**frühes
   Einstechen**); dann zählt der nächste Slot. Der Slot muss zum Stundenplan
   der aktuellen Schülerklasse gehören, im Raum des Terminals liegen, und der
   aktive Block muss der Klasse über `class_block_assignment` zugeordnet sein.
5. Ein Scan setzt nur `ABWESEND` oder `BETRIEBLICH_ENTSCHULDIGT` zum
   Scanzeitpunkt auf `ANWESEND`. Jeder andere Status, einschließlich `ANWESEND`, wird
   abgelehnt; Schüler dürfen ihren Status nicht selbst korrigieren.
6. Attendance, Audit und Kontodelta werden durch den gemeinsamen Abgleich
   gespeichert. Das Terminal erhält nur eine neutrale Antwort ohne UID,
   Namen, Klasse oder Status.

Scans vor 07:30 Uhr, nach dem letzten Slot des Tages, für einen Slot in einem
anderen Raum oder ohne eindeutige aktive Zuordnung sind ungültig. Ausgefallene
Slots zählen nicht. `scanned_at` muss sekundengenau sein. Liegt der Zeitpunkt
höchstens eine Minute nach dem Backend-Eingang, zählt der Scan zur
Eingangszeit; bei größerer Abweichung wird er endgültig abgelehnt. `raw_scan`
behält dabei den gemeldeten Zeitpunkt.

Gepufferte Scans werden pro Terminal vor frischen Scans zugestellt.
Verschiedene Terminals können dennoch eine vertauschte Ankunftsreihenfolge
verursachen. Ein früherer gültiger Scan darf die Ankunft rückwirkend
korrigieren; spätere Statusereignisse bleiben wirksam.

### Statuswechsel und Minutenabgleich

Lehrkräfte dürfen einen Status jederzeit übermitteln. `occurred_at` muss im
betroffenen lokalen Kalendertag liegen und darf nicht in der Zukunft liegen.
Ein Ereignis in einer Pause ist erlaubt, erzeugt für die Pause aber keine
Minuten.

Jeder Scan, Lehrerwechsel und Tagesabschluss verwendet dieselbe
transaktionale Abgleichsfunktion:

1. Klasse, Löschfrist, Student und Attendance in dieser Reihenfolge sperren.
2. Statusereignisse nach `occurred_at`, dann Audit-`id`, laden. Vor dem ersten
   Ereignis gilt `ABWESEND`.
3. Abrechnungsgrenze als Minimum aus Backend-Zeitpunkt und Ende des letzten
   Tagesslots bestimmen.
4. Statusintervalle mit den Slots des Tages schneiden. Künftige Slotanteile
   bleiben ungebucht.
5. Ungerundete Anteile je Konto über alle Slots addieren und erst die
   jeweilige Tagessumme auf volle Minuten abrunden. Dadurch bleiben
   Teilminuten zwischen Slots erhalten.
6. Bereits auditierte Deltas des Tages als Istwert summieren und nur
   `Soll - Ist` buchen.
7. `attendance.status` auf den letzten wirksamen Tagesstatus setzen und bei
   Statuswechsel oder Delta ungleich `0` ein Audit anlegen.

Beispiel: Slots `07:30–09:00` und `09:15–10:45`, erster Scan `09:15`.
Es entstehen `90` unentschuldigte Minuten; die Pause zählt nicht. Wird der
Schüler im letzten Slot ab `10:00` entschuldigt, zählt nur dessen betroffener
Slotanteil zum entschuldigten Konto. Ein kompletter Wechsel des letzten Slots
auf abwesend oder entschuldigt bucht dessen volle Dauer.

Ein wiederholter Job oder Request berechnet dasselbe Soll. Da nur die
Differenz zu bestehenden Audit-Deltas gebucht wird, entsteht keine
Doppelbuchung. Rückdatierte Änderungen rechnen den bereits vergangenen
Tagesteil, bei vergangenen Tagen den ganzen Tag neu; bestehende Audits werden
nicht verändert.

### Tagesabschluss

Der Tagesabschluss läuft je aktivem Block und zugeordneter Klasse nach deren
letztem Slot. Für jeden Schüler der Klasse mit Unterrichtszeit wird bei Bedarf
eine Attendance angelegt. Ohne Statusereignis gilt der ganze Tag als
`ABWESEND` und alle geplanten Minuten werden unentschuldigt gebucht.

Ein Tag ist offen, wenn eine erwartete Attendance fehlt oder Soll und
auditierte Deltas abweichen. Der Nachholjob läuft um 00:15 Uhr Europe/Berlin
und beim Backendstart. Er verarbeitet nur offene, bereits beendete Tage des
aktuellen Klassenplans ab dem Berliner Anlagetag des Schülers. Tage bis
einschließlich des letzten Resettags und abgelaufene Aufbewahrungsfristen
bleiben ausgeschlossen. Es gibt keinen separaten Abschlussmarker:
Der Soll-Ist-Abgleich ist selbst idempotent und
verhindert einen zweiten Kontoeffekt.

### Kontenreset und Retention

Ein Administrator kann einen einzelnen Reset für eine Klasse und einen
Blockplan starten. Den Abschlussreset löst ein Administrator oder die
zuständige Klassenleitung mit dem Blockplanwechsel aus.

Mehrere manuelle Kontenresets sind innerhalb eines Blockplans möglich. Das
Backend holt fehlende Tagesabrechnungen vor dem Reset nach und setzt beide
Konten in derselben Transaktion auf `0`. Verbleibende Unterrichtsslots am
aktuellen Tag verhindern den Reset. Je Schüler und Reset entsteht ein
`attendance_audit` mit `event_type = ACCOUNT_RESET`, dem auslösenden
`changed_by_staff_id`, leerer `attendance_id`, der Löschfrist des
zurückgesetzten Plans und negativen bisherigen Kontoständen. Bei bereits leeren Konten sind
beide Deltas `0`; der Audit dokumentiert auch diesen Reset. Mehrere Resets
im selben Plan verwenden dieselbe Löschfrist und ändern sie nicht.
Der letzte Berliner Resettag sperrt die Attendances des zurückgesetzten Plans
bis einschließlich dieses Tages. Der Folgeplan kann am selben Berliner Tag
beginnen.

Nach Ende aller Blöcke erfolgen Abschlussreset und Planwechsel in derselben
Transaktion. Ist die Löschfrist des alten Plans bereits erreicht, werden die
fälligen Resetprotokolle in dieser Transaktion gelöscht. Die Klasse und ihre
Schülerzuordnungen bleiben bestehen.

Der Rohscan-Job läuft stündlich und löscht Scans ab einem Alter von `14`
Tagen seit `raw_scan.created_at`. Bei störungsfreiem Betrieb beträgt die
zusätzliche Wartezeit weniger als eine Stunde. Am Kalendertag
`deletion_date.delete_after` um `00:00 Europe/Berlin` lädt der Retention-Job
die fälligen Audits und merkt sich deren nichtleere `attendance_id`. Danach
löscht er die Audits und die so ermittelten Attendances. Die
`deletion_date`-Zeilen bleiben erhalten. Reset-Audits haben keine Attendance
und werden nur selbst gelöscht. Der Job setzt keine Zeitkonten zurück. Blockpläne und
Blockzuordnungen werden beim jährlichen Planersatz getrennt behandelt;
Stundenpläne und Klassen werden nur manuell gelöscht, wenn keine Referenzen
mehr bestehen. Schüler, Staff, Terminals und Räume bleiben erhalten.

## Required Indexes and Validation

| Area | Rule |
| --- | --- |
| Class identity | `UNIQUE(school_class.class_code)` |
| UID | `UNIQUE(student.rfid_uid)` |
| Terminal | primary key `terminal.terminal_id`; `UNIQUE(terminal.room_id)` |
| Teacher assignment | primary key `(teacher_class.staff_id, teacher_class.school_class_id)` |
| Class block assignment | primary key `(class_block_assignment.school_class_id, class_block_assignment.block_assignment_id)`; backend requires the same current block plan. |
| Scan idempotency | primary key `raw_scan.scan_id` |
| Raw scan retention and log view | `INDEX(raw_scan.created_at)` (V2), `INDEX(raw_scan.scanned_at)` (V12) |
| Manual booking idempotency | `UNIQUE(attendance_audit.attendance_id, attendance_audit.request_id)` (V7) |
| Lesson cancellation | `UNIQUE(lesson_cancellation.class_id, block_plan_id, lesson_date, start_time)` (V15) |
| Daily attendance | `UNIQUE(attendance.student_id, attendance.attendance_date)` |
| Audit reconciliation | `INDEX(attendance_audit.attendance_id)`, `INDEX(attendance_audit.occurred_at)` |
| Retention | `UNIQUE(deletion_date.delete_after)`, `INDEX(attendance_audit.deletion_date_id)` |
| Reset audit | Multiple `ACCOUNT_RESET` audits per student and deletion date are allowed; each manual reset is audited. |
| Interval order | DB CHECKs require `starts_on <= ends_on` for blocks and plans, and `start_time <= end_time` for slots (V3–V5); equal boundaries are allowed. |
| Block validity | Backend rejects blocks outside their block plan and overlapping blocks in one plan. |
| Timetable reuse | Backend rejects the same timetable for classes whose assigned blocks overlap in time. |
| Slot validity | Backend planning rejects overlaps in one timetable (#40); interval order is enforced by the DB CHECK above. |
| Room resolution | Backend rejects same-room slot overlaps across simultaneously active assignments. |
| Audit actor | Backend enforces event-specific Staff/Terminal references and their mutual exclusion. |
| Audit content | Backend enforces status-pair consistency; only a Reset-Audit may have no status change and two zero deltas. |
| Minute accounts | Backend checks both accounts `>= 0`, locks and updates accounts with audit in one transaction. |
| Reset boundary | Backend rejects corrections after the student's manual plan reset. |

Die Reihenfolge der Grenzen einer Zeile sichern die DB-CHECKs bei INSERT
und UPDATE; gleiche Grenzen sind zulässig. Ungültige Bestandsdaten brechen
die jeweilige Migration ab und werden nicht automatisch korrigiert oder
gelöscht. Eine strengere fachliche Mindestdauer für Slots ist in den Issues
nicht festgelegt.

Überschneidungs- und tabellenübergreifende Regeln gehören dagegen ins Backend,
weil MySQL-Checks keine konkurrierenden Zeilen zuverlässig vergleichen. Die
betroffenen Planungszeilen werden beim Prüfen gesperrt, damit parallele
Requests keine Überschneidung einschleusen.

## Creation Order

1. `staff`, `room` und `terminal` anlegen.
2. `timetable` und seine nichtüberlappenden `timetable_slot`-Einträge anlegen.
3. `block_plan` und die aus `ends_on` berechnete `deletion_date` in derselben
   Transaktion anlegen.
4. `school_class` mit Klassenlehrer, genau einem aktuellen Blockplan und
   Stundenplan anlegen; bei Bedarf `teacher_class` ergänzen. Dieselben
   Stundenpläne dürfen nur zeitversetzt verwendet werden.
5. `student` anlegen und seiner aktuellen Klasse zuordnen.
6. `block_assignment` innerhalb des Plans anlegen und alle Zeit- und
   Raumkonflikte prüfen.
7. Klassen den vorgesehenen Blöcken über `class_block_assignment` zuordnen.
8. `attendance`, `attendance_audit` und `raw_scan` entstehen durch Scan,
   Lehreraktion oder Tagesabschluss; Benutzer legen sie nicht direkt an.
9. Ein Administrator kann die Konten innerhalb des aktuellen Plans
   klassenweise mehrfach zurücksetzen; jeder Reset erzeugt einen
   `ACCOUNT_RESET`-Audit je Schüler. Nach Planende und abschließendem
   Reset ersetzt er den Plan.

## Relationship Summary

- `room 1 — 0..1 terminal`
- `room 1 — N timetable_slot`
- `timetable 1 — N timetable_slot`
- `timetable 1 — N timetable_period`
- `staff 0..1 — N timetable_slot` als unterrichtende Lehrkraft
- `school_class 1 — N lesson_cancellation`
- `block_plan 1 — N lesson_cancellation`
- `student 1 — N planned_attendance_status`; jede Vormerkung hat eine
  `deletion_date` und die eintragende Person in `staff`
- `block_plan 1 — N block_assignment`
- `block_plan 1 — N school_class`
- `timetable 1 — N school_class`
- `school_class N — M block_assignment` über `class_block_assignment`
- `school_class 1 — N student`
- `student 1 — N attendance`
- `attendance 0..1 — N attendance_audit`; Reset-Audits besitzen keine
  Attendance.
- `deletion_date 1 — N attendance_audit`
- `student 1 — N attendance_audit`
- `staff 1 — N attendance_audit` für Personalereignisse
- `terminal 1 — N attendance_audit` für Scans
- `staff N — M school_class` über `teacher_class`; zusätzlich besitzt jede
  Klasse genau einen `class_teacher_id`.
