package de.feswiesbaden.attendance;

import static org.mockito.Mockito.when;

import de.feswiesbaden.attendance.login.StaffPrincipal;
import de.feswiesbaden.attendance.service.CodexRunner;
import jakarta.servlet.http.Cookie;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.testcontainers.containers.MySQLContainer;

/**
 * Grundlage der Spring-Integrationstests. Alle Testklassen teilen sich einen MySQL-Container und,
 * soweit ihre Konfiguration gleich ist, auch den Spring-Kontext. Nach jedem Test werden Anmeldung
 * und Testdaten entfernt, damit der nächste Test wieder nur mit der Fixture beginnt
 */
@SpringBootTest
@AutoConfigureMockMvc
abstract class IntegrationTestBase {
  /** Läuft bis zum Ende des Testlaufs; Testcontainers räumt ihn danach selbst ab */
  @ServiceConnection
  static final MySQLContainer<?> MYSQL =
      new MySQLContainer<>("mysql:8.0").withUrlParam("connectionTimeZone", "UTC");

  static {
    MYSQL.start();
  }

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

  private static final String CSRF_TOKEN = "test-csrf-token";

  @Autowired JdbcTemplate jdbc;

  @Autowired MockMvc mvc;

  @MockitoBean Clock clock;

  /** Tests starten nie einen echten Codex-Prozess */
  @MockitoBean CodexRunner codex;

  /** Lässt die Testuhr wie die Systemuhr laufen, bis ein Test mit setTime eine feste Zeit wählt */
  @BeforeEach
  void useSystemTime() {
    when(clock.instant()).thenAnswer(invocation -> Instant.now());
  }

  /** Entfernt Anmeldung und alle Testdaten */
  @AfterEach
  void clearTestData() {
    SecurityContextHolder.clearContext();
    for (String table : TABLES) {
      jdbc.update("DELETE FROM " + table);
    }
  }

  /** Setzt den aktuellen Zeitpunkt der Testuhr */
  void setTime(String instant) {
    when(clock.instant()).thenReturn(Instant.parse(instant));
  }

  /** Meldet den Testmitarbeiter für direkte Serviceaufrufe im aktuellen Thread an */
  void signIn(String username) {
    SecurityContextHolder.getContext().setAuthentication(authentication(username));
  }

  /** Erstellt eine Websitzung des Testmitarbeiters für Anfragen über MockMvc */
  MockHttpSession staffSession(String username) {
    var context = SecurityContextHolder.createEmptyContext();
    context.setAuthentication(authentication(username));
    var session = new MockHttpSession();
    session.setAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY, context);
    return session;
  }

  /** Führt einen Schreibzugriff mit Sitzung, JSON-Inhalt und passendem CSRF-Token aus */
  ResultActions write(MockHttpServletRequestBuilder request, MockHttpSession session, String body)
      throws Exception {
    return mvc.perform(
        withCsrf(request.session(session)).contentType(MediaType.APPLICATION_JSON).content(body));
  }

  /** Ergänzt Cookie und Kopfzeile mit demselben CSRF-Token, wie es der Browser sendet */
  static MockHttpServletRequestBuilder withCsrf(MockHttpServletRequestBuilder request) {
    return request.cookie(new Cookie("XSRF-TOKEN", CSRF_TOKEN)).header("X-XSRF-TOKEN", CSRF_TOKEN);
  }

  private Authentication authentication(String username) {
    Long id = jdbc.queryForObject("SELECT id FROM staff WHERE username = ?", Long.class, username);
    return UsernamePasswordAuthenticationToken.authenticated(
        new StaffPrincipal(id, username, "unused", List.of()), null, List.of());
  }
}
