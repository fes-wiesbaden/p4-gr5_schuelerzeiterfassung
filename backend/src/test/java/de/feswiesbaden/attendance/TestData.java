package de.feswiesbaden.attendance;

import de.feswiesbaden.attendance.login.StaffPrincipal;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;

/** Gemeinsame Hilfen der Integrationstests für Testdaten und angemeldete Mitarbeiter */
final class TestData {
  /** Alle Tabellen mit Testdaten, jeweils vor den Tabellen, auf die sie verweisen */
  private static final List<String> TABLES =
      List.of(
          "attendance_audit",
          "planned_attendance_status",
          "attendance",
          "raw_scan",
          "lesson_cancellation",
          "class_block_assignment",
          "teacher_class",
          "student",
          "school_class",
          "block_assignment",
          "timetable_slot",
          "timetable_period",
          "terminal",
          "room",
          "staff",
          "block_plan",
          "timetable",
          "deletion_date");

  private TestData() {}

  /** Leert alle Tabellen, damit der nächste Test wieder nur mit der Fixture beginnt */
  static void clear(JdbcTemplate jdbc) {
    for (String table : TABLES) {
      jdbc.update("DELETE FROM " + table);
    }
  }

  /** Meldet den Testmitarbeiter im Sicherheitskontext des aktuellen Threads an */
  static void signIn(JdbcTemplate jdbc, String username) {
    SecurityContextHolder.getContext().setAuthentication(authentication(jdbc, username));
  }

  /** Erstellt eine Websitzung des Testmitarbeiters für Anfragen über MockMvc */
  static MockHttpSession staffSession(JdbcTemplate jdbc, String username) {
    var context = SecurityContextHolder.createEmptyContext();
    context.setAuthentication(authentication(jdbc, username));
    var session = new MockHttpSession();
    session.setAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY, context);
    return session;
  }

  private static Authentication authentication(JdbcTemplate jdbc, String username) {
    Long id = jdbc.queryForObject("SELECT id FROM staff WHERE username = ?", Long.class, username);
    return UsernamePasswordAuthenticationToken.authenticated(
        new StaffPrincipal(id, username, "unused", List.of()), null, List.of());
  }
}
