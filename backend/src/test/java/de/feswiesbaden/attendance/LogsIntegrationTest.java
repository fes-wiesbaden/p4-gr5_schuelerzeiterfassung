package de.feswiesbaden.attendance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.context.jdbc.Sql;

/** Prüft Rechte, Filter, Sortierung und Seiten der Logs-Ansicht */
@Sql("/fixtures/attendance.sql")
class LogsIntegrationTest extends IntegrationTestBase {
  private static final String RANGE = "?from=2026-09-14T00:00:00Z&to=2026-09-15T00:00:00Z";

  private static final String RAW_SCANS = "/api/logs/raw-scans" + RANGE;

  private static final String AUDITS = "/api/logs/audits" + RANGE;

  /**
   * Ersetzt Rohscans und Protokoll der Fixture: vier Rohscans am 14.09. – zwei aus Klasse 26TEST-A,
   * einer mit unbekannter Karte und einer aus Klasse 26TEST-B – und einer am Folgetag
   */
  @BeforeEach
  void scans() {
    jdbc.update("DELETE FROM attendance_audit");
    jdbc.update("DELETE FROM raw_scan");
    jdbc.update(
        """
        INSERT INTO raw_scan (scan_id, rfid_uid, scanned_at) VALUES
          ('00000000-0000-0000-0000-000000000001', 'TEST-UID-002', '2026-09-14 06:10:00'),
          ('00000000-0000-0000-0000-000000000002', 'UNBEKANNT-99', '2026-09-14 06:20:00'),
          ('00000000-0000-0000-0000-000000000003', 'TEST-UID-003', '2026-09-14 06:30:00'),
          ('00000000-0000-0000-0000-000000000004', 'TEST-UID-002', '2026-09-15 06:10:00'),
          ('00000000-0000-0000-0000-000000000005', 'TEST-UID-007', '2026-09-14 06:40:00')
        """);
    jdbc.update(
        """
        INSERT INTO attendance_audit (student_id, deletion_date_id, event_type,
          changed_by_staff_id, terminal_id, new_status, occurred_at) VALUES
          (2, 1, 'SCAN', NULL, 9001, 'ANWESEND', '2026-09-14 06:10:00'),
          (3, 1, 'STATUS_CHANGE', 1, NULL, 'ENTSCHULDIGT', '2026-09-14 07:00:00')
        """);
  }

  /** Lehrkräfte sehen ausschließlich Rohscans autorisierter Klassen */
  @Test
  void teacherSeesOnlyAccessibleRawScansNewestFirst() throws Exception {
    var teacher = staffSession("test.teacher.a");
    mvc.perform(get(RAW_SCANS).session(teacher))
        .andExpect(status().isOk())
        .andExpect(header().string("Cache-Control", "no-store"))
        .andExpect(jsonPath("$.total").value(2))
        .andExpect(jsonPath("$.items[0].student").value("Statuswechsel, Test"))
        .andExpect(jsonPath("$.items[0].scannedAt").value("2026-09-14T06:30:00Z"))
        .andExpect(jsonPath("$.items[1].student").value("Verspaetet, Test"))
        .andExpect(jsonPath("$.items[1].classCode").value("26TEST-A"));
    mvc.perform(get(RAW_SCANS).param("search", "26TEST-B").session(teacher))
        .andExpect(jsonPath("$.total").value(0))
        .andExpect(jsonPath("$.items").isEmpty());
  }

  /** Suche nach Schülername, aufsteigende Sortierung und Seiten mit Gesamtzahl */
  @Test
  void filtersSortsAndPagesRawScans() throws Exception {
    var admin = staffSession("test.admin");
    mvc.perform(get(RAW_SCANS).param("search", "Test Verspaetet").session(admin))
        .andExpect(jsonPath("$.total").value(1))
        .andExpect(jsonPath("$.items[0].student").value("Verspaetet, Test"));
    mvc.perform(get(RAW_SCANS + "&sort=scannedAt&direction=asc&size=1&page=1").session(admin))
        .andExpect(jsonPath("$.total").value(4))
        .andExpect(jsonPath("$.items.length()").value(1))
        .andExpect(jsonPath("$.items[0].scannedAt").value("2026-09-14T06:20:00Z"))
        .andExpect(jsonPath("$.items[0].student").doesNotExist())
        .andExpect(jsonPath("$.items[0].rfidUid").doesNotHaveJsonPath());
  }

  /**
   * Wie in der Schülerliste findet „krueger“ auch „Krüger“, unabhängig von Groß- und
   * Kleinschreibung, und „voss“ findet „Voß“. Wortteile mitten in ae, oe oder ue wie „auer“ in
   * „Bauer“ findet die Suche weiterhin
   */
  @Test
  void findsUmlautsWrittenWithEAndPartsOfAeOeUe() throws Exception {
    jdbc.update("UPDATE student SET last_name = 'Krüger' WHERE id = 2");
    jdbc.update("UPDATE student SET last_name = 'Bauer' WHERE id = 3");
    var admin = staffSession("test.admin");
    for (var search : List.of("krueger", "KRUGER", "Krüger")) {
      mvc.perform(get(RAW_SCANS).param("search", search).session(admin))
          .andExpect(jsonPath("$.total").value(1))
          .andExpect(jsonPath("$.items[0].student").value("Krüger, Test"));
    }
    mvc.perform(get(RAW_SCANS).param("search", "auer").session(admin))
        .andExpect(jsonPath("$.total").value(1))
        .andExpect(jsonPath("$.items[0].student").value("Bauer, Test"));
    mvc.perform(get(RAW_SCANS).param("search", "er").session(admin))
        .andExpect(jsonPath("$.total").value(2));

    // ß als ss, in beiden Logs: Schülername im Rohscan, auslösende Lehrkraft im Protokoll
    jdbc.update("UPDATE student SET last_name = 'Voß' WHERE id = 7");
    jdbc.update("UPDATE staff SET last_name = 'Voß' WHERE id = 1");
    for (var search : List.of("voss", "VOSS", "Voß")) {
      mvc.perform(get(RAW_SCANS).param("search", search).session(admin))
          .andExpect(jsonPath("$.total").value(1))
          .andExpect(jsonPath("$.items[0].student").value("Voß, Test"));
      mvc.perform(get(AUDITS).param("search", search).session(admin))
          .andExpect(jsonPath("$.total").value(1))
          .andExpect(jsonPath("$.items[0].actor").value("Voß, Test (test.teacher.a)"));
    }
  }

  /** Weder Antwort noch gebundener Suchbegriff geben die UID in technischen Logs aus */
  @Test
  @ExtendWith({OutputCaptureExtension.class, RfidLoggingExtension.class})
  void keepsUidOutOfTechnicalLogs(CapturedOutput output) throws Exception {
    var admin = staffSession("test.admin");
    mvc.perform(get(RAW_SCANS).param("search", "TEST-UID-002").session(admin))
        .andExpect(jsonPath("$.total").value(0));
    mvc.perform(get(RAW_SCANS).param("search", "Verspaetet").session(admin))
        .andExpect(jsonPath("$.total").value(1))
        .andExpect(jsonPath("$.items[0].rfidUid").doesNotHaveJsonPath());
    assertThat(output.getAll()).doesNotContain("TEST-UID-002", "Verspaetet");
  }

  /** Das Änderungsprotokoll bleibt Lehrkräften verschlossen */
  @Test
  void teacherCannotReadAudits() throws Exception {
    mvc.perform(get(AUDITS).session(staffSession("test.teacher.a")))
        .andExpect(status().isForbidden())
        .andExpect(content().json("{\"code\":\"ADMINISTRATOR_REQUIRED\"}"));
  }

  /**
   * Administratoren sehen, welche Lehrkraft oder welches Terminal einen Eintrag ausgelöst hat und
   * wann er gebucht wurde, auch wenn er für einen früheren Zeitpunkt gilt
   */
  @Test
  void adminSeesAuditActorsAndRecordingTime() throws Exception {
    jdbc.update(
        "UPDATE attendance_audit SET created_at = '2026-09-16 10:00:00'"
            + " WHERE event_type = 'STATUS_CHANGE'");
    var admin = staffSession("test.admin");
    mvc.perform(get(AUDITS + "&sort=occurredAt&direction=asc").session(admin))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.total").value(2))
        .andExpect(jsonPath("$.items[0].actor").value("Terminal 9001 (Raum TEST-R01)"))
        .andExpect(jsonPath("$.items[1].actor").value("Lehrkraft-A, Test (test.teacher.a)"))
        .andExpect(jsonPath("$.items[1].occurredAt").value("2026-09-14T07:00:00Z"))
        .andExpect(jsonPath("$.items[1].recordedAt").value("2026-09-16T10:00:00Z"));
    // Nach Buchungszeit kommt die am 16.09. gebuchte Korrektur vor dem heute angelegten Scan
    mvc.perform(get(AUDITS + "&sort=recordedAt&direction=asc").session(admin))
        .andExpect(jsonPath("$.items[0].eventType").value("STATUS_CHANGE"));
    for (var search : List.of("test.teacher.a", "Test Lehrkraft-A", "Raum TEST-R01")) {
      mvc.perform(get(AUDITS).param("search", search).session(admin))
          .andExpect(jsonPath("$.total").value(1));
    }
    mvc.perform(get(AUDITS + "&eventType=SCAN").session(admin))
        .andExpect(jsonPath("$.total").value(1))
        .andExpect(jsonPath("$.items[0].eventType").value("SCAN"));
  }

  /**
   * Ereignisse sortieren nach Anzeigename: Kontenreset vor Scan, anders als die Enum-Reihenfolge
   */
  @Test
  void sortsEventsByDisplayName() throws Exception {
    jdbc.update(
        "INSERT INTO attendance_audit (student_id, deletion_date_id, event_type, changed_by_staff_id,"
            + " occurred_at) VALUES (2, 1, 'ACCOUNT_RESET', 3, '2026-09-14 08:00:00')");
    mvc.perform(get(AUDITS + "&sort=eventType&direction=asc").session(staffSession("test.admin")))
        .andExpect(jsonPath("$.items[0].eventType").value("ACCOUNT_RESET"))
        .andExpect(jsonPath("$.items[1].eventType").value("SCAN"));
  }

  /** Unbekannte Sortierschlüssel, Ereignistypen und Seitengrößen werden abgelehnt */
  @ParameterizedTest
  @ValueSource(
      strings = {
        "/api/logs/raw-scans" + RANGE + "&sort=scan_id;DROP",
        "/api/logs/raw-scans" + RANGE + "&direction=sideways",
        "/api/logs/raw-scans" + RANGE + "&size=1000",
        "/api/logs/raw-scans" + RANGE + "&page=-1",
        "/api/logs/raw-scans?to=2026-09-15T00:00:00Z",
        "/api/logs/raw-scans?from=gestern&to=2026-09-15T00:00:00Z",
        "/api/logs/raw-scans?from=2026-09-15T00:00:00Z&to=2026-09-14T00:00:00Z",
        "/api/logs/audits?from=2026-09-14T00:00:00Z&to=2026-09-14T00:00:00Z",
        "/api/logs/audits" + RANGE + "&eventType=UNKNOWN"
      })
  void rejectsInvalidQueries(String url) throws Exception {
    mvc.perform(get(url).session(staffSession("test.admin")))
        .andExpect(status().isBadRequest())
        .andExpect(content().json("{\"code\":\"INVALID_REQUEST\"}"));
  }
}
