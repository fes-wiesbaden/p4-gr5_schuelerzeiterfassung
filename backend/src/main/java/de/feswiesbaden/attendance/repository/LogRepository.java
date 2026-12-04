package de.feswiesbaden.attendance.repository;

import static de.feswiesbaden.attendance.config.TimeConfig.utc;

import de.feswiesbaden.attendance.enums.AuditEventType;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Liest Rohscans und Änderungsprotokoll gefiltert, sortiert und seitenweise */
@Repository
public class LogRepository {
  /** Erlaubte Sortierschlüssel, damit kein Anfragewert ins SQL gelangt */
  private static final Map<String, String> RAW_SCAN_SORT =
      Map.of(
          "scannedAt", "r.scanned_at",
          "student", "student_name",
          "classCode", "c.class_code");

  private static final Map<String, String> AUDIT_SORT =
      Map.of(
          "occurredAt",
          "a.occurred_at",
          "recordedAt",
          "a.created_at",
          // Alphabetisch nach den Anzeigenamen der Logs-Ansicht
          "eventType",
          """
              FIELD(a.event_type, 'EXCUSAL_PERIOD_END', 'ACCOUNT_RESET', 'MANUAL_ABSENCE_MINUTES',
                    'EXCUSAL_REVOCATION', 'SCAN', 'STATUS_CHANGE', 'DAILY_CLOSE',
                    'LESSON_CANCELLATION', 'TIMED_EXCUSAL')
              """,
          "student",
          "student_name",
          "actor",
          "actor");

  // "Nachname, Vorname Nachname" findet beide Schreibweisen mit einem einzigen LIKE
  private static final String STUDENT_SEARCH =
      "CONCAT(s.last_name, ', ', s.first_name, ' ', s.last_name)";

  /**
   * Sucht den Text unverändert und zusätzlich umgeschrieben wie in folded(): ß als ss, ae, oe und
   * ue als a, o und u. Die Sortierfolge der Datenbank setzt ä, ö und ü mit a, o und u gleich. So
   * findet wie in der Schülerliste „krueger“ „Krüger“ und „voss“ „Voß“, und „er“ findet weiter
   * „Bauer“
   */
  private static final String SEARCH =
      """
      (? IS NULL OR %1$s LIKE ?
       OR REPLACE(REPLACE(REPLACE(REPLACE(LOWER(%1$s), 'ß', 'ss'), 'ae', 'a'), 'oe', 'o'), 'ue', 'u')
          LIKE ?)
      """;

  private static final String ACTOR =
      """
      COALESCE(CONCAT(st.last_name, ', ', st.first_name, ' (', st.username, ')'),
               CONCAT('Terminal ', a.terminal_id, ' (Raum ', rm.room_number, ')'), 'System')
      """;

  private static final String RAW_SCAN_FROM =
      """
       FROM raw_scan r
       LEFT JOIN student s ON s.rfid_uid = r.rfid_uid
       LEFT JOIN school_class c ON c.id = s.school_class_id
       WHERE r.scanned_at >= ? AND r.scanned_at < ?
         AND %s
         AND %s
      """
          .formatted(
              SEARCH.formatted("CONCAT_WS(' | ', " + STUDENT_SEARCH + ", c.class_code)"),
              SchoolClassRepository.CLASS_ACCESS);

  private static final String AUDIT_FROM =
      """
       FROM attendance_audit a
       JOIN student s ON s.id = a.student_id
       JOIN school_class c ON c.id = s.school_class_id
       LEFT JOIN staff st ON st.id = a.changed_by_staff_id
       LEFT JOIN terminal t ON t.terminal_id = a.terminal_id
       LEFT JOIN room rm ON rm.id = t.room_id
       WHERE a.occurred_at >= ? AND a.occurred_at < ?
         AND (? IS NULL OR a.event_type = ?)
         AND %s
      """
          .formatted(
              SEARCH.formatted(
                  "CONCAT_WS(' | ', "
                      + STUDENT_SEARCH
                      + ", c.class_code, "
                      + ACTOR
                      + ", CONCAT(st.first_name, ' ', st.last_name))"));

  private final JdbcTemplate jdbc;

  public LogRepository(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  /** Liefert Rohscans zugänglicher Klassen und für Administratoren auch unzugeordnete Scans */
  public Page<RawScanEntry> findRawScans(LogQuery query, Long staffId, boolean administrator) {
    var like = like(query.search());
    // Arrays.asList statt List.of, weil ein fehlender Suchbegriff als null gebunden wird
    var params =
        Arrays.<Object>asList(
            utc(query.from()),
            utc(query.to()),
            like,
            like,
            folded(like),
            administrator,
            staffId,
            staffId);
    var items =
        jdbc.query(
            "SELECT r.scan_id, r.scanned_at, c.class_code,"
                + " CONCAT(s.last_name, ', ', s.first_name) AS student_name"
                + RAW_SCAN_FROM
                + order(RAW_SCAN_SORT, query, "r.scan_id"),
            statement -> setParams(statement, params, query.size(), query.offset()),
            (row, index) ->
                new RawScanEntry(
                    row.getString("scan_id"),
                    instant(row.getObject("scanned_at", LocalDateTime.class)),
                    row.getString("student_name"),
                    row.getString("class_code")));
    return new Page<>(items, count(RAW_SCAN_FROM, params));
  }

  /** Liefert Protokolleinträge im Zeitraum, optional auf einen Ereignistyp beschränkt */
  public Page<AuditEntry> findAudits(LogQuery query, AuditEventType eventType) {
    var type = eventType == null ? null : eventType.name();
    var like = like(query.search());
    var params =
        Arrays.<Object>asList(
            utc(query.from()), utc(query.to()), type, type, like, like, folded(like));
    var items =
        jdbc.query(
            """
            SELECT a.id, a.occurred_at, a.created_at, a.event_type, a.old_status, a.new_status,
                   a.unexcused_minutes_delta, a.excused_minutes_delta, c.class_code,
                   CONCAT(s.last_name, ', ', s.first_name) AS student_name,
            """
                + ACTOR
                + " AS actor"
                + AUDIT_FROM
                + order(AUDIT_SORT, query, "a.id"),
            statement -> setParams(statement, params, query.size(), query.offset()),
            (row, index) ->
                new AuditEntry(
                    row.getLong("id"),
                    instant(row.getObject("occurred_at", LocalDateTime.class)),
                    instant(row.getObject("created_at", LocalDateTime.class)),
                    row.getString("event_type"),
                    row.getString("student_name"),
                    row.getString("class_code"),
                    row.getString("actor"),
                    row.getString("old_status"),
                    row.getString("new_status"),
                    row.getInt("unexcused_minutes_delta"),
                    row.getInt("excused_minutes_delta")));
    return new Page<>(items, count(AUDIT_FROM, params));
  }

  private long count(String from, List<Object> params) {
    return jdbc.query(
        "SELECT COUNT(*)" + from,
        statement -> setParams(statement, params),
        rs -> {
          rs.next();
          return rs.getLong(1);
        });
  }

  /**
   * Bindet die Filterwerte und bei Seitenabfragen danach LIMIT und OFFSET. Die Werte werden direkt
   * gebunden, damit ein Suchbegriff wie eine Kartenkennung nicht im JDBC-Trace erscheint
   */
  private static void setParams(PreparedStatement statement, List<Object> params, Object... paging)
      throws SQLException {
    int index = 1;
    for (Object value : params) {
      statement.setObject(index++, value);
    }
    for (Object value : paging) {
      statement.setObject(index++, value);
    }
  }

  /** Die Spalte stammt aus der Whitelist, der Controller lässt nur deren Schlüssel zu */
  private static String order(Map<String, String> allowed, LogQuery query, String tieBreaker) {
    var column = allowed.get(query.sort());
    var direction = query.ascending() ? " ASC" : " DESC";
    return " ORDER BY " + column + direction + ", " + tieBreaker + direction + " LIMIT ? OFFSET ?";
  }

  /** Bildet das LIKE-Muster aus dem Suchbegriff, ohne Suchbegriff null */
  private static String like(String search) {
    if (search == null || search.isBlank()) {
      return null;
    }
    var escaped = search.strip().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    return "%" + escaped + "%";
  }

  /** Schreibt im Muster wie SEARCH ß als ss und ae, oe und ue als a, o und u */
  private static String folded(String like) {
    if (like == null) {
      return null;
    }
    return like.toLowerCase(Locale.ROOT)
        .replace("ß", "ss")
        .replace("ae", "a")
        .replace("oe", "o")
        .replace("ue", "u");
  }

  private static Instant instant(LocalDateTime at) {
    return at.toInstant(ZoneOffset.UTC);
  }

  /** Filter-, Sortier- und Seitenangaben einer Logabfrage */
  public record LogQuery(
      Instant from, Instant to, String search, String sort, boolean ascending, int page, int size) {
    /** Der Suchbegriff kann personenbezogen sein und bleibt aus technischen Logs heraus */
    @Override
    public String toString() {
      return "LogQuery[sort=" + sort + ", page=" + page + "]";
    }

    long offset() {
      return (long) page * size;
    }
  }

  /** Rohscan mit dem Schüler, dem die Karte aktuell zugeordnet ist */
  public record RawScanEntry(String scanId, Instant scannedAt, String student, String classCode) {
    /** Hält Schülerdaten aus der Textdarstellung für technische Logs heraus */
    @Override
    public String toString() {
      return "RawScanEntry[scanId=" + scanId + "]";
    }
  }

  /**
   * Protokolleintrag mit auslösender Lehrkraft, auslösendem Terminal oder System. occurredAt ist
   * der Zeitpunkt, ab dem die Änderung wirkt, recordedAt der Zeitpunkt der Buchung
   */
  public record AuditEntry(
      Long id,
      Instant occurredAt,
      Instant recordedAt,
      String eventType,
      String student,
      String classCode,
      String actor,
      String oldStatus,
      String newStatus,
      int unexcusedMinutesDelta,
      int excusedMinutesDelta) {
    /** Hält Schüler- und Mitarbeiterdaten aus der Textdarstellung für technische Logs heraus */
    @Override
    public String toString() {
      return "AuditEntry[id=" + id + "]";
    }
  }

  /** Eine Seite der Ergebnisse und die Gesamtzahl aller Treffer */
  public record Page<T>(List<T> items, long total) {}
}
