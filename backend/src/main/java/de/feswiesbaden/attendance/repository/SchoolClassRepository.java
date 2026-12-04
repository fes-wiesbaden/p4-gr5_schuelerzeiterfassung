package de.feswiesbaden.attendance.repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;

/**
 * Liest Klassenzuordnungen und Planungsdaten und speichert Klassen und Planwechsel. Die Services
 * müssen die übergebenen Mitarbeiter-IDs und Administratorrechte zuvor ermitteln
 */
@Repository
public class SchoolClassRepository {
  static final String CLASS_ACCESS =
      """
      (? OR c.class_teacher_id = ? OR EXISTS
        (SELECT 1 FROM teacher_class tc WHERE tc.school_class_id = c.id AND tc.staff_id = ?))
      """;

  private final JdbcTemplate jdbc;

  public SchoolClassRepository(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  /**
   * Liefert eigene und zugeordnete Klassen des Mitarbeiters nach Klassenkürzel sortiert. Bei
   * administrator=true werden alle Klassen zurückgegeben
   */
  public List<ClassData> findAccessible(Long staffId, boolean administrator) {
    return jdbc.query(
        "SELECT c.id, c.class_code, c.class_teacher_id, c.block_plan_id, c.timetable_id"
            + " FROM school_class c WHERE "
            + CLASS_ACCESS
            + " ORDER BY c.class_code, c.id",
        (row, index) ->
            new ClassData(
                row.getLong("id"),
                row.getString("class_code"),
                row.getLong("class_teacher_id"),
                row.getLong("block_plan_id"),
                row.getLong("timetable_id")),
        administrator,
        staffId,
        staffId);
  }

  /**
   * Prüft, ob die Klasse existiert und über Administratorstatus, Klassenleitung oder Lehrzuordnung
   * zugänglich ist
   */
  public boolean isAccessible(Long classId, Long staffId, boolean administrator) {
    return !jdbc.queryForList(
            "SELECT c.id FROM school_class c WHERE c.id = ? AND " + CLASS_ACCESS,
            Long.class,
            classId,
            administrator,
            staffId,
            staffId)
        .isEmpty();
  }

  /**
   * Sperrt den Klassendatensatz und liefert die ID der Klassenlehrkraft, falls die Klasse existiert
   */
  public Optional<Long> lockClassTeacher(Long classId) {
    return jdbc
        .queryForList(
            "SELECT class_teacher_id FROM school_class WHERE id = ? FOR UPDATE",
            Long.class,
            classId)
        .stream()
        .findFirst();
  }

  /** Prüft, ob der Mitarbeiter als Lehrkraft gespeichert ist */
  public boolean hasTeacher(Long staffId) {
    return !jdbc.queryForList(
            "SELECT id FROM staff WHERE id = ? AND role = 'LEHRKRAFT'", Long.class, staffId)
        .isEmpty();
  }

  /** Prüft, ob der Blockplan existiert */
  public boolean hasBlockPlan(Long planId) {
    return !jdbc.queryForList("SELECT id FROM block_plan WHERE id = ?", Long.class, planId)
        .isEmpty();
  }

  /** Prüft, ob der Stundenplan existiert */
  public boolean hasTimetable(Long timetableId) {
    return !jdbc.queryForList("SELECT id FROM timetable WHERE id = ?", Long.class, timetableId)
        .isEmpty();
  }

  /** Prüft, ob der Klasse noch Schüler angehören */
  public boolean hasStudents(Long classId) {
    return !jdbc.queryForList(
            "SELECT id FROM student WHERE school_class_id = ? LIMIT 1", Long.class, classId)
        .isEmpty();
  }

  /** Liefert Blockpläne und Stundenpläne nach Namen sortiert als Auswahl für neue Klassen */
  public ClassOptions options() {
    return new ClassOptions(
        jdbc.query("SELECT id, name FROM block_plan ORDER BY name", this::option),
        jdbc.query("SELECT id, name FROM timetable ORDER BY name", this::option));
  }

  private Option option(ResultSet row, int index) throws SQLException {
    return new Option(row.getLong("id"), row.getString("name"));
  }

  /** Speichert eine Klasse mit Lehrkraft und Plänen und liefert ihre erzeugte ID */
  public Long insert(String classCode, Long classTeacherId, Long blockPlanId, Long timetableId) {
    var key = new GeneratedKeyHolder();
    jdbc.update(
        connection -> {
          var insert =
              connection.prepareStatement(
                  "INSERT INTO school_class (class_code, class_teacher_id, block_plan_id, timetable_id)"
                      + " VALUES (?, ?, ?, ?)",
                  Statement.RETURN_GENERATED_KEYS);
          insert.setString(1, classCode);
          insert.setLong(2, classTeacherId);
          insert.setLong(3, blockPlanId);
          insert.setLong(4, timetableId);
          return insert;
        },
        key);
    return key.getKey().longValue();
  }

  /** Ändert Klassenkürzel und Klassenleitung */
  public void updateClass(Long classId, String classCode, Long classTeacherId) {
    jdbc.update(
        "UPDATE school_class SET class_code = ?, class_teacher_id = ? WHERE id = ?",
        classCode,
        classTeacherId,
        classId);
  }

  /** Löscht eine Klasse ohne Schüler samt Lehr- und Blockzuordnungen */
  public void deleteEmptyClass(Long classId) {
    jdbc.update("DELETE FROM teacher_class WHERE school_class_id = ?", classId);
    jdbc.update("DELETE FROM class_block_assignment WHERE school_class_id = ?", classId);
    jdbc.update("DELETE FROM school_class WHERE id = ?", classId);
  }

  /** Sperrt Klasse und aktuellen Blockplan und liefert deren Planungsdaten */
  public Optional<ClassPlan> lockPlan(Long classId) {
    return findPlan(classId, true);
  }

  /** Lädt den aktuellen Blockplan der Klasse und sperrt beide Datensätze auf Wunsch */
  public Optional<ClassPlan> findPlan(Long classId, boolean lock) {
    return jdbc
        .query(
            "SELECT c.id, c.block_plan_id, c.timetable_id, p.starts_on, p.ends_on FROM school_class c"
                + " JOIN block_plan p ON p.id = c.block_plan_id WHERE c.id = ?"
                + (lock ? " FOR UPDATE" : ""),
            (row, index) ->
                new ClassPlan(
                    row.getLong("id"),
                    row.getLong("block_plan_id"),
                    row.getLong("timetable_id"),
                    row.getDate("starts_on").toLocalDate(),
                    row.getDate("ends_on").toLocalDate()),
            classId)
        .stream()
        .findFirst();
  }

  /** Entfernt die bisherigen Blockzuordnungen und ersetzt den aktuellen Blockplan */
  public void replacePlan(Long classId, Long planId) {
    jdbc.update("DELETE FROM class_block_assignment WHERE school_class_id = ?", classId);
    jdbc.update("UPDATE school_class SET block_plan_id = ? WHERE id = ?", planId, classId);
  }

  /** Prüft auf Fehlminuten, Anwesenheiten oder Audits der Klassenschüler */
  public boolean hasAttendanceHistory(Long classId) {
    return !jdbc.queryForList(
            """
            SELECT s.id FROM student s
            WHERE s.school_class_id = ? AND (
              s.unexcused_minutes_account <> 0 OR s.excused_minutes_account <> 0
              OR EXISTS (SELECT 1 FROM attendance a WHERE a.student_id = s.id)
              OR EXISTS (SELECT 1 FROM attendance_audit a WHERE a.student_id = s.id)
            ) LIMIT 1
            """,
            Long.class,
            classId)
        .isEmpty();
  }

  /** Liefert die zugeordneten Blockzeiträume aller Klassen, die den Stundenplan verwenden */
  public List<ClassPeriod> findPeriodsByTimetable(Long timetableId) {
    return jdbc.query(
        """
        SELECT c.id, b.starts_on, b.ends_on FROM school_class c
        JOIN class_block_assignment cba ON cba.school_class_id = c.id
        JOIN block_assignment b ON b.id = cba.block_assignment_id
        WHERE c.timetable_id = ? AND b.block_plan_id = c.block_plan_id
        """,
        (row, index) ->
            new ClassPeriod(
                row.getLong("id"),
                row.getDate("starts_on").toLocalDate(),
                row.getDate("ends_on").toLocalDate()),
        timetableId);
  }

  /** Weist der Klasse einen anderen Stundenplan zu */
  public void updateTimetable(Long classId, Long timetableId) {
    jdbc.update("UPDATE school_class SET timetable_id = ? WHERE id = ?", timetableId, classId);
  }

  /** Ordnet der Klasse den Blockzeitraum zu */
  public void insertClassBlockAssignment(Long classId, Long blockAssignmentId) {
    jdbc.update(
        "INSERT INTO class_block_assignment (school_class_id, block_assignment_id) VALUES (?, ?)",
        classId,
        blockAssignmentId);
  }

  /** Enthält Klassenkennung, Klassenlehrkraft und aktuelle Planverweise */
  public record ClassData(
      Long id, String classCode, Long classTeacherId, Long blockPlanId, Long timetableId) {}

  /** Enthält Klassen-, Blockplan- und Stundenplan-ID sowie Beginn und Ende des Blockplans */
  public record ClassPlan(
      Long classId, Long planId, Long timetableId, LocalDate startsOn, LocalDate endsOn) {}

  /** Enthält eine Klasse und einen ihr zugeordneten Blockzeitraum */
  public record ClassPeriod(Long classId, LocalDate startsOn, LocalDate endsOn) {

    /** Prüft, ob sich der Blockzeitraum mit dem angegebenen Zeitraum überschneidet */
    public boolean overlaps(LocalDate start, LocalDate end) {
      return !startsOn.isAfter(end) && !endsOn.isBefore(start);
    }
  }

  /** Enthält die wählbaren Blockpläne und Stundenpläne für eine neue Klasse */
  public record ClassOptions(List<Option> blockPlans, List<Option> timetables) {}

  /** Enthält ID und Namen eines wählbaren Plans */
  public record Option(Long id, String name) {}
}
