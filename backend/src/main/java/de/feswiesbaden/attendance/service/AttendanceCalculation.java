package de.feswiesbaden.attendance.service;

import static de.feswiesbaden.attendance.config.TimeConfig.berlinDate;
import static de.feswiesbaden.attendance.config.TimeConfig.teachingTime;

import de.feswiesbaden.attendance.enums.AttendanceStatus;
import de.feswiesbaden.attendance.enums.AuditEventType;
import de.feswiesbaden.attendance.repository.AttendanceAccountingRepository.Audit;
import de.feswiesbaden.attendance.repository.AttendanceAccountingRepository.PlannedStatus;
import de.feswiesbaden.attendance.repository.AttendanceAccountingRepository.Slot;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Rechnet ohne Datenbankzugriff mit den Unterrichtszeiten und dem Statusverlauf eines Tages: Status
 * zu einem Zeitpunkt, Fehlminuten beider Konten, ganze Fehltage und die Grenze für händische
 * Fehlminuten. Zeitpunkte sind UTC, Kalendertage und Slot-Uhrzeiten gelten in Berliner Ortszeit
 */
final class AttendanceCalculation {
  private AttendanceCalculation() {}

  /**
   * Berechnet die Fehlzeit des Berliner Kalendertags date bis zum UTC-Zeitpunkt through. Nur Zeit
   * innerhalb der Slots zählt; Pausen und spätere Slotanteile bleiben unberücksichtigt. ABWESEND
   * erhöht die unentschuldigten Minuten, soweit keine befristete Entschuldigung den Abschnitt
   * abdeckt. Die drei Entschuldigungsstatus erhöhen die entschuldigten Minuten, ANWESEND und
   * BETRIEB erzeugen keine Fehlminuten
   */
  static Contribution calculate(
      LocalDate date, List<Slot> slots, List<Audit> audits, LocalDateTime through) {
    var events = statusEvents(audits);
    if (events.stream().anyMatch(event -> !berlinDate(event.occurredAt()).equals(date))) {
      throw new IllegalStateException("INVALID_ATTENDANCE_HISTORY");
    }
    var excusals =
        audits.stream()
            .filter(audit -> audit.excusalEndsAt() != null)
            .sorted(Comparator.comparing(Audit::occurredAt))
            .toList();
    var total = Contribution.NONE;
    for (Slot slot : slots) {
      var cursor = teachingTime(date, slot.startsAt());
      var end = teachingTime(date, slot.endsAt());
      if (end.isAfter(through)) {
        end = through;
      }
      if (!end.isAfter(cursor)) {
        continue;
      }
      var status = AttendanceStatus.ABWESEND;
      for (Audit event : events) {
        var at = event.occurredAt();
        if (!at.isBefore(end)) {
          break;
        }
        if (at.isAfter(cursor)) {
          total = total.plus(segment(status, cursor, at, excusals));
          cursor = at;
        }
        status = event.status();
      }
      total = total.plus(segment(status, cursor, end, excusals));
    }
    return total;
  }

  /** Ordnet einen Abschnitt mit gleichbleibendem Status den beiden Fehlzeitkonten zu */
  private static Contribution segment(
      AttendanceStatus status, LocalDateTime from, LocalDateTime until, List<Audit> excusals) {
    long seconds = Duration.between(from, until).getSeconds();
    if (status == AttendanceStatus.ABWESEND) {
      long covered = excusedSeconds(excusals, from, until);
      return new Contribution(seconds - covered, covered);
    }
    return excused(status) ? new Contribution(0, seconds) : Contribution.NONE;
  }

  /** Zählt die Sekunden des Abschnitts, die die nach Beginn sortierten Entschuldigungen abdecken */
  private static long excusedSeconds(List<Audit> excusals, LocalDateTime start, LocalDateTime end) {
    long covered = 0;
    var cursor = start;
    for (Audit excusal : excusals) {
      var from = excusal.occurredAt();
      if (!from.isBefore(end)) {
        break;
      }
      var until = excusal.excusalEndsAt();
      var overlapStart = from.isAfter(cursor) ? from : cursor;
      var overlapEnd = until.isBefore(end) ? until : end;
      if (overlapEnd.isAfter(overlapStart)) {
        covered += Duration.between(overlapStart, overlapEnd).getSeconds();
        cursor = overlapEnd;
      }
    }
    return covered;
  }

  /** Prüft, ob der Status zum entschuldigten Minutenkonto beiträgt */
  static boolean excused(AttendanceStatus status) {
    return status == AttendanceStatus.ENTSCHULDIGT
        || status == AttendanceStatus.MIT_ATTEST_ENTSCHULDIGT
        || status == AttendanceStatus.BETRIEBLICH_ENTSCHULDIGT;
  }

  /**
   * Blendet Entschuldigungen aus, die ein späteres Rücknahmeprotokoll desselben Tages aufhebt. Sie
   * behalten ihre Minutendeltas, damit die gebuchten Summen stimmen
   */
  static List<Audit> withoutRevokedExcusals(List<Audit> audits) {
    var lastRevocation =
        audits.stream()
            .filter(audit -> audit.type() == AuditEventType.EXCUSAL_REVOCATION)
            .mapToLong(Audit::id)
            .max();
    return lastRevocation.isPresent()
        ? withoutExcusalsBefore(audits, lastRevocation.getAsLong())
        : audits;
  }

  /** Blendet alle Entschuldigungen der bereits geladenen Protokolle eines Tages aus */
  static List<Audit> withoutExcusals(List<Audit> dayAudits) {
    return withoutExcusalsBefore(dayAudits, Long.MAX_VALUE);
  }

  private static List<Audit> withoutExcusalsBefore(List<Audit> audits, long auditId) {
    return audits.stream()
        .map(audit -> audit.id() < auditId && isExcusal(audit) ? withoutStatusChange(audit) : audit)
        .toList();
  }

  /** Prüft, ob das Protokoll Teil einer wirksamen Entschuldigung ist */
  static boolean isExcusal(Audit audit) {
    return audit.excusalEndsAt() != null
        || (audit.status() != null && audit.type() == AuditEventType.EXCUSAL_PERIOD_END)
        || (audit.type() == AuditEventType.STATUS_CHANGE && excused(audit.status()));
  }

  /**
   * Behält von einer zurückgenommenen Entschuldigung nur die gebuchten Minutendeltas. Status und
   * Vorstatus entfallen gemeinsam, da ein Statuswechsel immer beide setzt
   */
  private static Audit withoutStatusChange(Audit audit) {
    return new Audit(
        audit.id(),
        audit.attendanceId(),
        audit.deletionDateId(),
        audit.type(),
        audit.occurredAt(),
        null,
        audit.unexcusedDelta(),
        audit.excusedDelta(),
        null);
  }

  /** Liefert die Statusereignisse nach Ereigniszeit und bei Gleichstand nach Audit-ID sortiert */
  static List<Audit> statusEvents(List<Audit> audits) {
    return audits.stream()
        .filter(audit -> audit.status() != null)
        .sorted(Comparator.comparing(Audit::occurredAt).thenComparing(Audit::id))
        .toList();
  }

  /**
   * Liefert den letzten Status bis einschließlich des UTC-Zeitpunkts at. Bei gleicher Ereigniszeit
   * gewinnt die höhere Audit-ID. Ohne Statusereignis gilt ABWESEND
   */
  static AttendanceStatus statusAt(List<Audit> audits, LocalDateTime at) {
    return audits.stream()
        .filter(audit -> audit.status() != null && !audit.occurredAt().isAfter(at))
        .max(Comparator.comparing(Audit::occurredAt).thenComparing(Audit::id))
        .map(Audit::status)
        .orElse(AttendanceStatus.ABWESEND);
  }

  /**
   * Blendet Vormerkungen in den Statusverlauf ein. Ein tatsächlich erfasstes Statusereignis ab
   * Beginn des Zeitraums übernimmt den weiteren Verlauf. Ohne solches Ereignis gilt nach Ablauf der
   * Vormerkung wieder der ursprüngliche Status
   */
  static List<Audit> includePlannedStatuses(
      List<Audit> audits, List<PlannedStatus> plannedStatuses) {
    if (plannedStatuses.isEmpty()) {
      return audits;
    }
    var timeline = new ArrayList<>(audits);
    for (var planned : plannedStatuses) {
      // Die kleinsten IDs lassen echte Ereignisse zur selben Zeit gewinnen; eine anschließende
      // Vormerkung gewinnt gegen das Ende der vorherigen
      timeline.add(plannedEvent(planned.start(), planned.status(), Long.MIN_VALUE + 1));
      boolean superseded =
          audits.stream()
              .anyMatch(
                  audit ->
                      audit.status() != null
                          && !audit.occurredAt().isBefore(planned.start())
                          && audit.occurredAt().isBefore(planned.end()));
      if (!superseded) {
        timeline.add(plannedEvent(planned.end(), statusAt(audits, planned.end()), Long.MIN_VALUE));
      }
    }
    return timeline;
  }

  private static Audit plannedEvent(LocalDateTime at, AttendanceStatus status, long order) {
    // Nur für die Berechnung. Die Vormerkung selbst ist mit Akteur und Erstellungszeit gespeichert
    return new Audit(order, null, null, AuditEventType.STATUS_CHANGE, at, status, 0, 0, null);
  }

  /**
   * Klassifiziert einen vollständig versäumten Unterrichtstag nach der letzten Stunde. Vollständig
   * entschuldigter Unterricht zählt auch nach erfasster Anwesenheit als ENTSCHULDIGT. Bei
   * unentschuldigten Anteilen zählt der Tag nur ohne erfasste Anwesenheit als ABWESEND. Sonst null
   */
  static AttendanceStatus fullAbsenceStatus(
      LocalDate date,
      List<Slot> slots,
      List<Audit> timeline,
      Contribution contribution,
      LocalDateTime through) {
    boolean hasUnexcusedTime = contribution.unexcusedSeconds() > 0;
    if (!lessonsOver(date, slots, through)
        || hasOverlappingSlots(slots)
        || (hasUnexcusedTime && wasPresent(timeline))
        || contribution.unexcusedSeconds() + contribution.excusedSeconds()
            != plannedSeconds(slots)) {
      return null;
    }
    return hasUnexcusedTime ? AttendanceStatus.ABWESEND : AttendanceStatus.ENTSCHULDIGT;
  }

  /**
   * Prüft, ob sich Slots des Tages überschneiden. Erwartet nach Beginn sortierte Slots, daher
   * genügt der Vergleich mit dem Vorgänger. Direkt anschließende Slots überschneiden sich nicht
   */
  static boolean hasOverlappingSlots(List<Slot> daySlots) {
    for (int i = 1; i < daySlots.size(); i++) {
      if (daySlots.get(i).startsAt().isBefore(daySlots.get(i - 1).endsAt())) {
        return true;
      }
    }
    return false;
  }

  /** Summiert die geplanten Unterrichtssekunden der Slots eines Tages ohne Pausen */
  static long plannedSeconds(List<Slot> slots) {
    long seconds = 0;
    for (var slot : slots) {
      seconds += Duration.between(slot.startsAt(), slot.endsAt()).getSeconds();
    }
    return seconds;
  }

  /** Summiert die geplanten Unterrichtsminuten der Slots eines Tages ohne Pausen */
  static long plannedMinutes(List<Slot> slots) {
    return plannedSeconds(slots) / 60;
  }

  /** Prüft, ob die erste stattfindende Stunde des Tages vor now begonnen hat */
  static boolean lessonsStarted(LocalDate date, List<Slot> slots, LocalDateTime now) {
    return !slots.isEmpty() && teachingTime(date, slots.getFirst().startsAt()).isBefore(now);
  }

  /** Prüft, ob die letzte stattfindende Stunde des Tages bis now beendet ist */
  static boolean lessonsOver(LocalDate date, List<Slot> slots, LocalDateTime now) {
    return !slots.isEmpty() && !teachingTime(date, slots.getLast().endsAt()).isAfter(now);
  }

  /** Summiert die händisch gebuchten Fehlminuten einschließlich ihrer Rücknahmen */
  static long manualAbsenceMinutes(List<Audit> audits) {
    return audits.stream()
        .filter(audit -> audit.type() == AuditEventType.MANUAL_ABSENCE_MINUTES)
        .mapToLong(Audit::unexcusedDelta)
        .sum();
  }

  /**
   * Liefert die noch zulässigen händischen Minuten: geplante Unterrichtsminuten abzüglich der bis
   * now berechneten und der bereits händisch gebuchten Fehlminuten des Tages
   */
  static long manualAbsenceLimit(
      LocalDate date, List<Slot> slots, List<Audit> timeline, LocalDateTime now) {
    var booked = calculate(date, slots, timeline, now);
    return Math.max(
        0,
        plannedMinutes(slots)
            - booked.unexcused()
            - booked.excused()
            - manualAbsenceMinutes(timeline));
  }

  /** Summiert die bereits auf das unentschuldigte Konto gebuchten Minuten der Protokolle */
  static long bookedUnexcused(List<Audit> audits) {
    return audits.stream().mapToLong(Audit::unexcusedDelta).sum();
  }

  /** Summiert die bereits auf das entschuldigte Konto gebuchten Minuten der Protokolle */
  static long bookedExcused(List<Audit> audits) {
    return audits.stream().mapToLong(Audit::excusedDelta).sum();
  }

  /**
   * ABWESEND bleibt als Korrektur zulässig, solange kein RFID-Scan des Tages vorliegt. Eine nur
   * händisch gesetzte Anwesenheit lässt sich damit zurücknehmen
   */
  static boolean canMarkAbsent(List<Audit> audits) {
    return audits.stream().noneMatch(audit -> audit.type() == AuditEventType.SCAN);
  }

  /** Prüft, ob am Tag eine nicht zurückgenommene Anwesenheit erfasst ist */
  static boolean wasPresent(List<Audit> audits) {
    return audits.stream()
        .anyMatch(
            audit -> audit.status() == AttendanceStatus.ANWESEND && !retracted(audit, audits));
  }

  /** Prüft, ob eine Lehrkraft die Anwesenheit händisch gesetzt hat */
  static boolean manualPresence(Audit audit) {
    return audit.status() == AttendanceStatus.ANWESEND
        && (audit.type() == AuditEventType.STATUS_CHANGE
            || audit.type() == AuditEventType.EXCUSAL_PERIOD_END);
  }

  /**
   * Eine händisch gesetzte Anwesenheit gilt als zurückgenommen, wenn eine spätere Korrektur sie zum
   * selben Zeitpunkt mit ABWESEND überschreibt. Scans lassen sich nicht zurücknehmen
   */
  static boolean retracted(Audit presence, List<Audit> audits) {
    return manualPresence(presence)
        && audits.stream()
            .anyMatch(
                later ->
                    later.status() == AttendanceStatus.ABWESEND
                        && later.id() != null
                        && presence.id() != null
                        && later.id() > presence.id()
                        && later.occurredAt().equals(presence.occurredAt()));
  }

  /**
   * Enthält die unentschuldigten und entschuldigten Sekunden eines Tages. Sie werden je Konto über
   * alle Slots summiert und erst danach auf ganze Minuten abgerundet
   */
  record Contribution(long unexcusedSeconds, long excusedSeconds) {
    static final Contribution NONE = new Contribution(0, 0);

    Contribution plus(Contribution other) {
      return new Contribution(
          unexcusedSeconds + other.unexcusedSeconds, excusedSeconds + other.excusedSeconds);
    }

    long unexcused() {
      return unexcusedSeconds / 60;
    }

    long excused() {
      return excusedSeconds / 60;
    }
  }
}
