package de.feswiesbaden.attendance;

import static de.feswiesbaden.attendance.TestData.signIn;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

import de.feswiesbaden.attendance.service.BlockPlanService;
import de.feswiesbaden.attendance.service.DeletionDateService;
import de.feswiesbaden.attendance.service.RetentionService;
import de.feswiesbaden.attendance.service.StudentService;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.jdbc.Sql;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Prüft die Löschdaten der Blockpläne und die fristgerechte Löschung von Rohscans und
 * Anwesenheitsdaten mit MySQL. Das Fixture-Löschdatum ist der 30.06.2027
 */
@SpringBootTest
@Testcontainers
@Sql("/fixtures/attendance.sql")
class RetentionIntegrationTest {
  @Container @ServiceConnection static MySQLContainer<?> mysql = new MySQLContainer<>("mysql:8.0");

  @Autowired JdbcTemplate jdbc;

  @Autowired BlockPlanService plans;

  @Autowired DeletionDateService deletionDates;

  @Autowired RetentionService retention;

  @Autowired StudentService students;

  @MockitoBean Clock clock;

  /** Meldet die Verwaltung an und setzt die Testuhr auf Berliner Mitternacht am Löschtag */
  @BeforeEach
  void prepare() {
    signIn(jdbc, "test.admin");
    when(clock.instant()).thenReturn(Instant.parse("2027-06-29T22:00:00Z"));
  }

  /** Entfernt den Sicherheitskontext und die Testdaten */
  @AfterEach
  void cleanup() {
    SecurityContextHolder.clearContext();
    TestData.clear(jdbc);
  }

  /**
   * Prüft das Löschdatum sechs Kalendermonate nach Planende, auch für eintägige Pläne, und dessen
   * Wiederverwendung durch einen zweiten Plan mit demselben Ende
   */
  @ParameterizedTest
  @CsvSource({"2027-08-31,2028-02-29", "2026-08-31,2027-02-28", "2026-12-31,2027-06-30"})
  void createsPlansWithReusableCalendarDeadline(LocalDate endsOn, LocalDate expected) {
    Long singleDay = plans.create("Test-A", endsOn, endsOn);
    Long month = plans.create("Test-B", endsOn.minusMonths(1), endsOn);
    assertThat(singleDay).isNotEqualTo(month);
    assertThat(
            jdbc.queryForObject(
                "SELECT COUNT(*) FROM block_plan WHERE id = ? AND starts_on = ? AND ends_on = ?",
                Integer.class,
                singleDay,
                endsOn,
                endsOn))
        .isOne();
    assertThat(
            jdbc.queryForObject(
                "SELECT COUNT(*) FROM deletion_date WHERE delete_after = ?",
                Integer.class,
                expected))
        .isOne();
    assertThat(deletionDates.getOrCreate(endsOn).getDeleteAfter()).isEqualTo(expected);
  }

  /** Prüft, dass gleichzeitig angelegte Pläne mit gleichem Ende nur ein Löschdatum erhalten */
  @Test
  void concurrentPlansShareOneDeadline() throws Exception {
    LocalDate endsOn = LocalDate.of(2027, 8, 31);
    CyclicBarrier barrier = new CyclicBarrier(2);
    try (var workers = Executors.newFixedThreadPool(2)) {
      var first = workers.submit(() -> createTogether(barrier, "Test-A", endsOn));
      var second = workers.submit(() -> createTogether(barrier, "Test-B", endsOn));
      assertThat(first.get(30, TimeUnit.SECONDS)).isNotEqualTo(second.get(30, TimeUnit.SECONDS));
    }
    assertThat(
            jdbc.queryForObject(
                "SELECT COUNT(*) FROM deletion_date WHERE delete_after = '2028-02-29'",
                Integer.class))
        .isOne();
    assertThat(count("block_plan")).isEqualTo(3);
  }

  /** Prüft, dass ungültige Blockpläne vor dem Speichern abgelehnt werden */
  @Test
  void rejectsInvalidPlansBeforeWriting() {
    LocalDate start = LocalDate.of(2027, 1, 1);
    for (String name : List.of("", " ", "X".repeat(151))) {
      assertThatThrownBy(() -> plans.create(name, start, start)).hasMessage("INVALID_BLOCK_PLAN");
    }
    assertThatThrownBy(() -> plans.create(null, start, start)).hasMessage("INVALID_BLOCK_PLAN");
    assertThatThrownBy(() -> plans.create("Test", null, start)).hasMessage("INVALID_BLOCK_PLAN");
    assertThatThrownBy(() -> plans.create("Test", start, null)).hasMessage("INVALID_BLOCK_PLAN");
    assertThatThrownBy(() -> plans.create("Test", start, start.minusDays(1)))
        .hasMessage("INVALID_BLOCK_PLAN");
    assertThat(count("block_plan")).isOne();
    assertThat(count("deletion_date")).isOne();
  }

  /** Prüft, dass bei einem Fehler am Löschdatum auch der neue Blockplan zurückgerollt wird */
  @Test
  void deadlineFailureRollsBackPersistedPlan() {
    jdbc.execute(
        "ALTER TABLE deletion_date ADD CONSTRAINT test_reject_deadline CHECK (delete_after <> '2028-06-30')");
    try {
      assertThatThrownBy(
              () -> plans.create("Test", LocalDate.of(2027, 1, 1), LocalDate.of(2027, 12, 31)))
          .isInstanceOf(DataAccessException.class);
      assertThat(count("block_plan")).isOne();
      assertThat(count("deletion_date")).isOne();
    } finally {
      jdbc.execute("ALTER TABLE deletion_date DROP CHECK test_reject_deadline");
    }
  }

  /** Prüft die 14-Tage-Grenze anhand der Empfangszeit und den Erhalt der Anwesenheitsdaten */
  @Test
  void deletesRawScansAtReceiptAgeBoundaryOnly() {
    jdbc.update("DELETE FROM raw_scan");
    for (int seconds = -1; seconds <= 1; seconds++) {
      jdbc.update(
          "INSERT INTO raw_scan (scan_id, rfid_uid, scanned_at, created_at) VALUES (?, '04A3B2C1', '2020-01-01', ?)",
          "00000000-0000-4000-8000-%012d".formatted(seconds + 2),
          LocalDateTime.of(2027, 6, 15, 22, 0).plusSeconds(seconds));
    }
    assertThat(jdbc.queryForObject("SELECT @@session.time_zone", String.class)).isEqualTo("+00:00");
    assertThat(
            jdbc.queryForObject(
                "SELECT COUNT(*) FROM information_schema.statistics"
                    + " WHERE table_schema = DATABASE() AND table_name = 'raw_scan'"
                    + " AND index_name = 'idx_raw_scan_created_at'",
                Integer.class))
        .isOne();
    assertThat(retention.deleteRawScans()).isEqualTo(2);
    assertThat(count("raw_scan")).isOne();
    assertThat(retention.deleteRawScans()).isZero();
    assertThat(count("attendance_audit")).isEqualTo(11);
    assertThat(count("attendance")).isEqualTo(8);
  }

  /** Prüft die fristgerechte Löschung bei unveränderten Minutenkonten und Stammdaten */
  @Test
  void deletesDueAndOverdueHistoryWithoutResettingAccounts() {
    jdbc.update(
        "INSERT INTO deletion_date (id, delete_after) VALUES (2, '2027-07-01'), (3, '2027-06-29')");
    jdbc.update("UPDATE attendance_audit SET deletion_date_id = 2 WHERE attendance_id = 8");
    jdbc.update(
        "INSERT INTO attendance_audit (student_id, deletion_date_id, event_type, occurred_at)"
            + " VALUES (1, 3, 'ACCOUNT_RESET', '2026-12-31')");
    List<Map<String, Object>> studentRows = jdbc.queryForList("SELECT * FROM student ORDER BY id");
    when(clock.instant()).thenReturn(Instant.parse("2027-06-29T21:59:59Z"));
    assertThat(retention.deleteHistory()).isOne();
    assertThat(count("attendance")).isEqualTo(8);
    when(clock.instant()).thenReturn(Instant.parse("2027-06-29T22:00:00Z"));
    assertThat(retention.deleteHistory()).isEqualTo(10);
    assertThat(jdbc.queryForList("SELECT id FROM attendance", Long.class)).containsExactly(8L);
    assertThat(jdbc.queryForList("SELECT id FROM attendance_audit", Long.class))
        .containsExactly(11L);
    assertThat(jdbc.queryForList("SELECT * FROM student ORDER BY id")).isEqualTo(studentRows);
    assertThat(count("raw_scan")).isEqualTo(7);
    assertThat(count("deletion_date")).isEqualTo(3);
    assertThat(count("block_plan")).isOne();
    assertThat(count("school_class")).isEqualTo(3);
    assertThat(retention.deleteHistory()).isZero();
  }

  /**
   * Prüft, dass ein noch nicht fälliges Audit die Löschung seiner Anwesenheit verhindert und der
   * gesamte Löschlauf ohne Teiländerungen zurückgesetzt wird
   */
  @Test
  void nonDueAuditReferenceRollsBackEntireHistoryDeletion() {
    jdbc.update("INSERT INTO deletion_date (id, delete_after) VALUES (2, '2027-07-01')");
    jdbc.update("UPDATE attendance_audit SET deletion_date_id = 2 WHERE id = 7");
    assertThatThrownBy(retention::deleteHistory).isInstanceOf(DataAccessException.class);
    assertThat(count("attendance_audit")).isEqualTo(11);
    assertThat(count("attendance")).isEqualTo(8);
    assertThat(count("raw_scan")).isEqualTo(7);
  }

  /**
   * Prüft, dass das manuelle Löschen eines Schülers mit Historie gesperrt bleibt, bis die
   * fristgerechte Löschung die Historie ohne Rollen- oder Klassenprüfung entfernt hat
   */
  @Test
  void manualHardDeleteStaysBlockedUntilAutomaticRetentionRemovesTheHistory() {
    signIn(jdbc, "test.teacher.a");
    Long id = students.create(1L, "Test", "Historie", LocalDate.of(2008, 1, 1));
    jdbc.update(
        "INSERT INTO attendance_audit (student_id, deletion_date_id, event_type, occurred_at)"
            + " VALUES (?, 1, 'ACCOUNT_RESET', '2026-09-14')",
        id);
    var before = students.get(id);
    var audits = jdbc.queryForList("SELECT * FROM attendance_audit ORDER BY id");
    assertThatThrownBy(() -> students.delete(id)).hasMessage("STUDENT_HAS_HISTORY").hasNoCause();
    assertThat(students.get(id)).isEqualTo(before);
    assertThat(jdbc.queryForList("SELECT * FROM attendance_audit ORDER BY id")).isEqualTo(audits);

    SecurityContextHolder.clearContext();
    assertThat(retention.deleteHistory()).isPositive();
    assertThat(
            jdbc.queryForObject(
                "SELECT COUNT(*) FROM attendance_audit WHERE student_id = ?", Integer.class, id))
        .isZero();

    signIn(jdbc, "test.teacher.a");
    students.delete(id);
    assertThatThrownBy(() -> students.get(id)).hasMessage("STUDENT_NOT_FOUND");
  }

  /** Zählt die Datensätze der angegebenen Testtabelle */
  private int count(String table) {
    return jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class);
  }

  /** Legt einen Blockplan nach der gemeinsamen Freigabe beider Testthreads an */
  private Long createTogether(CyclicBarrier barrier, String name, LocalDate endsOn)
      throws Exception {
    signIn(jdbc, "test.admin");
    barrier.await(10, TimeUnit.SECONDS);
    return plans.create(name, endsOn.minusMonths(1), endsOn);
  }
}
