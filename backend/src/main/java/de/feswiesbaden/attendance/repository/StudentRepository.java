package de.feswiesbaden.attendance.repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.SimpleJdbcInsert;
import org.springframework.stereotype.Repository;

/**
 * Liest und ändert Schülerdaten. Bindet Kartenkennungen direkt, damit Spring sie nicht im
 * JDBC-Trace ausgibt
 */
@Repository
public class StudentRepository {
  private static final String SELECT_STUDENTS =
      "SELECT id, first_name, last_name, birth_date, school_class_id,"
          + " unexcused_minutes_account, excused_minutes_account,"
          + " unexcused_days_account, excused_days_account,"
          + " unexcused_minutes_account - full_unexcused_minutes_account AS unexcused_partial,"
          + " excused_minutes_account - full_excused_minutes_account AS excused_partial,"
          + " (unexcused_minutes_account - full_unexcused_minutes_account) DIV 45 AS unexcused_hours,"
          + " (excused_minutes_account - full_excused_minutes_account) DIV 45 AS excused_hours FROM student";

  private final JdbcTemplate jdbc;

  public StudentRepository(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  /** Liefert die Schüler einer Klasse ohne Kartenkennungen nach Nachname und Vorname sortiert */
  public List<StudentView> findByClassId(Long classId) {
    return jdbc.query(
        SELECT_STUDENTS + " WHERE school_class_id = ? ORDER BY last_name, first_name, id",
        this::studentView,
        classId);
  }

  /** Liefert sämtliche Schüler der für den Mitarbeiter sichtbaren Klassen */
  public List<StudentView> findAccessible(Long staffId, boolean administrator) {
    return jdbc.query(
        SELECT_STUDENTS
            + " WHERE school_class_id IN (SELECT c.id FROM school_class c WHERE "
            + SchoolClassRepository.CLASS_ACCESS
            + ") ORDER BY last_name, first_name, id",
        this::studentView,
        administrator,
        staffId,
        staffId);
  }

  /** Liefert die Schüler-ID zur RFID-Kennung */
  public Optional<Long> findIdByRfidUid(String rfidUid) {
    return jdbc.query(
        "SELECT id FROM student WHERE rfid_uid = ?",
        statement -> statement.setString(1, rfidUid),
        rs -> rs.next() ? Optional.of(rs.getLong("id")) : Optional.empty());
  }

  /**
   * Liefert die Zuordnungen vorhandener Karten mit Schülername und Klassenkürzel. Die Verwaltung
   * sieht alle Klassen, eine Lehrkraft nur die Klassen, die sie als Klassenleitung oder über eine
   * Lehrzuordnung sehen darf
   */
  public List<RfidAssignment> findRfidAssignments(boolean administrator, Long staffId) {
    return jdbc.query(
        "SELECT s.id, CONCAT(s.last_name, ', ', s.first_name) AS student_name,"
            + " c.class_code, s.rfid_uid"
            + " FROM student s JOIN school_class c ON c.id = s.school_class_id"
            + " WHERE s.rfid_uid IS NOT NULL AND "
            + SchoolClassRepository.CLASS_ACCESS
            + " ORDER BY c.class_code, s.last_name, s.first_name, s.id",
        (row, index) ->
            new RfidAssignment(
                row.getLong("id"),
                row.getString("student_name"),
                row.getString("class_code"),
                row.getString("rfid_uid")),
        administrator,
        staffId,
        staffId);
  }

  /** Liest Namen und Anlagezeitpunkt der Schüler für die Anwesenheitsliste */
  public List<AttendanceStudent> findAttendanceStudents(Long classId) {
    return jdbc.query(
        "SELECT id, first_name, last_name, birth_date, created_at FROM student WHERE school_class_id = ?"
            + " ORDER BY last_name, first_name, id",
        (row, index) ->
            new AttendanceStudent(
                row.getLong("id"),
                row.getString("first_name"),
                row.getString("last_name"),
                row.getObject("birth_date", LocalDate.class),
                row.getObject("created_at", LocalDateTime.class)),
        classId);
  }

  /** Liefert den Anlagezeitpunkt für die Abgrenzung der Anwesenheitshistorie */
  public Optional<LocalDateTime> findCreatedAt(Long studentId, Long classId) {
    return jdbc.query(
        "SELECT created_at FROM student WHERE id = ? AND school_class_id = ?",
        rows ->
            rows.next() ? Optional.of(rows.getObject(1, LocalDateTime.class)) : Optional.empty(),
        studentId,
        classId);
  }

  /** Lädt die Daten eines vorhandenen Schülers ohne Kartenkennung */
  public StudentView findById(Long studentId) {
    return jdbc.query(SELECT_STUDENTS + " WHERE id = ?", this::studentView, studentId).getFirst();
  }

  /** Liefert die Klassen-ID des Schülers. Bei lock=true wird sein Datensatz zusätzlich gesperrt */
  public Optional<Long> findClassId(Long studentId, boolean lock) {
    return jdbc
        .queryForList(
            "SELECT school_class_id FROM student WHERE id = ?" + (lock ? " FOR UPDATE" : ""),
            Long.class,
            studentId)
        .stream()
        .findFirst();
  }

  /**
   * Legt einen Schüler in der angegebenen Klasse an und liefert dessen erzeugte ID. Die
   * Fehlminutenkonten beginnen über die Vorgabe der Datenbank bei 0
   */
  public Long insert(Long classId, String firstName, String lastName, LocalDate birthDate) {
    return new SimpleJdbcInsert(jdbc)
        .withTableName("student")
        .usingColumns("school_class_id", "first_name", "last_name", "birth_date")
        .usingGeneratedKeyColumns("id")
        .executeAndReturnKey(
            Map.of(
                "school_class_id", classId,
                "first_name", firstName,
                "last_name", lastName,
                "birth_date", birthDate))
        .longValue();
  }

  /** Ändert Namen und Geburtsdatum des Schülers */
  public void update(Long studentId, String firstName, String lastName, LocalDate birthDate) {
    jdbc.update(
        "UPDATE student SET first_name = ?, last_name = ?, birth_date = ? WHERE id = ?",
        firstName,
        lastName,
        birthDate,
        studentId);
  }

  /** Löscht den Schüler, sofern keine Datenbankverweise die Löschung verhindern */
  public void delete(Long studentId) {
    jdbc.update("DELETE FROM student WHERE id = ?", studentId);
  }

  /** Setzt oder entfernt die Kartenkennung und liefert die Zahl betroffener Zeilen */
  public int updateUid(Long studentId, String uid) {
    return jdbc.update(
        "UPDATE student SET rfid_uid = ? WHERE id = ?",
        statement -> {
          statement.setString(1, uid);
          statement.setObject(2, studentId);
        });
  }

  /** Liest Stammdaten, Klassen-ID und beide Fehlminutenkonten aus dem SQL-Abfrageergebnis */
  private StudentView studentView(ResultSet row, int index) throws SQLException {
    return new StudentView(
        row.getLong("id"),
        row.getString("first_name"),
        row.getString("last_name"),
        row.getDate("birth_date").toLocalDate(),
        row.getLong("school_class_id"),
        row.getInt("unexcused_minutes_account"),
        row.getInt("excused_minutes_account"),
        row.getInt("unexcused_days_account"),
        row.getInt("excused_days_account"),
        row.getInt("unexcused_hours"),
        row.getInt("excused_hours"),
        row.getInt("unexcused_partial"),
        row.getInt("excused_partial"));
  }

  /** Enthält sichtbare Schülerstammdaten, Klasse, Minutenkonten und Zeugniswerte */
  public record StudentView(
      Long id,
      String firstName,
      String lastName,
      LocalDate birthDate,
      Long classId,
      int unexcusedMinutes,
      int excusedMinutes,
      int unexcusedDays,
      int excusedDays,
      int unexcusedHours,
      int excusedHours,
      int unexcusedPartialMinutes,
      int excusedPartialMinutes) {}

  /** Enthält die Schülerdaten für die Zuordnung zur Tagesanwesenheit */
  public record AttendanceStudent(
      Long id, String firstName, String lastName, LocalDate birthDate, LocalDateTime createdAt) {}

  /** Enthält die sichtbaren Felder der Kartenzuordnung für Lehrkräfte */
  public record RfidAssignment(
      Long studentId, String studentName, String classCode, String rfidUid) {
    /** Hält Schülerdaten und UID aus der Textdarstellung für technische Logs heraus */
    @Override
    public String toString() {
      return "RfidAssignment";
    }
  }
}
