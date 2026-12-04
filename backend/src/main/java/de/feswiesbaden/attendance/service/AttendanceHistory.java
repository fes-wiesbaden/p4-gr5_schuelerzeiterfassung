package de.feswiesbaden.attendance.service;

import static de.feswiesbaden.attendance.config.TimeConfig.teachingTime;
import static de.feswiesbaden.attendance.service.AttendanceCalculation.bookedExcused;
import static de.feswiesbaden.attendance.service.AttendanceCalculation.bookedUnexcused;
import static de.feswiesbaden.attendance.service.AttendanceCalculation.calculate;
import static de.feswiesbaden.attendance.service.AttendanceCalculation.canMarkAbsent;
import static de.feswiesbaden.attendance.service.AttendanceCalculation.fullAbsenceStatus;
import static de.feswiesbaden.attendance.service.AttendanceCalculation.manualAbsenceLimit;
import static de.feswiesbaden.attendance.service.AttendanceCalculation.manualAbsenceMinutes;
import static de.feswiesbaden.attendance.service.AttendanceCalculation.plannedMinutes;
import static de.feswiesbaden.attendance.service.AttendanceCalculation.plannedSeconds;
import static de.feswiesbaden.attendance.service.AttendanceCalculation.retracted;
import static de.feswiesbaden.attendance.service.AttendanceCalculation.statusEvents;
import static de.feswiesbaden.attendance.service.AttendanceCalculation.wasPresent;

import de.feswiesbaden.attendance.enums.AttendanceStatus;
import de.feswiesbaden.attendance.repository.AttendanceAccountingRepository.Audit;
import de.feswiesbaden.attendance.repository.AttendanceAccountingRepository.ManualAbsenceEntry;
import de.feswiesbaden.attendance.repository.AttendanceAccountingRepository.Slot;
import de.feswiesbaden.attendance.service.AttendanceAccountingService.AbsenceLevel;
import de.feswiesbaden.attendance.service.AttendanceAccountingService.ExcusalView;
import de.feswiesbaden.attendance.service.AttendanceAccountingService.HistoryDay;
import de.feswiesbaden.attendance.service.AttendanceAccountingService.PlannedStatusView;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Beschreibt die Tage der Wochenhistorie eines Schülers mit Fehlminuten und Korrekturrechten */
final class AttendanceHistory {
  private AttendanceHistory() {}

  /** Beschreibt einen vergangenen Tag oder den heutigen Tag mit dem Zwischenstand bis now */
  static HistoryDay describe(
      LocalDate date,
      List<Slot> slots,
      List<Audit> audits,
      LocalDateTime now,
      boolean editable,
      boolean canCorrectStatus,
      boolean canPlanStatus,
      boolean interim,
      List<PlannedStatusView> preview,
      AttendanceStatus storedFullAbsence,
      List<ExcusalView> excusals,
      List<ManualAbsenceEntry> manualEntries,
      boolean canRevokeExcusals) {
    var presence = firstPresence(audits);
    long manual = manualAbsenceMinutes(audits);
    boolean present = wasPresent(audits);
    if (slots.isEmpty()) {
      if (audits.isEmpty()) {
        return HistoryDay.empty(date, excusals, manualEntries);
      }
      // Ohne stattfindenden Unterricht gelten die bereits gebuchten Minuten
      long unexcused = bookedUnexcused(audits);
      long excused = bookedExcused(audits);
      return new HistoryDay(
          date,
          unexcused,
          excused,
          null,
          presence == null && unexcused + excused > 0,
          null,
          false,
          false,
          manual,
          false,
          false,
          List.of(),
          storedFullAbsence,
          present,
          false,
          excusals,
          0,
          false,
          false,
          manualEntries,
          0,
          canRevokeExcusals);
    }

    var minutes = calculate(date, slots, audits, now);
    long unexcusedSeconds = minutes.unexcusedSeconds();
    var level =
        unexcusedSeconds == 0 && manual == 0
            ? null
            : unexcusedSeconds == plannedSeconds(slots) ? AbsenceLevel.FULL : AbsenceLevel.PARTIAL;
    Long lateMinutes =
        presence == null ? null : lessonSecondsBefore(date, slots, presence.occurredAt()) / 60;
    return new HistoryDay(
        date,
        minutes.unexcused() + manual,
        minutes.excused(),
        lateMinutes,
        presence == null,
        level,
        editable && unexcusedSeconds > 0,
        editable,
        manual,
        canCorrectStatus,
        canPlanStatus,
        preview,
        fullAbsenceStatus(date, slots, audits, minutes, now),
        present,
        editable || (canCorrectStatus && present),
        excusals,
        plannedMinutes(slots),
        interim,
        canCorrectStatus && canMarkAbsent(audits),
        manualEntries,
        manualAbsenceLimit(date, slots, audits, now),
        canRevokeExcusals);
  }

  /**
   * Beschreibt einen künftigen Tag oder den heutigen Tag vor Unterrichtsbeginn. Fehlminuten und
   * Korrekturen gibt es noch nicht, Vormerkungen sind möglich
   */
  static HistoryDay upcoming(
      LocalDate date,
      List<Slot> slots,
      List<Audit> audits,
      boolean canPlanStatus,
      List<PlannedStatusView> preview,
      List<ExcusalView> excusals,
      List<ManualAbsenceEntry> manualEntries,
      boolean canRevokeExcusals) {
    return new HistoryDay(
        date,
        null,
        null,
        null,
        false,
        null,
        false,
        false,
        manualAbsenceMinutes(audits),
        false,
        canPlanStatus,
        preview,
        null,
        wasPresent(audits),
        false,
        excusals,
        plannedMinutes(slots),
        false,
        false,
        manualEntries,
        0,
        canRevokeExcusals);
  }

  /**
   * Liefert je offener Abwesenheit den ersten Zeitpunkt innerhalb der Unterrichtszeit. Bei gleicher
   * Ereigniszeit ist nur der letzte Status wirksam
   */
  static List<LocalDateTime> openAbsenceStarts(
      LocalDate date, List<Slot> slots, List<Audit> audits) {
    var events = statusEvents(audits);
    var starts = new ArrayList<LocalDateTime>();
    var from = teachingTime(date, slots.getFirst().startsAt());
    var status = AttendanceStatus.ABWESEND;
    for (int i = 0; i < events.size(); i++) {
      var event = events.get(i);
      if (i + 1 < events.size() && event.occurredAt().equals(events.get(i + 1).occurredAt())) {
        continue;
      }
      if (status == AttendanceStatus.ABWESEND) {
        addFirstLessonTime(date, slots, from, event.occurredAt(), starts);
      }
      from = event.occurredAt();
      status = event.status();
    }
    if (status == AttendanceStatus.ABWESEND) {
      addFirstLessonTime(date, slots, from, teachingTime(date, slots.getLast().endsAt()), starts);
    }
    return starts;
  }

  /** Ergänzt den ersten Unterrichtszeitpunkt zwischen from und until, sofern es einen gibt */
  private static void addFirstLessonTime(
      LocalDate date,
      List<Slot> slots,
      LocalDateTime from,
      LocalDateTime until,
      List<LocalDateTime> starts) {
    for (var slot : slots) {
      var start = teachingTime(date, slot.startsAt());
      var end = teachingTime(date, slot.endsAt());
      var overlapStart = start.isAfter(from) ? start : from;
      var overlapEnd = end.isBefore(until) ? end : until;
      if (overlapStart.isBefore(overlapEnd)) {
        starts.add(overlapStart);
        return;
      }
    }
  }

  /** Liefert die erste nicht zurückgenommene Anwesenheit oder die erste betriebliche Tätigkeit */
  private static Audit firstPresence(List<Audit> audits) {
    return audits.stream()
        .filter(
            audit ->
                (audit.status() == AttendanceStatus.ANWESEND && !retracted(audit, audits))
                    || audit.status() == AttendanceStatus.BETRIEB)
        .min(Comparator.comparing(Audit::occurredAt).thenComparing(Audit::id))
        .orElse(null);
  }

  /** Summiert die Unterrichtssekunden des Tages vor dem UTC-Zeitpunkt time */
  private static long lessonSecondsBefore(LocalDate date, List<Slot> slots, LocalDateTime time) {
    long seconds = 0;
    for (var slot : slots) {
      var start = teachingTime(date, slot.startsAt());
      if (start.isBefore(time)) {
        var end = teachingTime(date, slot.endsAt());
        seconds += Duration.between(start, end.isBefore(time) ? end : time).getSeconds();
      }
    }
    return seconds;
  }
}
