package de.feswiesbaden.attendance.service;

import static org.assertj.core.api.Assertions.assertThat;

import de.feswiesbaden.attendance.enums.AttendanceStatus;
import de.feswiesbaden.attendance.enums.AuditEventType;
import de.feswiesbaden.attendance.repository.AttendanceAccountingRepository.Audit;
import de.feswiesbaden.attendance.repository.AttendanceAccountingRepository.PlannedStatus;
import de.feswiesbaden.attendance.repository.AttendanceAccountingRepository.Slot;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Prüft Randfälle der Fehlminutenberechnung ohne Datenbank. Die übrigen Fälle prüft
 * AttendanceAccountingIntegrationTest über Scans, Korrekturen und den Tagesabschluss
 */
class AttendanceCalculationTest {
  /** Montags 07:30 bis 09:00 Uhr Berliner Zeit */
  private static final List<Slot> FIRST_LESSON =
      List.of(
          new Slot(
              DayOfWeek.MONDAY,
              LocalTime.of(7, 30),
              LocalTime.of(9, 0),
              1,
              null,
              null,
              null,
              null));

  /** Im Dezember gilt die Winterzeit UTC+1: 07:30 Uhr Berliner Zeit ist 06:30 Uhr UTC */
  @Test
  void usesWinterTimeOnADecemberSchoolDay() {
    var date = LocalDate.of(2026, 12, 14);
    var scan = statusEvent(1, LocalDateTime.of(2026, 12, 14, 6, 45), AttendanceStatus.ANWESEND);

    var minutes =
        AttendanceCalculation.calculate(
            date, FIRST_LESSON, List.of(scan), LocalDateTime.of(2026, 12, 14, 12, 0));

    assertThat(minutes.unexcused()).isEqualTo(15);
    assertThat(minutes.excused()).isZero();
  }

  /**
   * Beginnt eine Vormerkung, wenn die vorherige endet, gilt ab diesem Zeitpunkt die neue und nicht
   * der Status vor der ersten Vormerkung
   */
  @Test
  void aFollowingPlannedStatusWinsOverTheEndOfThePreviousOne() {
    var date = LocalDate.of(2026, 9, 14);
    var start = LocalDateTime.of(2026, 9, 14, 5, 30);
    var change = LocalDateTime.of(2026, 9, 14, 6, 15);
    var end = LocalDateTime.of(2026, 9, 14, 7, 0);
    var timeline =
        AttendanceCalculation.includePlannedStatuses(
            List.of(),
            List.of(
                new PlannedStatus(
                    1L, date, start, change, AttendanceStatus.BETRIEBLICH_ENTSCHULDIGT),
                new PlannedStatus(1L, date, change, end, AttendanceStatus.ENTSCHULDIGT)));

    var minutes = AttendanceCalculation.calculate(date, FIRST_LESSON, timeline, end);

    assertThat(AttendanceCalculation.statusAt(timeline, change))
        .isEqualTo(AttendanceStatus.ENTSCHULDIGT);
    assertThat(minutes.unexcused()).isZero();
    assertThat(minutes.excused()).isEqualTo(90);
  }

  @Test
  void keepsMixedAbsenceAsMinutesWhenPresenceWasRecorded() {
    var date = LocalDate.of(2026, 9, 14);
    var change = date.atTime(6, 15);
    var end = date.atTime(7, 0);
    var timeline =
        List.of(
            statusEvent(1, change, AttendanceStatus.ANWESEND),
            statusEvent(2, change, AttendanceStatus.ENTSCHULDIGT));

    var minutes = AttendanceCalculation.calculate(date, FIRST_LESSON, timeline, end);

    assertThat(minutes.unexcused()).isEqualTo(45);
    assertThat(minutes.excused()).isEqualTo(45);
    assertThat(AttendanceCalculation.fullAbsenceStatus(date, FIRST_LESSON, timeline, minutes, end))
        .isNull();
  }

  private static Audit statusEvent(long id, LocalDateTime at, AttendanceStatus status) {
    return new Audit(
        id, 1L, 1L, AuditEventType.STATUS_CHANGE, at, status, 0, 0, AttendanceStatus.ABWESEND);
  }
}
