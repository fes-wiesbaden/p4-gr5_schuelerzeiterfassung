package de.feswiesbaden.attendance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.everyItem;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasItems;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import de.feswiesbaden.attendance.login.StaffPrincipal;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.MediaType;
import org.springframework.security.core.session.SessionRegistry;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.jdbc.Sql;

/**
 * Prüft die Stammdatenpflege über HTTP: Klassen, Schüler, RFID-Karten, Räume und Lehrkräfte mit
 * ihren Rechten, Fehlercodes und Eingaberegeln. Die Rechte auf Serviceebene prüft
 * StaffPermissionsIntegrationTest
 */
@Sql("/fixtures/attendance.sql")
@ExtendWith(OutputCaptureExtension.class)
class MasterDataIntegrationTest extends IntegrationTestBase {
  private static final String CLASS_DAY = "/api/classes/1/attendance?date=2026-09-14";

  private static final String CORRECTION =
      "/api/students/1/attendance/2026-09-14/status-corrections";

  private static final String EXCUSE =
      """
      {"status":"ENTSCHULDIGT","occurredAt":"2026-09-14T05:45:00Z"}
      """;

  private static final String STUDENT =
      """
      {"firstName":"Neu","lastName":"Schüler","birthDate":"2008-02-03"}
      """;

  @Autowired SessionRegistry sessionRegistry;

  @Autowired PasswordEncoder passwordEncoder;

  /** Leert die Tagesabrechnung und setzt die Testuhr auf Montag, 14.09.2026, 10:45 Uhr */
  @BeforeEach
  void prepare() {
    jdbc.update("DELETE FROM attendance_audit");
    jdbc.update("DELETE FROM attendance");
    jdbc.update("UPDATE student SET unexcused_minutes_account = 0, excused_minutes_account = 0");
    setTime("2026-09-14T08:45:00Z");
  }

  /** Prüft Klassengrenzen und die Verwaltungsrechte der Klassenleitung über HTTP */
  @Test
  void enforcesClassAccessAndClassManagementThroughHttp() throws Exception {
    var teacher = staffSession("test.teacher.b");
    mvc.perform(get("/api/classes")).andExpect(status().isUnauthorized());
    mvc.perform(get("/api/classes").session(teacher)).andExpect(jsonPath("$[*].id", contains(2)));
    mvc.perform(get(CLASS_DAY).session(teacher))
        .andExpect(status().isNotFound())
        .andExpect(content().json("{\"code\":\"NOT_FOUND\"}"));
    mvc.perform(get("/api/classes/999/attendance?date=2026-09-14").session(teacher))
        .andExpect(status().isNotFound())
        .andExpect(content().json("{\"code\":\"NOT_FOUND\"}"));
    write(post(CORRECTION), teacher, EXCUSE).andExpect(status().isNotFound());
    write(put("/api/students/1"), teacher, STUDENT).andExpect(status().isNotFound());

    jdbc.update("INSERT INTO teacher_class (staff_id, school_class_id) VALUES (2, 1)");
    mvc.perform(get("/api/classes/1/students").session(teacher)).andExpect(status().isOk());
    mvc.perform(get(CLASS_DAY).session(teacher)).andExpect(status().isOk());
    write(post(CORRECTION), teacher, EXCUSE).andExpect(status().isOk());
    write(post("/api/classes/1/students"), teacher, STUDENT).andExpect(status().isForbidden());
    write(delete("/api/students/1"), teacher, "").andExpect(status().isForbidden());

    mvc.perform(post("/api/classes").session(teacher)).andExpect(status().isForbidden());
    write(
            post("/api/classes"),
            teacher,
            "{\"classCode\":\"26TEST-NEU\",\"blockPlanId\":1,\"timetableId\":2}")
        .andExpect(status().isCreated());
    assertThat(
            jdbc.queryForObject(
                "SELECT class_teacher_id FROM school_class WHERE class_code = '26TEST-NEU'",
                Long.class))
        .isEqualTo(2L);
  }

  /** Sortiert Schüler nach Nachname und Vorname sowie Klassen nach Klassenkürzel */
  @Test
  void sortsStudentsByNameAndClassesByCode() throws Exception {
    var teacher = staffSession("test.teacher.a");
    mvc.perform(get("/api/classes/1/students").session(teacher))
        .andExpect(
            jsonPath(
                "$[*].lastName",
                contains(
                    "Bereits-Anwesend",
                    "Ohne-Scan",
                    "Retry",
                    "Statuswechsel",
                    "Teilentschuldigung",
                    "Verspaetet")));
    mvc.perform(get(CLASS_DAY).session(teacher))
        .andExpect(jsonPath("$[*].studentId", contains(5, 1, 6, 3, 4, 2)))
        .andExpect(jsonPath("$[0].birthDate").value("2008-01-01"));
    jdbc.update("UPDATE school_class SET class_code = '26TEST-Z' WHERE id = 1");
    mvc.perform(get("/api/classes").session(teacher))
        .andExpect(jsonPath("$[*].id", contains(3, 1)));
  }

  /**
   * Prüft Anlegen, Ändern und Löschen eines Schülers durch die Klassenleitung und HTTP 409 beim
   * Löschen mit bestehender Anwesenheitshistorie
   */
  @Test
  void managesStudentsButPreservesTheirHistory() throws Exception {
    var teacher = staffSession("test.teacher.a");
    String collection = "/api/classes/1/students";
    write(post(collection), teacher, STUDENT).andExpect(status().isCreated());
    long id = jdbc.queryForObject("SELECT id FROM student WHERE first_name = 'Neu'", Long.class);
    String item = "/api/students/" + id;
    String entry = "$[?(@.id == " + id + ")]";
    mvc.perform(get(collection).session(teacher))
        .andExpect(status().isOk())
        .andExpect(jsonPath(entry + ".unexcusedMinutes", contains(0)))
        .andExpect(jsonPath(entry + ".excusedMinutes", contains(0)));
    write(put(item), teacher, STUDENT.replace("Neu", "Geändert")).andExpect(status().isNoContent());
    mvc.perform(get(item).session(teacher)).andExpect(jsonPath("$.firstName").value("Geändert"));
    write(delete(item), teacher, "").andExpect(status().isNoContent());
    mvc.perform(get(collection).session(teacher)).andExpect(jsonPath(entry).isEmpty());

    write(post(CORRECTION), teacher, EXCUSE).andExpect(status().isOk());
    var history = jdbc.queryForList("SELECT * FROM attendance_audit WHERE student_id = 1");
    var admin = staffSession("test.admin");
    mvc.perform(get("/api/classes").session(admin))
        .andExpect(jsonPath("$").isArray())
        .andExpect(jsonPath("$[*].id", contains(1, 2, 3)));
    write(delete("/api/students/1"), admin, "")
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("STUDENT_HAS_HISTORY"));
    mvc.perform(get("/api/students/1").session(admin)).andExpect(status().isOk());
    assertThat(history).hasSize(1);
    assertThat(jdbc.queryForList("SELECT * FROM attendance_audit WHERE student_id = 1"))
        .isEqualTo(history);
  }

  /**
   * Lehnt ein Geburtsdatum nach dem heutigen Berliner Tag mit eigenem Code ab, ebenso unplausible
   * Daten vor 1900 oder von unter Zehnjährigen und Namen mit Steuerzeichen. Leerraum am Rand wie
   * ein Tabulator wird nur entfernt
   */
  @Test
  void rejectsImplausibleBirthDatesAndNamesWithControlCharacters() throws Exception {
    var admin = staffSession("test.admin");
    var future = STUDENT.replace("2008-02-03", "2026-09-15");
    write(post("/api/classes/1/students"), admin, future)
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("BIRTH_DATE_IN_FUTURE"));
    write(put("/api/students/1"), admin, future)
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("BIRTH_DATE_IN_FUTURE"));
    for (String invalid :
        List.of(
            STUDENT.replace("2008-02-03", "2026-09-14"),
            STUDENT.replace("2008-02-03", "2016-09-15"),
            STUDENT.replace("2008-02-03", "1899-12-31"),
            STUDENT.replace("Neu", "Neu\\nZeile"),
            STUDENT.replace("Neu", "Neu\\tTab"),
            STUDENT.replace("Schüler", "Null\\u0000"))) {
      write(post("/api/classes/1/students"), admin, invalid)
          .andExpect(status().isBadRequest())
          .andExpect(jsonPath("$.code").value("INVALID_STUDENT"));
    }
    write(
            post("/api/classes/1/students"),
            admin,
            STUDENT.replace("2008-02-03", "2016-09-14").replace("Neu", "Rand\\t"))
        .andExpect(status().isCreated());
    assertThat(
            jdbc.queryForObject(
                "SELECT COUNT(*) FROM student WHERE first_name = 'Rand'", Integer.class))
        .isOne();
  }

  /** Prüft Kartenzuordnung über HTTP mit CSRF, Rollenprüfung und neutralen Antworten */
  @Test
  @ExtendWith(RfidLoggingExtension.class)
  void managesRfidCardsThroughAdminHttp(CapturedOutput output) throws Exception {
    var admin = staffSession("test.admin");
    var teacher = staffSession("test.teacher.a");
    String card = "/api/students/1/rfid-uid";
    String newUid = "{\"uid\":\"04A3B2C1\"}";

    mvc.perform(put(card).session(admin).contentType(MediaType.APPLICATION_JSON).content(newUid))
        .andExpect(status().isForbidden());
    write(put(card), teacher, newUid).andExpect(status().isForbidden());
    write(delete(card), teacher, "").andExpect(status().isForbidden());
    write(put(card), admin, "{\"uid\":\"invalid\"}")
        .andExpect(status().isBadRequest())
        .andExpect(content().json("{\"code\":\"INVALID_RFID_UID\"}"));
    write(put(card), admin, "{\"uid\":\" 04a3b2c1 \"}")
        .andExpect(status().isNoContent())
        .andExpect(content().string(""));
    assertThat(jdbc.queryForObject("SELECT rfid_uid FROM student WHERE id = 1", String.class))
        .isEqualTo("04A3B2C1");
    write(put("/api/students/2/rfid-uid"), admin, newUid)
        .andExpect(status().isConflict())
        .andExpect(content().json("{\"code\":\"RFID_UID_ALREADY_ASSIGNED\"}"));
    mvc.perform(get("/api/students/1").session(admin))
        .andExpect(jsonPath("$.rfidUid").doesNotExist());
    write(delete(card), admin, "")
        .andExpect(status().isNoContent())
        .andExpect(content().string(""));
    assertThat(jdbc.queryForObject("SELECT rfid_uid FROM student WHERE id = 1", String.class))
        .isNull();
    assertThat(output.getAll())
        .contains("to [RfidUidRequest]", "Setting SQL statement parameter value")
        .doesNotContain("04A3B2C1");
  }

  /**
   * Prüft, dass Lehrkräfte nur Kartenzuordnungen ihrer eigenen Klassen lesen und die Verwaltung die
   * aller Klassen
   */
  @Test
  @ExtendWith(RfidLoggingExtension.class)
  void readsRfidAssignmentsOnlyForOwnClasses(CapturedOutput output) throws Exception {
    String endpoint = "/api/students/rfid-uids";
    var teacher = staffSession("test.teacher.a");
    jdbc.update("UPDATE student SET rfid_uid = NULL WHERE id = 8");

    mvc.perform(get(endpoint)).andExpect(status().isUnauthorized());
    Integer allCards =
        jdbc.queryForObject(
            "SELECT COUNT(*) FROM student WHERE rfid_uid IS NOT NULL", Integer.class);
    mvc.perform(get(endpoint).session(staffSession("test.admin")))
        .andExpect(status().isOk())
        .andExpect(header().string("Cache-Control", "no-store"))
        .andExpect(jsonPath("$.length()").value(allCards))
        .andExpect(jsonPath("$[*].classCode", hasItems("26TEST-A", "26TEST-B")));
    mvc.perform(get("/api/students/7").session(teacher)).andExpect(status().isNotFound());
    mvc.perform(get("/api/students/1").session(teacher))
        .andExpect(jsonPath("$.rfidUid").doesNotExist());
    mvc.perform(get(endpoint).session(teacher))
        .andExpect(status().isOk())
        .andExpect(header().string("Cache-Control", "no-store"))
        .andExpect(jsonPath("$.length()").value(6))
        .andExpect(jsonPath("$[*].classCode", everyItem(is("26TEST-A"))))
        .andExpect(jsonPath("$[0].studentName").value("Bereits-Anwesend, Test"))
        .andExpect(jsonPath("$[0].studentId").value(5))
        .andExpect(jsonPath("$[*].rfidUid", not(hasItem("TEST-UID-007"))));
    mvc.perform(get(endpoint).session(staffSession("test.teacher.b")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.length()").value(1))
        .andExpect(
            jsonPath("$")
                .value(
                    hasItem(
                        Map.of(
                            "studentId", 7,
                            "studentName", "Raum-B, Test",
                            "classCode", "26TEST-B",
                            "rfidUid", "TEST-UID-007"))));
    jdbc.update("INSERT INTO teacher_class (staff_id, school_class_id) VALUES (1, 2)");
    mvc.perform(get("/api/students/7").session(teacher))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.rfidUid").doesNotExist());
    mvc.perform(get(endpoint).session(teacher))
        .andExpect(jsonPath("$.length()").value(6))
        .andExpect(jsonPath("$[*].classCode", everyItem(is("26TEST-A"))));
    assertThat(output.getAll())
        .contains("Writing [[RfidAssignment")
        .doesNotContain("TEST-UID-007", "TEST-UID-005");
  }

  /**
   * Prüft Anlegen, Ändern und Löschen von Räumen durch die Verwaltung. Mehrere Leerzeichen gelten
   * als eines, damit keine fast gleichen Raumnummern entstehen
   */
  @Test
  void adminManagesRoomsThroughHttp() throws Exception {
    var admin = staffSession("test.admin");
    var teacher = staffSession("test.teacher.b");
    String room = "{\"roomNumber\":\"A104\"}";
    write(post("/api/rooms"), teacher, room).andExpect(status().isForbidden());
    write(post("/api/rooms"), admin, room).andExpect(status().isCreated());
    write(post("/api/rooms"), admin, room).andExpect(status().isConflict());
    write(post("/api/rooms"), admin, "{\"roomNumber\":\" B  2 \"}").andExpect(status().isCreated());
    write(post("/api/rooms"), admin, "{\"roomNumber\":\"B 2\"}")
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("MASTER_DATA_CONFLICT"));

    long id = jdbc.queryForObject("SELECT id FROM room WHERE room_number = 'A104'", Long.class);
    String item = "/api/rooms/" + id;
    String entry = "$[?(@.id == " + id + ")]";
    mvc.perform(get("/api/rooms").session(admin))
        .andExpect(status().isOk())
        .andExpect(jsonPath(entry + ".roomNumber", contains("A104")))
        .andExpect(jsonPath("$[?(@.roomNumber=='TEST-R01')].terminalId", contains(9001)));
    write(put(item), admin, "{\"roomNumber\":\"A105\"}").andExpect(status().isNoContent());
    mvc.perform(get("/api/rooms").session(admin))
        .andExpect(status().isOk())
        .andExpect(jsonPath(entry + ".roomNumber", contains("A105")));
    write(delete(item), admin, "").andExpect(status().isNoContent());
    mvc.perform(get("/api/rooms").session(admin))
        .andExpect(status().isOk())
        .andExpect(jsonPath(entry).isEmpty());
  }

  /** Prüft Anlegen, Verschieben, Ersetzen und Lösen der Terminalzuordnung über das Raumformular */
  @Test
  void adminManagesTerminalAssignmentsThroughRoomRequests() throws Exception {
    var admin = staffSession("test.admin");
    var teacher = staffSession("test.teacher.b");
    String newRoom =
        """
        {"roomNumber":"A104","terminalId":"9003"}
        """;
    write(post("/api/rooms"), admin, newRoom).andExpect(status().isCreated());

    long id = jdbc.queryForObject("SELECT id FROM room WHERE room_number = 'A104'", Long.class);
    String item = "/api/rooms/" + id;
    String move =
        """
        {"roomNumber":"A104","terminalId":"9001"}
        """;
    assertThat(
            jdbc.queryForObject("SELECT room_id FROM terminal WHERE terminal_id=9003", Long.class))
        .isEqualTo(id);
    write(put(item), teacher, move).andExpect(status().isForbidden());
    write(
            put(item),
            admin,
            """
        {"roomNumber":"A104","terminalId":"2147483648"}
        """)
        .andExpect(status().isBadRequest());
    write(
            put(item),
            admin,
            """
        {"roomNumber":"TEST-R02","terminalId":"9001"}
        """)
        .andExpect(status().isConflict());
    assertThat(
            jdbc.queryForObject("SELECT room_id FROM terminal WHERE terminal_id=9001", Long.class))
        .isEqualTo(1L);
    assertThat(
            jdbc.queryForObject("SELECT room_id FROM terminal WHERE terminal_id=9003", Long.class))
        .isEqualTo(id);

    write(put(item), admin, move).andExpect(status().isNoContent());
    mvc.perform(get("/api/rooms").session(admin))
        .andExpect(jsonPath("$[?(@.roomNumber=='A104')].terminalId", contains(9001)));
    assertThat(
            jdbc.queryForObject("SELECT room_id FROM terminal WHERE terminal_id=9003", Long.class))
        .isNull();

    write(
            put(item),
            admin,
            """
        {"roomNumber":"A104","terminalId":""}
        """)
        .andExpect(status().isNoContent());
    assertThat(
            jdbc.queryForObject("SELECT room_id FROM terminal WHERE terminal_id=9001", Long.class))
        .isNull();
  }

  /** Eine leere Klasse lässt sich löschen; ihre Pläne und Blöcke bleiben erhalten */
  @Test
  void adminManagesEmptyClassAndKeepsPlansAndBlocksWhenDeletingIt() throws Exception {
    var admin = staffSession("test.admin");
    write(
            post("/api/classes"),
            admin,
            """
            {"classCode":"26TEST-LEER","classTeacherId":1,"blockPlanId":1,"timetableId":1}
            """)
        .andExpect(status().isCreated());
    long id =
        jdbc.queryForObject(
            "SELECT id FROM school_class WHERE class_code = '26TEST-LEER'", Long.class);
    String item = "/api/classes/" + id;
    String entry = "$[?(@.id == " + id + ")]";
    mvc.perform(get("/api/classes").session(admin))
        .andExpect(status().isOk())
        .andExpect(jsonPath(entry + ".classTeacherId", contains(1)));
    write(put(item), admin, "{\"classCode\":\"26TEST-NEU\",\"classTeacherId\":2}")
        .andExpect(status().isNoContent());
    mvc.perform(get("/api/classes").session(admin))
        .andExpect(status().isOk())
        .andExpect(jsonPath(entry + ".classCode", contains("26TEST-NEU")))
        .andExpect(jsonPath(entry + ".classTeacherId", contains(2)));

    jdbc.update("INSERT INTO teacher_class VALUES (1, ?)", id);
    jdbc.update(
        "INSERT INTO class_block_assignment SELECT ?, id FROM block_assignment LIMIT 1", id);
    int blocks = jdbc.queryForObject("SELECT COUNT(*) FROM block_assignment", Integer.class);
    int plans = jdbc.queryForObject("SELECT COUNT(*) FROM block_plan", Integer.class);
    assertThat(
            jdbc.queryForObject(
                "SELECT COUNT(*) FROM class_block_assignment WHERE school_class_id = ?",
                Integer.class,
                id))
        .isOne();
    write(delete(item), admin, "").andExpect(status().isNoContent());
    mvc.perform(get("/api/classes").session(admin))
        .andExpect(status().isOk())
        .andExpect(jsonPath(entry).isEmpty());
    for (String table : List.of("teacher_class", "class_block_assignment")) {
      assertThat(
              jdbc.queryForObject(
                  "SELECT COUNT(*) FROM " + table + " WHERE school_class_id = ?",
                  Integer.class,
                  id))
          .isZero();
    }
    assertThat(
            jdbc.queryForObject(
                "SELECT COUNT(*) FROM school_class WHERE id = ?", Integer.class, id))
        .isZero();
    assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM block_assignment", Integer.class))
        .isEqualTo(blocks);
    assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM block_plan", Integer.class))
        .isEqualTo(plans);
  }

  /** Eine Klasse mit Schülern wird nicht gelöscht und behält ihre Zuordnungen */
  @Test
  void occupiedClassKeepsAllAssignments() throws Exception {
    var admin = staffSession("test.admin");
    var assignments =
        jdbc.queryForList("SELECT * FROM class_block_assignment WHERE school_class_id=1");
    write(delete("/api/classes/1"), admin, "")
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("CLASS_HAS_STUDENTS"));
    assertThat(
            jdbc.queryForObject(
                "SELECT COUNT(*) FROM teacher_class WHERE school_class_id=1", Integer.class))
        .isOne();
    assertThat(jdbc.queryForList("SELECT * FROM class_block_assignment WHERE school_class_id=1"))
        .containsExactlyInAnyOrderElementsOf(assignments);
    assertThat(
            jdbc.queryForObject(
                "SELECT COUNT(*) FROM student WHERE school_class_id=1", Integer.class))
        .isPositive();
  }

  /** Das Ändern einer Klasse meldet ungültige Angaben und doppelte Kürzel wie das Anlegen */
  @Test
  void updatesClassesWithTheSameErrorCodesAsCreation() throws Exception {
    var admin = staffSession("test.admin");
    String update = "{\"classCode\":\"%s\",\"classTeacherId\":%d}";
    for (String invalid :
        List.of(
            update.formatted(" ", 1),
            update.formatted("X".repeat(31), 1),
            update.formatted("26TEST-NEU", 3),
            "{\"classCode\":\"26TEST-NEU\"}")) {
      write(put("/api/classes/1"), admin, invalid)
          .andExpect(status().isBadRequest())
          .andExpect(jsonPath("$.code").value("INVALID_CLASS"));
    }
    write(put("/api/classes/1"), admin, update.formatted("26TEST-B", 1))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("CLASS_CODE_ALREADY_EXISTS"));
    write(put("/api/classes/999"), admin, update.formatted("26TEST-NEU", 1))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("NOT_FOUND"));
    write(put("/api/classes/1"), staffSession("test.teacher.a"), update.formatted("26TEST-NEU", 1))
        .andExpect(status().isForbidden());
    assertThat(
            jdbc.queryForObject("SELECT class_code FROM school_class WHERE id = 1", String.class))
        .isEqualTo("26TEST-A");
  }

  /**
   * Prüft die Lehrkräfteverwaltung: Der Benutzername bleibt fest, ein leeres Passwort ändert
   * nichts, ein neues Passwort braucht 8 bis 72 Bytes und beendet bestehende Sitzungen
   */
  @Test
  void adminManagesTeachersButCannotChangeAccountFields() throws Exception {
    var admin = staffSession("test.admin");
    mvc.perform(get("/api/teachers").session(staffSession("test.teacher.b")))
        .andExpect(status().isForbidden());
    write(
            post("/api/teachers"),
            admin,
            """
            {"firstName":"Test","lastName":"Lehrkraft","username":"test.crud","password":"Fixture-Passwort"}
            """)
        .andExpect(status().isCreated());
    long id = jdbc.queryForObject("SELECT id FROM staff WHERE username = 'test.crud'", Long.class);
    String item = "/api/teachers/" + id;
    String entry = "$[?(@.id == " + id + ")]";
    mvc.perform(get("/api/teachers").session(admin))
        .andExpect(status().isOk())
        .andExpect(jsonPath(entry + ".username", contains("test.crud")));
    String names = "{\"firstName\":\"Neuer\",\"lastName\":\"Name\"}";
    String hash =
        jdbc.queryForObject("SELECT password_hash FROM staff WHERE id = ?", String.class, id);
    write(put(item), admin, names).andExpect(status().isNoContent());
    write(put(item), admin, names.replace("}", ",\"username\":\"anders\"}"))
        .andExpect(status().isBadRequest());
    write(put(item), admin, names.replace("}", ",\"password\":\"\"}"))
        .andExpect(status().isNoContent());
    assertThat(
            jdbc.queryForObject("SELECT password_hash FROM staff WHERE id = ?", String.class, id))
        .isEqualTo(hash);
    for (String password : List.of("x".repeat(73), "kurz123", "        ")) {
      write(put(item), admin, names.replace("}", ",\"password\":\"" + password + "\"}"))
          .andExpect(status().isBadRequest())
          .andExpect(jsonPath("$.code").value("INVALID_TEACHER_PASSWORD"));
    }

    // Ein neues Passwort gilt sofort und beendet bestehende Sitzungen der Lehrkraft
    var principal = new StaffPrincipal(id, "test.crud", "unused", List.of());
    sessionRegistry.registerNewSession("crud-session", principal);
    write(put(item), admin, names.replace("}", ",\"password\":\"Neues-Passwort\"}"))
        .andExpect(status().isNoContent());
    assertThat(
            passwordEncoder.matches(
                "Neues-Passwort",
                jdbc.queryForObject(
                    "SELECT password_hash FROM staff WHERE id = ?", String.class, id)))
        .isTrue();
    assertThat(sessionRegistry.getSessionInformation("crud-session").isExpired()).isTrue();
    sessionRegistry.removeSessionInformation("crud-session");
    mvc.perform(get("/api/teachers").session(admin))
        .andExpect(status().isOk())
        .andExpect(jsonPath(entry + ".firstName", contains("Neuer")))
        .andExpect(jsonPath(entry + ".lastName", contains("Name")))
        .andExpect(jsonPath(entry + ".username", contains("test.crud")));
    write(delete(item), admin, "").andExpect(status().isNoContent());
    mvc.perform(get("/api/teachers").session(admin))
        .andExpect(status().isOk())
        .andExpect(jsonPath(entry).isEmpty());
  }

  /**
   * Lehnt beim Anlegen einer Lehrkraft zu kurze Passwörter und Benutzernamen mit Leerzeichen ab.
   * Leerzeichen am Rand des Benutzernamens werden entfernt
   */
  @Test
  void rejectsShortPasswordsAndUsernamesWithSpaces() throws Exception {
    var admin = staffSession("test.admin");
    String teacher =
        """
        {"lastName":"Regel","username":"%s","password":"%s"}
        """;
    write(post("/api/teachers"), admin, teacher.formatted("test.kurz", "1234567"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("INVALID_TEACHER_PASSWORD"));
    write(post("/api/teachers"), admin, teacher.formatted("test mit leerzeichen", "12345678"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
    write(post("/api/teachers"), admin, teacher.formatted(" test.rand ", "12345678"))
        .andExpect(status().isCreated());
    assertThat(
            jdbc.queryForObject(
                "SELECT COUNT(*) FROM staff WHERE username = 'test.rand'", Integer.class))
        .isOne();
  }

  /**
   * Eine Lehrkraft ohne Vornamen erscheint in Auswahllisten und in der Anmeldeanzeige nur mit dem
   * Nachnamen
   */
  @Test
  void teachersMayHaveNoFirstName() throws Exception {
    var admin = staffSession("test.admin");
    write(
            post("/api/teachers"),
            admin,
            """
            {"lastName":"Ohnevorname","username":"test.ohne","password":"Fixture-Passwort"}
            """)
        .andExpect(status().isCreated());
    long id = jdbc.queryForObject("SELECT id FROM staff WHERE username = 'test.ohne'", Long.class);
    write(put("/api/teachers/" + id), admin, "{\"firstName\":null,\"lastName\":\"Neu\"}")
        .andExpect(status().isNoContent());
    write(put("/api/teachers/" + id), admin, "{\"firstName\":\"\",\"lastName\":\" \"}")
        .andExpect(status().isBadRequest());
    mvc.perform(get("/api/planning").session(admin))
        .andExpect(jsonPath("$.teachers[?(@.id == " + id + ")].name", contains("Neu")));
    mvc.perform(get("/api/me").session(staffSession("test.ohne")))
        .andExpect(jsonPath("$.name").value("Neu"));
  }

  /** Eine alte Sitzung gilt nicht für eine neue Lehrkraft mit demselben Benutzernamen */
  @Test
  void lateSessionCannotUseReassignedUsername() throws Exception {
    jdbc.update(
        "INSERT INTO staff(id,first_name,last_name,username,password_hash,role) "
            + "SELECT 99,'Test','Alt','reused',password_hash,role FROM staff WHERE id=1");
    var lateSession = staffSession("reused");
    write(delete("/api/teachers/99"), staffSession("test.admin"), "")
        .andExpect(status().isNoContent());
    jdbc.update(
        "INSERT INTO staff(id,first_name,last_name,username,password_hash,role) "
            + "SELECT 100,'Test','Neu','reused',password_hash,role FROM staff WHERE id=1");
    mvc.perform(get("/api/me").session(lateSession)).andExpect(status().isUnauthorized());
    mvc.perform(get("/api/me").session(staffSession("reused"))).andExpect(status().isOk());
  }
}
