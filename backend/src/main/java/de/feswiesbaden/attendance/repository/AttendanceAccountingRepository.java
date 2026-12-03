package de.feswiesbaden.attendance.repository;

import de.feswiesbaden.attendance.enums.AttendanceStatus;
import de.feswiesbaden.attendance.enums.AuditEventType;
import de.feswiesbaden.attendance.enums.Weekday;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;

/**
 * Liest und speichert Tagesanwesenheiten, Fehlminutenkonten und Änderungsprotokolle.
 *
 * <p>Die aufrufenden Services bilden die Transaktionsgrenze. Datenbanksperren bleiben bis zum Ende
 * dieser Transaktion bestehen. Konten werden durch Sperren des Schülerdatensatzes geschützt
 */
@Repository
public class AttendanceAccountingRepository {
  /** Spalten eines Audits mit dem Tabellenalias h, passend zu {@link #audit(ResultSet)} */
  private static final String AUDIT_COLUMNS =
      " h.id, h.attendance_id, h.deletion_date_id, h.event_type, h.occurred_at,"
          + " h.excusal_ends_at, h.excusal_status, h.excusal_reason, h.old_status, h.new_status,"
          + " h.unexcused_minutes_delta, h.excused_minutes_delta";

  private final JdbcTemplate jdbc;

  public AttendanceAccountingRepository(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  /**
   * Lädt die Fehlminutenkonten einer Klasse und sperrt die Schülerdatensätze in aufsteigender
   * ID-Reihenfolge
   */
  public List<Account> lockAccounts(Long classId) {
    return jdbc.query(
        "SELECT id, unexcused_minutes_account, excused_minutes_account, created_at"
            + " FROM student WHERE school_class_id = ? ORDER BY id FOR UPDATE",
        this::account,
        classId);
  }

  /** Lädt die Fehlminutenkonten und sperrt den Schüler bei Bedarf, sofern er zur Klasse gehört */
  public Optional<Account> findAccount(Long studentId, Long classId, boolean lock) {
    return jdbc
        .query(
            "SELECT id, unexcused_minutes_account, excused_minutes_account, created_at"
                + " FROM student WHERE id = ? AND school_class_id = ?"
                + (lock ? " FOR UPDATE" : ""),
            this::account,
            studentId,
            classId)
        .stream()
        .findFirst();
  }

  /**
   * Liefert Klassen-IDs, deren Blockplan begonnen hat und dessen Löschdatum noch nicht erreicht ist
   */
  public List<Long> findClassesToClose(LocalDate today) {
    return jdbc.queryForList(
        "SELECT c.id FROM school_class c JOIN block_plan p ON p.id = c.block_plan_id"
            + " WHERE p.starts_on <= ? AND DATE_ADD(p.ends_on, INTERVAL 6 MONTH) > ? ORDER BY c.id",
        Long.class,
        today,
        today);
  }

  /** Lädt die Blockzeiträume der Klasse nach Beginn sortiert, bei Bedarf mit Lesesperre */
  public List<Period> findPeriods(Long classId, boolean lock) {
    return jdbc.query(
        "SELECT b.block_plan_id, b.starts_on, b.ends_on FROM block_assignment b"
            + " JOIN class_block_assignment c ON c.block_assignment_id = b.id WHERE c.school_class_id = ?"
            + " ORDER BY b.starts_on"
            + (lock ? " FOR SHARE" : ""),
        (row, index) ->
            new Period(
                row.getLong("block_plan_id"),
                row.getDate("starts_on").toLocalDate(),
                row.getDate("ends_on").toLocalDate()),
        classId);
  }

  /** Lädt die Unterrichtszeiten nach Beginn sortiert und verwendet bei Bedarf eine Lesesperre */
  public List<Slot> findSlots(Long timetableId, boolean lock) {
    return jdbc.query(
        "SELECT weekday, start_time, end_time, room_id, valid_from, valid_until, subject, teacher_id"
            + " FROM timetable_slot"
            + " WHERE timetable_id = ? AND start_time < end_time ORDER BY start_time, id"
            + (lock ? " FOR SHARE" : ""),
        (row, index) ->
            new Slot(
                Weekday.valueOf(row.getString("weekday")).dayOfWeek(),
                row.getTime("start_time").toLocalTime(),
                row.getTime("end_time").toLocalTime(),
                row.getLong("room_id"),
                row.getObject("valid_from", LocalDate.class),
                row.getObject("valid_until", LocalDate.class),
                row.getString("subject"),
                row.getObject("teacher_id", Long.class)),
        timetableId);
  }

  /** Lädt die als ausgefallen markierten Unterrichtszeiten der Klasse */
  public List<Cancellation> findCancellations(Long classId) {
    return jdbc.query(
        "SELECT lesson_date, start_time, end_time FROM lesson_cancellation WHERE class_id = ?"
            + " ORDER BY lesson_date, start_time",
        (row, index) ->
            new Cancellation(
                row.getObject("lesson_date", LocalDate.class),
                row.getTime("start_time").toLocalTime(),
                row.getTime("end_time").toLocalTime()),
        classId);
  }

  /** Speichert einen Unterrichtsausfall mit einer Kopie der Unterrichtszeit */
  public void insertCancellation(
      Long classId,
      LocalDate date,
      LocalTime startsAt,
      LocalTime endsAt,
      Long staffId,
      LocalDateTime now) {
    jdbc.update(
        "INSERT INTO lesson_cancellation"
            + " (class_id, lesson_date, start_time, end_time, created_by, created_at)"
            + " VALUES (?, ?, ?, ?, ?, ?)",
        classId,
        date,
        startsAt,
        endsAt,
        staffId,
        now);
  }

  /** Entfernt den gespeicherten Ausfall, der am Datum um startsAt beginnt */
  public void deleteCancellation(Long classId, LocalDate date, LocalTime startsAt) {
    jdbc.update(
        "DELETE FROM lesson_cancellation WHERE class_id = ? AND lesson_date = ? AND start_time = ?",
        classId,
        date,
        startsAt);
  }

  /** Enthält Datum und kopierte Uhrzeiten einer ausgefallenen Unterrichtszeit */
  public record Cancellation(LocalDate date, LocalTime startsAt, LocalTime endsAt) {}

  /**
   * Prüft, ob am angegebenen Tag eine andere Klasse denselben Raum in einem überlappenden Zeitraum
   * belegt. Nur Klassen zählen, deren aktueller Blockplan und ein zugeordneter Block dieses Plans
   * den Tag einschließen. Slots ohne Dauer belegen den Raum nicht
   */
  public boolean roomDoubleBooked(
      long excludeClassId, long roomId, LocalTime startsAt, LocalTime endsAt, LocalDate date) {
    return jdbc.queryForObject(
        """
        SELECT EXISTS(SELECT 1 FROM school_class c
        JOIN timetable_slot s ON s.timetable_id = c.timetable_id
        JOIN class_block_assignment cba ON cba.school_class_id = c.id
        JOIN block_assignment b ON b.id = cba.block_assignment_id
        JOIN block_plan p ON p.id = c.block_plan_id
        WHERE c.id <> ? AND s.room_id = ? AND s.weekday = ?
          AND s.start_time < s.end_time AND s.start_time < ? AND s.end_time > ?
          AND (s.valid_from IS NULL OR s.valid_from <= ?)
          AND (s.valid_until IS NULL OR s.valid_until > ?)
          AND b.block_plan_id = c.block_plan_id AND b.starts_on <= ? AND b.ends_on >= ?
          AND p.starts_on <= ? AND p.ends_on >= ?)
        """,
        Boolean.class,
        excludeClassId,
        roomId,
        Weekday.values()[date.getDayOfWeek().ordinal()].name(),
        endsAt,
        startsAt,
        date,
        date,
        date,
        date,
        date,
        date);
  }

  /** Lädt die Tagesanwesenheiten eines Schülers, bei Bedarf mit Sperre */
  public List<DayAttendance> findAttendances(Long studentId, boolean lock) {
    return jdbc.query(
        "SELECT id, attendance_date, status, full_absence, full_unexcused_minutes, full_excused_minutes"
            + " FROM attendance WHERE student_id = ? ORDER BY attendance_date"
            + (lock ? " FOR UPDATE" : ""),
        (row, index) ->
            new DayAttendance(
                row.getLong("id"),
                row.getDate("attendance_date").toLocalDate(),
                AttendanceStatus.valueOf(row.getString("status")),
                new FullDay(
                    nullableStatus(row.getString("full_absence")),
                    row.getInt("full_unexcused_minutes"),
                    row.getInt("full_excused_minutes"))),
        studentId);
  }

  /** Lädt die Änderungsprotokolle eines Schülers, bei Bedarf mit Sperre */
  public List<Audit> findAudits(Long studentId, boolean lock) {
    return Audit.withoutRevokedExcusals(
        jdbc.query(
        "SELECT"
            + AUDIT_COLUMNS
            + " FROM attendance_audit h WHERE h.student_id = ? ORDER BY h.occurred_at, h.id"
            + (lock ? " FOR UPDATE" : ""),
        (row, index) -> audit(row),
        studentId));
  }

  /** Liest aufbewahrte Audits einer Klasse nach Datum und Schüler gruppiert */
  public Map<LocalDate, Map<Long, List<Audit>>> findClassDayAudits(
      Long classId, LocalDate from, LocalDate through, LocalDate today) {
    return jdbc.query(
        "SELECT a.attendance_date, h.student_id,"
            + AUDIT_COLUMNS
            + """

        FROM attendance_audit h
        JOIN attendance a ON a.id = h.attendance_id AND a.student_id = h.student_id
        JOIN student s ON s.id = a.student_id
        JOIN deletion_date d ON d.id = h.deletion_date_id
        WHERE s.school_class_id = ? AND a.attendance_date BETWEEN ? AND ? AND d.delete_after > ?
        """,
        rows -> {
          Map<LocalDate, Map<Long, List<Audit>>> days = new HashMap<>();
          while (rows.next()) {
            days.computeIfAbsent(
                    rows.getObject("attendance_date", LocalDate.class), date -> new HashMap<>())
                .computeIfAbsent(rows.getLong("student_id"), id -> new ArrayList<>())
                .add(audit(rows));
          }
          days.values()
              .forEach(day -> day.replaceAll((id, audits) -> Audit.withoutRevokedExcusals(audits)));
          return days;
        },
        classId,
        from,
        through,
        today);
  }

  /** Liest die aufbewahrten Tagesaudits eines Schülers aus dem gewählten Datumsbereich */
  public Map<LocalDate, List<Audit>> findStudentDayAudits(
      Long studentId, LocalDate from, LocalDate through, LocalDate today) {
    return jdbc.query(
        "SELECT a.attendance_date,"
            + AUDIT_COLUMNS
            + """

        FROM attendance_audit h
        JOIN attendance a ON a.id = h.attendance_id AND a.student_id = h.student_id
        JOIN deletion_date d ON d.id = h.deletion_date_id
        WHERE h.student_id = ? AND a.attendance_date BETWEEN ? AND ? AND d.delete_after > ?
        """,
        rows -> {
          Map<LocalDate, List<Audit>> days = new HashMap<>();
          while (rows.next()) {
            days.computeIfAbsent(
                    rows.getObject("attendance_date", LocalDate.class), date -> new ArrayList<>())
                .add(audit(rows));
          }
          days.replaceAll((date, audits) -> Audit.withoutRevokedExcusals(audits));
          return days;
        },
        studentId,
        from,
        through,
        today);
  }

  /** Liest bereits abgerechnete ganze Fehltage aus aufbewahrten Anwesenheiten */
  public Map<LocalDate, AttendanceStatus> findFullAbsences(
      Long studentId, LocalDate from, LocalDate through, LocalDate today) {
    return jdbc.query(
        """
        SELECT a.attendance_date, a.full_absence
        FROM attendance a
        WHERE a.student_id = ? AND a.attendance_date BETWEEN ? AND ? AND a.full_absence IS NOT NULL
          AND EXISTS (SELECT 1 FROM attendance_audit h
                      JOIN deletion_date d ON d.id = h.deletion_date_id
                      WHERE h.attendance_id = a.id AND d.delete_after > ?)
        """,
        rows -> {
          Map<LocalDate, AttendanceStatus> days = new HashMap<>();
          while (rows.next()) {
            days.put(
                rows.getObject("attendance_date", LocalDate.class),
                AttendanceStatus.valueOf(rows.getString("full_absence")));
          }
          return days;
        },
        studentId,
        from,
        through,
        today);
  }

  /** Liefert den Zeitpunkt des letzten Kontenresets für die Anzeige der Korrektursperre */
  public Optional<LocalDateTime> latestResetAt(Long studentId) {
    return jdbc.query(
        """
        SELECT occurred_at FROM attendance_audit
        WHERE student_id = ? AND event_type = 'ACCOUNT_RESET'
        ORDER BY id DESC LIMIT 1
        """,
        rows ->
            rows.next() ? Optional.of(rows.getObject(1, LocalDateTime.class)) : Optional.empty(),
        studentId);
  }

  /** Löscht die Vormerkungen eines Schülers für einen Berliner Tag */
  public void deletePlannedStatuses(Long studentId, LocalDate date) {
    jdbc.update(
        "DELETE FROM planned_attendance_status WHERE student_id = ? AND attendance_date = ?",
        studentId,
        date);
  }

  /** Liest ein Audit mit Statuswechsel und beiden Minutendeltas */
  private Audit audit(ResultSet row) throws SQLException {
    return new Audit(
        row.getLong("id"),
        row.getObject("attendance_id", Long.class),
        row.getLong("deletion_date_id"),
        AuditEventType.valueOf(row.getString("event_type")),
        row.getObject("occurred_at", LocalDateTime.class),
        row.getObject("excusal_ends_at", LocalDateTime.class),
        nullableStatus(row.getString("excusal_status")),
        row.getString("excusal_reason"),
        nullableStatus(row.getString("new_status")),
        row.getInt("unexcused_minutes_delta"),
        row.getInt("excused_minutes_delta"),
        nullableStatus(row.getString("old_status")));
  }

  /** Wandelt einen gespeicherten Status um; eine leere Spalte bleibt null */
  private static AttendanceStatus nullableStatus(String status) {
    return status == null ? null : AttendanceStatus.valueOf(status);
  }

  /** Legt eine Tagesanwesenheit an und liefert ihre erzeugte ID */
  public Long insertAttendance(
      Long studentId, LocalDate date, AttendanceStatus status, LocalDateTime now) {
    var key = new GeneratedKeyHolder();
    jdbc.update(
        connection -> {
          var insert =
              connection.prepareStatement(
                  "INSERT INTO attendance (student_id, attendance_date, status, created_at, changed_at)"
                      + " VALUES (?, ?, ?, ?, ?)",
                  Statement.RETURN_GENERATED_KEYS);
          insert.setLong(1, studentId);
          insert.setObject(2, date);
          insert.setString(3, status.name());
          insert.setObject(4, now);
          insert.setObject(5, now);
          return insert;
        },
        key);
    return key.getKey().longValue();
  }

  /** Liest die aufbewahrten Vormerkungen eines Schülers für den angegebenen Zeitraum */
  public List<PlannedStatus> findPlannedStatuses(
      Long studentId, LocalDate from, LocalDate through, LocalDate today, boolean lock) {
    return jdbc.query(
        """
        SELECT p.student_id, p.attendance_date, p.starts_at, p.ends_at, p.status
        FROM planned_attendance_status p JOIN deletion_date d ON d.id = p.deletion_date_id
        WHERE p.student_id = ? AND p.attendance_date BETWEEN ? AND ? AND d.delete_after > ?
        ORDER BY p.starts_at
        """
            + (lock ? " FOR UPDATE" : ""),
        this::plannedStatus,
        studentId,
        from,
        through,
        today);
  }

  /** Liest die Vormerkungen einer Klasse für einen zusammenhängenden Zeitraum */
  public List<PlannedStatus> findClassPlannedStatuses(
      Long classId, LocalDate from, LocalDate through, LocalDate today) {
    return jdbc.query(
        """
        SELECT p.student_id, p.attendance_date, p.starts_at, p.ends_at, p.status
        FROM planned_attendance_status p JOIN deletion_date d ON d.id = p.deletion_date_id
        JOIN student s ON s.id = p.student_id
        WHERE s.school_class_id = ? AND p.attendance_date BETWEEN ? AND ? AND d.delete_after > ?
        ORDER BY p.starts_at
        """,
        this::plannedStatus,
        classId,
        from,
        through,
        today);
  }

  /** Protokolliert die Vormerkung mit ihrem Erstellungszeitpunkt, Akteur und Löschdatum */
  public void insertPlannedStatus(
      PlannedStatus period, Long staffId, Long deletionDateId, LocalDateTime now) {
    jdbc.update(
        """
        INSERT INTO planned_attendance_status
            (student_id, attendance_date, starts_at, ends_at, status, changed_by_staff_id,
             deletion_date_id, created_at)
        VALUES (?, ?, ?, ?, ?, ?, ?, ?)
        """,
        period.studentId(),
        period.date(),
        period.start(),
        period.end(),
        period.status().name(),
        staffId,
        deletionDateId,
        now);
  }

  private PlannedStatus plannedStatus(ResultSet row, int index) throws SQLException {
    return new PlannedStatus(
        row.getLong("student_id"),
        row.getObject("attendance_date", LocalDate.class),
        row.getObject("starts_at", LocalDateTime.class),
        row.getObject("ends_at", LocalDateTime.class),
        AttendanceStatus.valueOf(row.getString("status")));
  }

  /** Enthält den ausgewählten Berliner Tag und den Zeitraum als UTC-Zeit */
  public record PlannedStatus(
      Long studentId,
      LocalDate date,
      LocalDateTime start,
      LocalDateTime end,
      AttendanceStatus status) {}

  /** Prüft einen bereits verarbeiteten Buchungsauftrag der Tagesanwesenheit */
  public Optional<Integer> findManualBooking(Long attendanceId, UUID requestId) {
    return jdbc.query(
        "SELECT unexcused_minutes_delta FROM attendance_audit"
            + " WHERE attendance_id = ? AND request_id = ? AND event_type = 'MANUAL_ABSENCE_MINUTES' FOR UPDATE",
        rows -> rows.next() ? Optional.of(rows.getInt(1)) : Optional.empty(),
        attendanceId,
        requestId.toString());
  }

  /** Speichert die berechneten Fehlminutenkonten und den Tagesstatus */
  public void updateTotals(
      Account account, Long attendanceId, AttendanceStatus status, LocalDateTime now) {
    jdbc.update(
        "UPDATE student SET unexcused_minutes_account = ?, excused_minutes_account = ? WHERE id = ?",
        account.unexcused(),
        account.excused(),
        account.id());
    jdbc.update(
        "UPDATE attendance SET status = ?, changed_at = ? WHERE id = ?",
        status.name(),
        now,
        attendanceId);
  }

  /** Übernimmt die Änderungen der Tageszählung getrennt vom unveränderten Minutenkonto */
  public void updateFullDay(Long studentId, Long attendanceId, FullDay previous, FullDay current) {
    jdbc.update(
        """
        UPDATE student
        SET unexcused_days_account = unexcused_days_account + ?,
            excused_days_account = excused_days_account + ?,
            full_unexcused_minutes_account = full_unexcused_minutes_account + ?,
            full_excused_minutes_account = full_excused_minutes_account + ?
        WHERE id = ?
        """,
        current.unexcusedDays() - previous.unexcusedDays(),
        current.excusedDays() - previous.excusedDays(),
        current.unexcusedMinutes() - previous.unexcusedMinutes(),
        current.excusedMinutes() - previous.excusedMinutes(),
        studentId);
    jdbc.update(
        """
        UPDATE attendance
        SET full_absence = ?, full_unexcused_minutes = ?, full_excused_minutes = ?, changed_at = changed_at
        WHERE id = ?
        """,
        current.status() == null ? null : current.status().name(),
        current.unexcusedMinutes(),
        current.excusedMinutes(),
        attendanceId);
  }

  /** Fügt ein unveränderliches Änderungsprotokoll ein */
  public void insertAudit(
      Long studentId,
      Long attendanceId,
      Audit audit,
      Long staffId,
      Integer terminalId,
      LocalDateTime now,
      UUID requestId,
      String note) {
    jdbc.update(
        "INSERT INTO attendance_audit (student_id, attendance_id, deletion_date_id, event_type,"
            + " changed_by_staff_id, terminal_id, old_status, new_status, occurred_at,"
            + " excusal_ends_at, excusal_status, excusal_reason,"
            + " unexcused_minutes_delta, excused_minutes_delta, created_at, request_id, note)"
            + " VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
        studentId,
        attendanceId,
        audit.deletionDateId(),
        audit.type().name(),
        staffId,
        terminalId,
        audit.oldStatus() == null ? null : audit.oldStatus().name(),
        audit.status() == null ? null : audit.status().name(),
        audit.occurredAt(),
        audit.excusalEndsAt(),
        audit.excusalStatus() == null ? null : audit.excusalStatus().name(),
        audit.excusalReason(),
        audit.unexcusedDelta(),
        audit.excusedDelta(),
        now,
        requestId == null ? null : requestId.toString(),
        note);
  }

  /**
   * Liest die händischen Fehlminutenbuchungen und ihre Rücknahmen (negative Minuten) eines Schülers
   * je Tag in der Reihenfolge ihrer Erfassung
   */
  public Map<LocalDate, List<ManualAbsenceEntry>> findManualEntries(
      Long studentId, LocalDate from, LocalDate through, LocalDate today) {
    return jdbc.query(
        """
        SELECT a.attendance_date, h.unexcused_minutes_delta, h.note
        FROM attendance_audit h
        JOIN attendance a ON a.id = h.attendance_id AND a.student_id = h.student_id
        JOIN deletion_date d ON d.id = h.deletion_date_id
        WHERE h.student_id = ? AND a.attendance_date BETWEEN ? AND ? AND d.delete_after > ?
          AND h.event_type = 'MANUAL_ABSENCE_MINUTES'
        ORDER BY h.id
        """,
        rows -> {
          Map<LocalDate, List<ManualAbsenceEntry>> days = new HashMap<>();
          while (rows.next()) {
            days.computeIfAbsent(
                    rows.getObject("attendance_date", LocalDate.class), date -> new ArrayList<>())
                .add(
                    new ManualAbsenceEntry(
                        rows.getInt("unexcused_minutes_delta"), rows.getString("note")));
          }
          return days;
        },
        studentId,
        from,
        through,
        today);
  }

  /** Liefert die Schüler der Klasse, deren händische Fehlminuten des Tages in Summe positiv sind */
  public List<ManualAbsence> findManualAbsences(Long classId, LocalDate date, LocalDate today) {
    return jdbc.query(
        """
        SELECT s.id, s.first_name, s.last_name, SUM(h.unexcused_minutes_delta) AS minutes
        FROM attendance_audit h
        JOIN attendance a ON a.id = h.attendance_id AND a.student_id = h.student_id
        JOIN student s ON s.id = a.student_id
        JOIN deletion_date d ON d.id = h.deletion_date_id
        WHERE s.school_class_id = ? AND a.attendance_date = ? AND d.delete_after > ?
          AND h.event_type = 'MANUAL_ABSENCE_MINUTES'
        GROUP BY s.id, s.first_name, s.last_name
        HAVING SUM(h.unexcused_minutes_delta) > 0
        ORDER BY s.last_name, s.first_name, s.id
        """,
        (row, index) ->
            new ManualAbsence(
                row.getLong("id"),
                row.getString("first_name"),
                row.getString("last_name"),
                date,
                row.getLong("minutes")),
        classId,
        date,
        today);
  }

  /** Enthält einen Schüler mit seinen wirksamen händischen Fehlminuten eines Tages */
  public record ManualAbsence(
      Long studentId, String firstName, String lastName, LocalDate date, long minutes) {}

  /**
   * Enthält eine händische Fehlminutenbuchung mit ihrem Vermerk. Negative Minuten nehmen die
   * bisherigen Buchungen des Tages zurück; Altbestand hat keinen Vermerk
   */
  public record ManualAbsenceEntry(long minutes, String note) {}

  /** Liest Schüler-ID, Fehlminutenkonten und Erstellungszeitpunkt aus dem SQL-Abfrageergebnis */
  private Account account(ResultSet row, int index) throws SQLException {
    return new Account(
        row.getLong("id"),
        row.getInt("unexcused_minutes_account"),
        row.getInt("excused_minutes_account"),
        row.getObject("created_at", LocalDateTime.class));
  }

  /**
   * Setzt beide Fehlminutenkonten auf null und protokolliert die abgezogenen Minuten. Auch bei
   * bereits leeren Konten entsteht ein ACCOUNT_RESET-Protokoll ohne Tagesanwesenheit
   */
  public void reset(Account account, Long actorId, Long deletionDateId, LocalDateTime now) {
    jdbc.update(
        "INSERT INTO attendance_audit (student_id, deletion_date_id, event_type, changed_by_staff_id,"
            + " occurred_at, unexcused_minutes_delta, excused_minutes_delta)"
            + " VALUES (?, ?, 'ACCOUNT_RESET', ?, ?, ?, ?)",
        account.id(),
        deletionDateId,
        actorId,
        now,
        -account.unexcused(),
        -account.excused());
    jdbc.update(
        "UPDATE student SET unexcused_minutes_account = 0, excused_minutes_account = 0,"
            + " unexcused_days_account = 0, excused_days_account = 0,"
            + " full_unexcused_minutes_account = 0, full_excused_minutes_account = 0 WHERE id = ?",
        account.id());
  }

  /**
   * Enthält Schüler-ID, beide Fehlminutenkonten und den Erstellungszeitpunkt des Schülerdatensatzes
   */
  public record Account(Long id, int unexcused, int excused, LocalDateTime createdAt) {}

  /** Enthält einen zugeordneten Blockzeitraum mit seiner Blockplan-ID */
  public record Period(Long planId, LocalDate startsOn, LocalDate endsOn) {}

  /**
   * Enthält Wochentag, Beginn, Ende und Raum einer geplanten Unterrichtszeit sowie optional Fach
   * und Lehrkraft
   */
  public record Slot(
      DayOfWeek weekday,
      LocalTime startsAt,
      LocalTime endsAt,
      long roomId,
      LocalDate validFrom,
      LocalDate validUntil,
      String subject,
      Long teacherId) {
    /** Prüft Wochentag und Gültigkeit dieser Fassung für einen Kalendertag */
    public boolean occursOn(LocalDate date) {
      return weekday == date.getDayOfWeek()
          && (validFrom == null || !date.isBefore(validFrom))
          && (validUntil == null || date.isBefore(validUntil));
    }
  }

  /** Enthält ID, Datum und aktuellen Status einer Tagesanwesenheit */
  public record DayAttendance(Long id, LocalDate date, AttendanceStatus status, FullDay fullDay) {}

  /** Ein ganzer Fehltag und die Minuten, die bereits in seiner Tageszählung enthalten sind */
  public record FullDay(AttendanceStatus status, int unexcusedMinutes, int excusedMinutes) {
    public static final FullDay NONE = new FullDay(null, 0, 0);

    public FullDay includingManualMinutes(long minutes) {
      return status == null || minutes == 0
          ? this
          : new FullDay(status, Math.toIntExact(unexcusedMinutes + minutes), excusedMinutes);
    }

    public int unexcusedDays() {
      return status == AttendanceStatus.ABWESEND ? 1 : 0;
    }

    public int excusedDays() {
      return status == AttendanceStatus.ENTSCHULDIGT ? 1 : 0;
    }
  }

  /**
   * Enthält ein Änderungsprotokoll mit UTC-Ereigniszeit, optionalem Statuswechsel und
   * Minutenänderungen. Positive Minutenwerte erhöhen das jeweilige Fehlminutenkonto, negative
   * verringern es
   */
  public record Audit(
      Long id,
      Long attendanceId,
      Long deletionDateId,
      AuditEventType type,
      LocalDateTime occurredAt,
      LocalDateTime excusalEndsAt,
      AttendanceStatus excusalStatus,
      String excusalReason,
      AttendanceStatus status,
      int unexcusedDelta,
      int excusedDelta,
      AttendanceStatus oldStatus) {
    public Audit(
        Long id,
        Long attendanceId,
        Long deletionDateId,
        AuditEventType type,
        LocalDateTime occurredAt,
        AttendanceStatus status,
        int unexcusedDelta,
        int excusedDelta,
        AttendanceStatus oldStatus) {
      this(
          id,
          attendanceId,
          deletionDateId,
          type,
          occurredAt,
          null,
          null,
          null,
          status,
          unexcusedDelta,
          excusedDelta,
          oldStatus);
    }

    /**
     * Blendet Entschuldigungen aus, die ein späteres Rücknahmeprotokoll desselben Tages aufhebt.
     * Sie behalten ihre Minutendeltas, damit die gebuchten Summen stimmen. Die Rücknahmen eines
     * Tages wirken nacheinander, jede nur auf die Protokolle vor ihr, wie beim Buchen berechnet
     */
    static List<Audit> withoutRevokedExcusals(List<Audit> audits) {
      var revoked = new HashSet<Long>();
      var days =
          audits.stream()
              .filter(audit -> audit.attendanceId() != null)
              .collect(Collectors.groupingBy(Audit::attendanceId));
      for (var day : days.values()) {
        var revocations =
            day.stream()
                .filter(audit -> audit.type() == AuditEventType.EXCUSAL_REVOCATION)
                .map(Audit::id)
                .sorted()
                .toList();
        for (var revocation : revocations) {
          revoked.addAll(revokedIds(day, revocation, revoked));
        }
      }
      return revoked.isEmpty() ? audits : revoke(audits, revoked);
    }

    /** Blendet alle Entschuldigungen der bereits geladenen Protokolle eines Tages aus */
    public static List<Audit> withoutExcusals(List<Audit> dayAudits) {
      return revoke(dayAudits, revokedIds(dayAudits, Long.MAX_VALUE, Set.of()));
    }

    /** Ersetzt die zurückgenommenen Protokolle durch ihre ausgeblendete Fassung */
    private static List<Audit> revoke(List<Audit> audits, Set<Long> revoked) {
      return audits.stream()
          .map(audit -> revoked.contains(audit.id()) ? audit.revoked() : audit)
          .toList();
    }

    /**
     * Liefert die IDs der Tagesprotokolle vor der Rücknahme, die eine Entschuldigung setzen oder
     * nach ihrem Wegfall nichts mehr ändern, etwa das Rücksetzen am Ende eines entschuldigten
     * Zeitraums. Bereits zurückgenommene Protokolle zählen nicht mit. Eine bewusste Korrektur wie
     * ENTSCHULDIGT zu ANWESEND bleibt bestehen
     */
    private static Set<Long> revokedIds(
        List<Audit> dayAudits, long revocation, Set<Long> alreadyRevoked) {
      var revoked = new HashSet<Long>();
      var status = AttendanceStatus.ABWESEND;
      var events =
          dayAudits.stream()
              .filter(
                  audit ->
                      audit.id() < revocation
                          && !alreadyRevoked.contains(audit.id())
                          && (audit.status() != null || audit.excusalEndsAt() != null))
              .sorted(Comparator.comparing(Audit::occurredAt).thenComparing(Audit::id))
              .toList();
      for (var audit : events) {
        boolean restoresExcusal =
            audit.oldStatus() != null && audit.oldStatus().excused() && audit.status() == status;
        if (audit.excusal() || restoresExcusal) {
          revoked.add(audit.id());
        } else if (audit.status() != null) {
          status = audit.status();
        }
      }
      return revoked;
    }

    /** Prüft, ob das Protokoll per Statuswechsel oder befristet entschuldigt */
    public boolean excusal() {
      return excusalEndsAt != null
          || (type == AuditEventType.STATUS_CHANGE && status != null && status.excused());
    }

    /**
     * Behält von einer zurückgenommenen Entschuldigung nur die gebuchten Minutendeltas. Status und
     * Vorstatus entfallen gemeinsam, da ein Statuswechsel immer beide setzt
     */
    private Audit revoked() {
      return new Audit(
          id, attendanceId, deletionDateId, type, occurredAt, null, unexcusedDelta, excusedDelta,
          null);
    }
  }
}
