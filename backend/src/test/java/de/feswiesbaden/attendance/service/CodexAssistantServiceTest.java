package de.feswiesbaden.attendance.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import de.feswiesbaden.attendance.repository.StaffRepository.StaffIdentity;
import de.feswiesbaden.attendance.service.CodexAssistantService.Message;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Prüft Verlauf, Rolle und Berliner Datum der Assistentenanfrage ohne echten Codex-Prozess */
class CodexAssistantServiceTest {
  /** 23:30 Uhr UTC ist in Berlin bereits der Folgetag */
  private static final Clock CLOCK =
      Clock.fixed(Instant.parse("2026-11-29T23:30:00Z"), ZoneOffset.UTC);

  private final StaffAuthorization authorization = mock(StaffAuthorization.class);

  private final List<CodexRunner.Request> requests = new ArrayList<>();

  /** Merkt sich die Anfrage und liefert eine feste Antwort im Schema des Assistenten */
  private final CodexRunner runner =
      new CodexRunner(true, "") {
        @Override
        String execute(Request request) {
          requests.add(request);
          return "{\"kind\":\"answer\",\"answer\":\"Unter Räume.\",\"command\":null}";
        }
      };

  private final CodexAssistantService assistant =
      new CodexAssistantService(authorization, new ObjectMapper(), CLOCK, runner);

  @BeforeEach
  void signInAdministrator() {
    when(authorization.currentStaff()).thenReturn(new StaffIdentity(7L, true));
  }

  /**
   * Übergeht leere Verlaufseinträge und nennt dem Assistenten die Seiten der Rolle und das Berliner
   * Datum
   */
  @Test
  void skipsEmptyEntriesAndSendsRoleRoutesAndBerlinDate() {
    var reply =
        assistant.suggest(
            List.of(
                new Message("user", "Hallo"),
                new Message("assistant", " "),
                new Message("user", "Wo pflege ich Räume?")),
            "planung");

    assertThat(reply.kind()).isEqualTo("answer");
    assertThat(reply.answer()).isEqualTo("Unter Räume.");
    var request = requests.getFirst();
    assertThat(request.staffId()).isEqualTo(7L);
    assertThat(request.schemaResource()).isEqualTo("assistant-reply.schema.json");
    assertThat(request.prompt())
        .contains("Räume (raeume)", "Aktuelle Seite: planung", "Rolle: Verwaltung")
        .contains("CSV-Export (auswertungen)", "Logs (logs)", "Lehrkräfte (personal)")
        .contains("Heute in Berlin ist 2026-11-30")
        .contains("\"content\":\"Hallo\"", "\"content\":\"Wo pflege ich Räume?\"")
        .doesNotContain("\"content\":\" \"");
  }

  /** Jede im Prompt genannte Seite muss das Antwortschema als Route zulassen */
  @Test
  void schemaAllowsEveryRouteOfTheMainNavigation() throws Exception {
    try (var schema = getClass().getResourceAsStream("/assistant-reply.schema.json")) {
      var routes =
          new ObjectMapper().readTree(schema).path("properties").path("route").path("enum");
      assertThat(routes.toString())
          .contains(
              "live-anwesenheit",
              "klassen",
              "schueler",
              "planung",
              "auswertungen",
              "logs",
              "raeume",
              "personal");
    }
  }

  /** Lehrkräften bietet der Assistent die Verwaltungsseiten nicht an */
  @Test
  void offersTeachersNoAdministrationRoutes() {
    when(authorization.currentStaff()).thenReturn(new StaffIdentity(8L, false));

    assistant.suggest(List.of(new Message("user", "Wohin?")), null);

    assertThat(requests.getFirst().prompt())
        .contains("Rolle: Lehrkraft", "Aktuelle Seite: unbekannt")
        .doesNotContain("Räume (raeume)", "Lehrkräfte (personal)");
  }

  /** Die letzte Nachricht muss vom Nutzer stammen */
  @Test
  void rejectsAHistoryThatDoesNotEndWithAQuestion() {
    var messages = List.of(new Message("user", "Frage"), new Message("assistant", "Antwort"));

    assertThatThrownBy(() -> assistant.suggest(messages, null))
        .hasMessage("INVALID_ASSISTANT_MESSAGE");
    assertThat(requests).isEmpty();
  }

  /** Ohne Demobetrieb startet kein Codex-Prozess */
  @Test
  void reportsTheAssistantAsUnavailableWhenTheDemoIsOff() {
    var disabled =
        new CodexAssistantService(
            authorization, new ObjectMapper(), CLOCK, new CodexRunner(false, ""));

    assertThatThrownBy(() -> disabled.suggest(List.of(new Message("user", "Frage")), null))
        .hasMessage("ASSISTANT_UNAVAILABLE");
  }
}
