package de.feswiesbaden.attendance.api;

import static org.assertj.core.api.Assertions.assertThat;

import de.feswiesbaden.attendance.service.TimetableImportException;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

/** Prüft die Fehlerantworten des Stundenplan-Imports ohne Spring */
class StaffApiErrorsTest {
  private final StaffApiErrors errors = new StaffApiErrors();

  /**
   * Ein Fehler des Plans oder der Klasse antwortet mit Status und Code wie außerhalb des Imports
   */
  @Test
  void importErrorsOfThePlanUseTheUsualStatusAndCode() {
    var response = errors.importError(new TimetableImportException("BLOCK_PLAN_NOT_FOUND", null));
    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    assertThat(response.getBody()).containsEntry("code", "NOT_FOUND").containsKey("slotIndex");
  }

  /** Ein Fehler einer Unterrichtszeit ist 400 und nennt deren Position */
  @Test
  void importErrorsOfASlotNameItsPosition() {
    var response = errors.importError(new TimetableImportException("ROOM_ALREADY_ASSIGNED", 2));
    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    assertThat(response.getBody())
        .isEqualTo(Map.of("code", "ROOM_ALREADY_ASSIGNED", "slotIndex", 2));
  }
}
