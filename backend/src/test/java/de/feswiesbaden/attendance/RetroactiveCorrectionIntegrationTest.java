package de.feswiesbaden.attendance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.jdbc.Sql;

/**
 * Prüft rückwirkende Statuskorrekturen der Lehrkraft am Folgetag über HTTP (Issue #45): Ablehnung
 * fremder Klassen ohne Nebenwirkungen, vollständiges Protokoll und Sperre nach dem Kontenreset.
 * Korrekturen am selben Tag prüft AttendanceAccountingIntegrationTest, die Anmeldepflicht aller
 * API-Pfade LoginSessionIntegrationTest
 */
@Sql("/fixtures/attendance.sql")
class RetroactiveCorrectionIntegrationTest extends IntegrationTestBase {
  private static final String CLASS_DAY = "/api/classes/1/attendance?date=2026-09-14";

  private static final String TARGET_STUDENT = "$[?(@.studentId == 1)]";

  private static final String CORRECTION =
      "/api/students/1/attendance/2026-09-14/status-corrections";

  private static final String EXCUSE =
      """
      {"status":"ENTSCHULDIGT","occurredAt":"2026-09-14T05:45:00Z"}
      """;

  private static final String PRESENT =
      """
      {"status":"ANWESEND","occurredAt":"2026-09-14T05:45:00Z"}
      """;

  /** Leert die Tagesabrechnung und setzt die Testuhr auf Dienstag, 15.09.2026, nach Montag */
  @BeforeEach
  void prepare() {
    jdbc.update("DELETE FROM attendance_audit");
    jdbc.update("DELETE FROM attendance");
    jdbc.update("UPDATE student SET unexcused_minutes_account = 0, excused_minutes_account = 0");
    setTime("2026-09-15T06:00:00Z");
  }

  /**
   * Abruf des Vortags und rückwirkende Statuskorrektur in einer fremden Klasse werden abgelehnt und
   * ändern weder Anwesenheit, Protokoll noch Minutenkonten. Die Gegenprobe mit Lehrkraft A zeigt,
   * dass der Vortag Daten enthält und die Ablehnung allein an der Klassenzuordnung liegt
   */
  @Test
  void rejectsDirectAccessToForeignClassesWithoutSideEffects() throws Exception {
    var teacher = staffSession("test.teacher.b");
    var before = history();
    mvc.perform(get(CLASS_DAY).session(teacher))
        .andExpect(status().isNotFound())
        .andExpect(content().json("{\"code\":\"NOT_FOUND\"}"));
    mvc.perform(get(CLASS_DAY).session(staffSession("test.teacher.a")))
        .andExpect(status().isOk())
        .andExpect(jsonPath(TARGET_STUDENT + ".studentId", contains(1)));

    write(post(CORRECTION), teacher, EXCUSE)
        .andExpect(status().isNotFound())
        .andExpect(content().json("{\"code\":\"NOT_FOUND\"}"));
    assertThat(history()).isEqualTo(before);
  }

  /**
   * Die rückwirkende Korrektur der Lehrkraft am Folgetag wird mit der Mitarbeiter-ID der Sitzung,
   * Zeitpunkten, Status, Löschfrist und Minutendeltas protokolliert. Der nächste REST-Abruf zeigt
   * Status und neu berechnete Tagesminuten, die Schüleransicht die gebuchten Minutenkonten
   */
  @Test
  void auditsRetroactiveTeacherCorrectionCompletelyAndShowsItOnTheNextRestRead() throws Exception {
    var teacher = staffSession("test.teacher.a");
    long teacherId =
        jdbc.queryForObject("SELECT id FROM staff WHERE username = 'test.teacher.a'", Long.class);
    mvc.perform(get(CLASS_DAY).session(teacher))
        .andExpect(status().isOk())
        .andExpect(jsonPath(TARGET_STUDENT + ".studentId", contains(1)))
        .andExpect(jsonPath(TARGET_STUDENT + ".status", contains("ABWESEND")))
        .andExpect(jsonPath(TARGET_STUDENT + ".unexcusedMinutes", contains(180)));

    write(post(CORRECTION), teacher, EXCUSE)
        .andExpect(status().isOk())
        .andExpect(content().json("{\"changed\":true}"));
    // queryForMap verlangt genau einen Protokolleintrag
    assertThat(jdbc.queryForMap("SELECT * FROM attendance_audit"))
        .containsEntry("student_id", 1L)
        .containsEntry(
            "attendance_id",
            jdbc.queryForObject("SELECT id FROM attendance WHERE student_id = 1", Long.class))
        .containsEntry("event_type", "STATUS_CHANGE")
        .containsEntry("changed_by_staff_id", teacherId)
        .containsEntry("terminal_id", null)
        .containsEntry("deletion_date_id", 1L)
        .containsEntry("old_status", "ABWESEND")
        .containsEntry("new_status", "ENTSCHULDIGT")
        .containsEntry("occurred_at", LocalDateTime.of(2026, 9, 14, 5, 45))
        .containsEntry("created_at", LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC))
        .containsEntry("unexcused_minutes_delta", 15)
        .containsEntry("excused_minutes_delta", 165);

    mvc.perform(get(CLASS_DAY).session(teacher))
        .andExpect(status().isOk())
        .andExpect(jsonPath(TARGET_STUDENT + ".studentId", contains(1)))
        .andExpect(jsonPath(TARGET_STUDENT + ".status", contains("ENTSCHULDIGT")))
        .andExpect(jsonPath(TARGET_STUDENT + ".unexcusedMinutes", contains(15)));
    mvc.perform(get("/api/students/1").session(teacher))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.unexcusedMinutes").value(15))
        .andExpect(jsonPath("$.excusedMinutes").value(165));
  }

  /**
   * Vor dem Kontenreset ist die rückwirkende Korrektur möglich, danach ist der Tag gesperrt. Die
   * weitere Korrektur der Lehrkraft wird mit Fehlercode abgelehnt und ändert weder Anwesenheit,
   * Protokoll noch Minutenkonten. Die vorherige erfolgreiche Korrektur belegt, dass die Ablehnung
   * vom Reset kommt
   */
  @Test
  void rejectsCorrectionOfADayLockedByTheAccountReset() throws Exception {
    var teacher = staffSession("test.teacher.a");
    write(post(CORRECTION), teacher, EXCUSE).andExpect(status().isOk());
    write(
            post("/api/classes/1/account-resets"),
            staffSession("test.admin"),
            "{\"expectedBlockPlanId\":1}")
        .andExpect(status().isOk());
    var before = history();

    write(post(CORRECTION), teacher, PRESENT)
        .andExpect(status().isConflict())
        .andExpect(content().json("{\"code\":\"ATTENDANCE_DAY_LOCKED_OR_UNPLANNED\"}"));
    assertThat(history()).isEqualTo(before);
  }

  /**
   * Steht nach einem Kontenreset dennoch eine spätere Buchung am zurückgesetzten Tag in der
   * Historie, lehnt ein weiterer Reset mit 409 ab statt mit einem Serverfehler
   */
  @Test
  void reportsABookingOnAnAlreadyResetDayAsConflict() throws Exception {
    var admin = staffSession("test.admin");
    var reset = "/api/classes/1/account-resets";
    write(post(reset), admin, "{\"expectedBlockPlanId\":1}").andExpect(status().isOk());
    // Über die API ist der Tag gesperrt; die Buchung steht daher direkt in der Datenbank
    jdbc.update(
        "INSERT INTO attendance_audit (student_id, attendance_id, deletion_date_id, event_type,"
            + " changed_by_staff_id, old_status, new_status, occurred_at)"
            + " SELECT student_id, id, 1, 'STATUS_CHANGE', 1, 'ABWESEND', 'ENTSCHULDIGT',"
            + " '2026-09-14 05:45:00' FROM attendance WHERE student_id = 1");
    var before = history();

    write(post(reset), admin, "{\"expectedBlockPlanId\":1}")
        .andExpect(status().isConflict())
        .andExpect(content().json("{\"code\":\"RESET_DAY_LOCKED\"}"));
    assertThat(history()).isEqualTo(before);
  }

  /**
   * Liefert Anwesenheiten, Protokoll und Schüler mit Minutenkonten für Vorher-nachher-Vergleiche
   */
  private List<List<Map<String, Object>>> history() {
    return List.of(
        jdbc.queryForList("SELECT * FROM attendance ORDER BY id"),
        jdbc.queryForList("SELECT * FROM attendance_audit ORDER BY id"),
        jdbc.queryForList("SELECT * FROM student ORDER BY id"));
  }
}
