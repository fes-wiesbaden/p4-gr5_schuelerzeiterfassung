package de.feswiesbaden.attendance.service;

import static de.feswiesbaden.attendance.config.TimeConfig.BERLIN;
import static de.feswiesbaden.attendance.config.TimeConfig.berlinDate;
import static de.feswiesbaden.attendance.config.TimeConfig.inBerlin;
import static de.feswiesbaden.attendance.config.TimeConfig.teachingTime;
import static de.feswiesbaden.attendance.config.TimeConfig.utc;
import static de.feswiesbaden.attendance.service.AttendanceCalculation.bookedExcused;
import static de.feswiesbaden.attendance.service.AttendanceCalculation.bookedUnexcused;
import static de.feswiesbaden.attendance.service.AttendanceCalculation.calculate;
import static de.feswiesbaden.attendance.service.AttendanceCalculation.canMarkAbsent;
import static de.feswiesbaden.attendance.service.AttendanceCalculation.excused;
import static de.feswiesbaden.attendance.service.AttendanceCalculation.fullAbsenceStatus;
import static de.feswiesbaden.attendance.service.AttendanceCalculation.hasOverlappingSlots;
import static de.feswiesbaden.attendance.service.AttendanceCalculation.includePlannedStatuses;
import static de.feswiesbaden.attendance.service.AttendanceCalculation.lessonsOver;
import static de.feswiesbaden.attendance.service.AttendanceCalculation.lessonsStarted;
import static de.feswiesbaden.attendance.service.AttendanceCalculation.manualAbsenceLimit;
import static de.feswiesbaden.attendance.service.AttendanceCalculation.manualAbsenceMinutes;
import static de.feswiesbaden.attendance.service.AttendanceCalculation.manualPresence;
import static de.feswiesbaden.attendance.service.AttendanceCalculation.retracted;
import static de.feswiesbaden.attendance.service.AttendanceCalculation.statusAt;
import static de.feswiesbaden.attendance.service.AttendanceCalculation.wasPresent;
import static de.feswiesbaden.attendance.service.AttendanceCalculation.withoutExcusals;
import static de.feswiesbaden.attendance.service.AttendanceCalculation.withoutRevokedExcusals;

import de.feswiesbaden.attendance.config.TimeConfig;
import de.feswiesbaden.attendance.enums.AttendanceStatus;
import de.feswiesbaden.attendance.enums.AuditEventType;
import de.feswiesbaden.attendance.enums.ScanResult;
import de.feswiesbaden.attendance.repository.AttendanceAccountingRepository;
import de.feswiesbaden.attendance.repository.AttendanceAccountingRepository.Account;
import de.feswiesbaden.attendance.repository.AttendanceAccountingRepository.Audit;
import de.feswiesbaden.attendance.repository.AttendanceAccountingRepository.DayAttendance;
import de.feswiesbaden.attendance.repository.AttendanceAccountingRepository.FullDay;
import de.feswiesbaden.attendance.repository.AttendanceAccountingRepository.ManualAbsence;
import de.feswiesbaden.attendance.repository.AttendanceAccountingRepository.ManualAbsenceEntry;
import de.feswiesbaden.attendance.repository.AttendanceAccountingRepository.PlannedStatus;
import de.feswiesbaden.attendance.repository.AttendanceAccountingRepository.Slot;
import de.feswiesbaden.attendance.repository.RawScanRepository;
import de.feswiesbaden.attendance.repository.SchoolClassRepository;
import de.feswiesbaden.attendance.repository.SchoolClassRepository.ClassData;
import de.feswiesbaden.attendance.repository.SchoolClassRepository.ClassPlan;
import de.feswiesbaden.attendance.repository.StaffRepository.StaffIdentity;
import de.feswiesbaden.attendance.repository.StudentRepository;
import de.feswiesbaden.attendance.repository.StudentRepository.AttendanceStudent;
import de.feswiesbaden.attendance.service.AttendanceCalculation.Contribution;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Bucht Fehlminuten aus geplanten Unterrichtszeiten (Slots) und dem zeitlichen Statusverlauf.
 * Scans, Statuskorrekturen, Ausfälle und Tagesabschlüsse verwenden denselben Abgleich mit den
 * bereits protokollierten Buchungen, damit Minuten nicht doppelt gebucht werden. Die Berechnung
 * selbst steht in {@link AttendanceCalculation}
 */
@Service
public class AttendanceAccountingService {
  /** Ab dieser Berliner Uhrzeit zählt ein Scan auch vor Beginn der nächsten Stunde */
  private static final LocalTime EARLIEST_CHECK_IN = LocalTime.of(7, 30);

  /** So weit darf die Terminaluhr vorgehen, ohne dass ein Scan als zukünftig abgelehnt wird */
  private static final Duration CLOCK_TOLERANCE = Duration.ofMinutes(1);

  private static final Logger LOG = LoggerFactory.getLogger(AttendanceAccountingService.class);

  private final AttendanceAccountingRepository accounting;

  private final SchoolClassRepository classes;

  private final StudentRepository students;

  private final DeletionDateService deletionDates;

  private final StaffAuthorization authorization;

  private final RawScanRepository rawScans;

  private final TerminalIdentityService terminalIdentity;

  private final Clock clock;

  private final TransactionTemplate transactions;

  public AttendanceAccountingService(
      AttendanceAccountingRepository accounting,
      SchoolClassRepository classes,
      StudentRepository students,
      DeletionDateService deletionDates,
      StaffAuthorization authorization,
      RawScanRepository rawScans,
      TerminalIdentityService terminalIdentity,
      Clock clock,
      PlatformTransactionManager transactions) {
    this.accounting = accounting;
    this.classes = classes;
    this.students = students;
    this.deletionDates = deletionDates;
    this.authorization = authorization;
    this.rawScans = rawScans;
    this.terminalIdentity = terminalIdentity;
    this.clock = clock;
    this.transactions = new TransactionTemplate(transactions);
  }

  /**
   * Prüft die Terminalzuordnung und speichert Rohscan und Fachänderungen atomar. Neue Scans buchen
   * nur im zugeordneten Raum und Block aus ABWESEND oder BETRIEBLICH_ENTSCHULDIGT. Vor einer
   * Stunde, in Pausen und während ausgefallener Stunden zählt der Scan ab 07:30 Uhr für die nächste
   * stattfindende Stunde des Tages. Überlappende Slots am Tag des Scans, ein durch eine andere
   * Klasse zur selben Zeit belegter Raum oder eine Blockzuordnung zu einem fremden Plan gelten als
   * Datenproblem und lehnen den Scan neutral ab. Geht die Terminaluhr um höchstens eine Minute vor,
   * zählt der Scan zur Eingangszeit
   */
  @Transactional
  public ScanResult recordScan(String verifiedSubject, ScanRequest scan, Instant receivedAt) {
    long roomId = terminalIdentity.resolveRoom(verifiedSubject, scan.terminalNumber());
    var capturedAt = scan.capturedAt();
    var at = utc(capturedAt.truncatedTo(ChronoUnit.SECONDS));
    if (!rawScans.insertIfNew(
        scan.scanId(), scan.rfidUid(), at, utc(receivedAt.truncatedTo(ChronoUnit.SECONDS)))) {
      return ScanResult.DUPLICATE;
    }
    if (capturedAt.getNano() != 0 || capturedAt.isAfter(receivedAt.plus(CLOCK_TOLERANCE))) {
      return ScanResult.REJECTED;
    }
    if (capturedAt.isAfter(receivedAt)) {
      capturedAt = receivedAt.truncatedTo(ChronoUnit.SECONDS);
      at = utc(capturedAt);
    }

    var studentId = students.findIdByRfidUid(scan.rfidUid()).orElse(null);
    if (studentId == null) {
      return ScanResult.REJECTED;
    }
    Day day;
    try {
      day = lockDay(studentId, berlinDate(at), false);
    } catch (InvalidClassBlockAssignmentException dataProblem) {
      // Ein Datenproblem, das der Scan nicht lösen kann. Der Rohscan bleibt gespeichert und das
      // Terminal wiederholt ihn nicht. Technische Fehler rollen dagegen zurück, damit das Terminal
      // den Scan erneut senden kann
      return ScanResult.REJECTED;
    }
    if (day == null) {
      return ScanResult.REJECTED;
    }
    var slot = scanSlot(day.slots(), capturedAt.atZone(BERLIN).toLocalTime());
    if (slot == null
        || slot.roomId() != roomId
        || hasOverlappingSlots(day.slots())
        || accounting.roomDoubleBooked(
            day.plan().classId(), roomId, slot.startsAt(), slot.endsAt(), day.date())) {
      return ScanResult.REJECTED;
    }

    var before = statusAt(day.timeline(), at);
    if (before != AttendanceStatus.ABWESEND
        && before != AttendanceStatus.BETRIEBLICH_ENTSCHULDIGT) {
      return ScanResult.REJECTED;
    }
    reconcile(
        day,
        new Change(
            AuditEventType.SCAN,
            before,
            AttendanceStatus.ANWESEND,
            at,
            null,
            scan.terminalNumber()));
    return ScanResult.SUCCESS;
  }

  /**
   * Liefert die gerade laufende Stunde. Außerhalb der Stunden gilt ab 07:30 Uhr die nächste
   * stattfindende Stunde des Tages, sonst keine
   */
  private static Slot scanSlot(List<Slot> slots, LocalTime time) {
    for (var slot : slots) {
      if (!time.isBefore(slot.startsAt()) && time.isBefore(slot.endsAt())) {
        return slot;
      }
    }
    if (time.isBefore(EARLIEST_CHECK_IN)) {
      return null;
    }
    for (var slot : slots) {
      if (slot.startsAt().isAfter(time)) {
        return slot;
      }
    }
    return null;
  }

  /** Scanauftrag im JSON-Format des JavaFX-Terminals */
  public record ScanRequest(
      @NotNull UUID scanId,
      @NotBlank @Size(max = 64) String rfidUid,
      @NotNull Integer terminalNumber,
      @NotNull Instant capturedAt) {
    private static final Instant EARLIEST_STORABLE = Instant.parse("1000-01-01T00:00:00Z");

    private static final Instant FIRST_UNSTORABLE = Instant.parse("+10000-01-01T00:00:00Z");

    /** Begrenzt den UTC-Zeitpunkt auf den Wertebereich der Rohscan-Tabelle */
    public ScanRequest {
      if (capturedAt != null
          && (capturedAt.isBefore(EARLIEST_STORABLE) || !capturedAt.isBefore(FIRST_UNSTORABLE))) {
        throw new IllegalArgumentException("SCAN_REJECTED");
      }
    }

    /** Hält die UID aus technischen Logs heraus und erhält die Scan-ID zur Zuordnung */
    @Override
    public String toString() {
      return "ScanRequest[scanId=" + scanId + "]";
    }
  }

  /**
   * Korrigiert einen Status ab dem angegebenen Zeitpunkt im Berliner Kalendertag. Spätere
   * Statusereignisse bleiben wirksam. Prüft Klassenrechte, Tageszugehörigkeit und eine nicht
   * zukünftige, sekundengenaue Ereigniszeit. Liefert true, wenn ein Statuswechsel oder eine
   * Änderung der Fehlminuten gebucht wurde
   */
  @Transactional
  public boolean correctStatus(
      Long studentId, LocalDate date, AttendanceStatus status, Instant occurredAt) {
    var actor = authorization.currentStaff();
    requireStudentClassAccess(studentId, actor);
    if (status == null
        || !validTime(occurredAt)
        || !occurredAt.atZone(BERLIN).toLocalDate().equals(date)) {
      throw new IllegalArgumentException("INVALID_STATUS_TIME");
    }
    var day = lockEditableDay(studentId, date);
    requireAllowedStatus(day, status);
    var at = utc(occurredAt);
    var changes = new ArrayList<Change>();
    if (status == AttendanceStatus.ABWESEND) {
      // Rücknahme eines Fehlklicks: Jede händisch gesetzte Anwesenheit ab dem neuen Zeitpunkt wird
      // zu ihrem eigenen Zeitpunkt überschrieben. Frühere Anwesenheit bleibt bestehen
      day.audits().stream()
          .filter(
              audit ->
                  manualPresence(audit)
                      && !audit.occurredAt().isBefore(at)
                      && !retracted(audit, day.audits()))
          .map(Audit::occurredAt)
          .distinct()
          .sorted()
          .forEach(
              time ->
                  addStatusChange(changes, statusAt(day.audits(), time), status, time, actor.id()));
    }
    addStatusChange(changes, statusAt(projectChanges(day, changes), at), status, at, actor.id());
    if (changes.isEmpty()) {
      // Ohne Statuswechsel gleicht der Abgleich nur noch offene Minuten aus
      changes.add(new Change(AuditEventType.STATUS_CHANGE, status, status, at, actor.id(), null));
    }
    return reconcile(day, changes, null).changed();
  }

  /** Entschuldigt die noch offenen Unterrichtsfehlzeiten des gewählten Berliner Tags */
  @Transactional
  public boolean excuseOpenAbsences(Long studentId, LocalDate date) {
    var actor = authorization.currentStaff();
    requireStudentClassAccess(studentId, actor);
    var day = lockHistoryDay(studentId, date);
    var timeline = day.timeline();
    if (calculate(date, day.slots(), timeline, day.now()).unexcusedSeconds() == 0) {
      return false;
    }
    var changes =
        AttendanceHistory.openAbsenceStarts(date, day.slots(), timeline).stream()
            .map(
                start ->
                    new Change(
                        AuditEventType.STATUS_CHANGE,
                        AttendanceStatus.ABWESEND,
                        AttendanceStatus.ENTSCHULDIGT,
                        start,
                        actor.id(),
                        null))
            .toList();
    return !changes.isEmpty() && reconcile(day, changes, null).changed();
  }

  /**
   * Bucht zusätzliche unentschuldigte Minuten mit einem Pflichtvermerk ohne Änderung des
   * Statusverlaufs. Eine Wiederholung mit derselben requestId bucht nicht erneut
   */
  @Transactional
  public boolean addManualAbsence(
      Long studentId, LocalDate date, int minutes, UUID requestId, String note) {
    var actor = authorization.currentStaff();
    requireStudentClassAccess(studentId, actor);
    if (minutes < 1 || requestId == null) {
      throw new IllegalArgumentException("INVALID_MANUAL_ABSENCE_MINUTES");
    }
    if (note == null || note.isBlank() || note.strip().length() > 200) {
      throw new IllegalArgumentException("INVALID_MANUAL_ABSENCE_NOTE");
    }
    var day = lockEditableDay(studentId, date);
    // Nach Unterrichtsende ist der Tag buchbar, vorher nur nach erfasster Anwesenheit
    boolean today = date.equals(berlinDate(day.now()));
    if (!lessonsOver(date, day.slots(), day.now())
        && !(today && wasPresent(day.audits()) && lessonsStarted(date, day.slots(), day.now()))) {
      throw new IllegalArgumentException("INVALID_ATTENDANCE_DATE");
    }
    if (day.attendance() != null) {
      var recorded = accounting.findManualBooking(day.attendance().id(), requestId);
      if (recorded.isPresent()) {
        if (recorded.get() != minutes) {
          throw new IllegalArgumentException("ATTENDANCE_BOOKING_CHANGED");
        }
        return false;
      }
    }
    if (minutes > manualAbsenceLimit(date, day.slots(), day.timeline(), day.now())) {
      throw new IllegalArgumentException("MANUAL_ABSENCE_EXCEEDS_SCHOOL_DAY");
    }
    return reconcile(
            day,
            List.of(manualAbsenceChange(date, actor.id())),
            new ManualBooking(minutes, requestId, note.strip()))
        .changed();
  }

  /**
   * Nimmt alle händisch erfassten Fehlminuten des Berliner Tags zurück. Die bisherigen Buchungen
   * bleiben im Protokoll erhalten; eine Gegenbuchung gleicht sie auf den Konten und in der
   * Tageszählung aus. Liefert false, wenn der Tag keine händischen Fehlminuten enthält
   */
  @Transactional
  public boolean removeManualAbsence(Long studentId, LocalDate date) {
    var actor = authorization.currentStaff();
    requireStudentClassAccess(studentId, actor);
    // Auch nach einem Ausfall des ganzen Tages bleiben die Minuten so entfernbar
    var day = lockEditableDay(studentId, date, true);
    long recorded = manualAbsenceMinutes(day.audits());
    if (recorded <= 0) {
      return false;
    }
    return reconcile(
            day,
            List.of(manualAbsenceChange(date, actor.id())),
            new ManualBooking(Math.toIntExact(-recorded), null, null))
        .changed();
  }

  /**
   * Nimmt alle Entschuldigungen und Vormerkungen des Berliner Tags zurück, etwa nach einem
   * versehentlich gewählten Tag. Die Protokolle bleiben erhalten; ein Rücknahmeprotokoll blendet
   * die früheren Entschuldigungen aus und der Tag wird ohne sie neu abgerechnet
   */
  @Transactional
  public boolean revokeExcusals(Long studentId, LocalDate date) {
    var actor = authorization.currentStaff();
    requireStudentClassAccess(studentId, actor);
    // Auch nach einem Ausfall des ganzen Tages bleibt die Entschuldigung so zurücknehmbar
    var day = lockEditableDay(studentId, date, true);
    if (!hasExcusals(day.audits(), day.plannedStatuses())) {
      return false;
    }
    boolean planned = !day.plannedStatuses().isEmpty();
    if (planned) {
      accounting.deletePlannedStatuses(studentId, date);
    }
    // Ohne protokollierte Entschuldigung gibt es vor Unterrichtsbeginn nichts abzurechnen
    if (day.audits().stream().noneMatch(AttendanceCalculation::isExcusal)
        && !lessonsStarted(date, day.slots(), day.now())) {
      return true;
    }
    var change =
        new Change(AuditEventType.EXCUSAL_REVOCATION, null, null, dayStart(date), actor.id(), null);
    return reconcile(day.withoutDayExcusals(), List.of(change), null).changed() || planned;
  }

  private static Change manualAbsenceChange(LocalDate date, Long staffId) {
    return new Change(
        AuditEventType.MANUAL_ABSENCE_MINUTES, null, null, dayStart(date), staffId, null);
  }

  /**
   * Buchungen ohne Statuswechsel wie händische Minuten oder ein Unterrichtsausfall gehören zum Tag,
   * nicht zu einem Zeitpunkt; ihr Protokoll gilt ab Tagesbeginn. Die Berechnung liest die Zeit nur
   * aus Statusereignissen
   */
  private static LocalDateTime dayStart(LocalDate date) {
    return utc(date.atStartOfDay(BERLIN).toInstant());
  }

  /**
   * Ändert den Status im halboffenen Zeitraum und belässt die übrigen Statusereignisse. Ein
   * künftiger Zeitraum wird als Vormerkung gespeichert
   */
  @Transactional
  public boolean correctStatusPeriod(
      Long studentId, LocalDate date, AttendanceStatus status, LocalTime start, LocalTime end) {
    var actor = authorization.currentStaff();
    requireStudentClassAccess(studentId, actor);
    var from = berlinTime(date, start, "INVALID_STATUS_TIME");
    var until = berlinTime(date, end, "INVALID_STATUS_TIME");
    if (status == null || !from.isBefore(until)) {
      throw new IllegalArgumentException("INVALID_STATUS_TIME");
    }
    var now = now();
    if (from.isAfter(now)) {
      return planStatusPeriod(new PlannedStatus(studentId, date, from, until, status), actor.id());
    }
    if (until.isAfter(now)) {
      throw new IllegalArgumentException("INVALID_STATUS_TIME");
    }
    var day = lockEditableDay(studentId, date);
    requireLessonBetween(day, from, until);
    requireAllowedStatus(day, status);
    var changes = periodChanges(day.timeline(), status, from, until, actor.id(), true);
    return !changes.isEmpty() && reconcile(day, changes, null).changed();
  }

  /** Entschuldigt die Unterrichtszeit des gesamten Schultags gemäß Stundenplan */
  @Transactional
  public boolean excuseSchoolDay(Long studentId, LocalDate date) {
    var actor = authorization.currentStaff();
    requireStudentClassAccess(studentId, actor);
    if (date.isAfter(lastPreviewDate(berlinDate(now())))) {
      throw new IllegalArgumentException("INVALID_PLANNED_ATTENDANCE_DATE");
    }

    var day = lockEditableDay(studentId, date);
    var from = teachingTime(date, day.slots().getFirst().startsAt());
    var until = teachingTime(date, day.slots().getLast().endsAt());
    var status = AttendanceStatus.ENTSCHULDIGT;
    if (from.isAfter(day.now())) {
      return savePlannedStatus(
          day, new PlannedStatus(studentId, date, from, until, status), actor.id());
    }
    if (!until.isAfter(day.now())) {
      var changes = periodChanges(day.timeline(), status, from, until, actor.id(), true);
      return !changes.isEmpty() && reconcile(day, changes, null).changed();
    }

    // Die laufende Entschuldigung gilt weiter, ohne ein Audit in der Zukunft anzulegen
    if (day.plannedStatuses().stream()
        .anyMatch(
            planned ->
                planned.status() != status
                    && planned.start().isBefore(until)
                    && planned.end().isAfter(day.now()))) {
      throw new IllegalArgumentException("OVERLAPPING_PLANNED_ATTENDANCE_STATUS");
    }
    var changes = periodChanges(day.timeline(), status, from, day.now(), actor.id(), false);
    var current = statusAt(projectChanges(day, changes), day.now());
    addStatusChange(changes, current, status, day.now(), actor.id());
    return !changes.isEmpty() && reconcile(day, changes, null).changed();
  }

  private boolean planStatusPeriod(PlannedStatus planned, Long staffId) {
    if (planned.status() != AttendanceStatus.ENTSCHULDIGT
        && planned.status() != AttendanceStatus.BETRIEBLICH_ENTSCHULDIGT) {
      throw new IllegalArgumentException("INVALID_PLANNED_ATTENDANCE_STATUS");
    }
    if (planned.date().isAfter(lastPreviewDate(berlinDate(now())))) {
      throw new IllegalArgumentException("INVALID_PLANNED_ATTENDANCE_DATE");
    }
    return savePlannedStatus(
        lockEditableDay(planned.studentId(), planned.date()), planned, staffId);
  }

  /**
   * Verlangt, dass der Zeitraum eine stattfindende Stunde berührt. Sonst hätte ein Status keine
   * Wirkung und würde nur protokolliert. Der Code ist der des Frontends für „In diesem Zeitraum ist
   * kein Unterricht geplant“, für Vormerkungen wie für Korrekturen
   */
  private static void requireLessonBetween(Day day, LocalDateTime from, LocalDateTime until) {
    for (var slot : day.slots()) {
      if (teachingTime(day.date(), slot.startsAt()).isBefore(until)
          && teachingTime(day.date(), slot.endsAt()).isAfter(from)) {
        return;
      }
    }
    throw new IllegalArgumentException("INVALID_PLANNED_ATTENDANCE_TIME");
  }

  /**
   * Speichert eine Vormerkung, die eine stattfindende Stunde betrifft und keine andere überlappt
   */
  private boolean savePlannedStatus(Day day, PlannedStatus planned, Long staffId) {
    if (!planned.start().isAfter(day.now())) {
      throw new IllegalArgumentException("INVALID_PLANNED_ATTENDANCE_DATE");
    }
    requireLessonBetween(day, planned.start(), planned.end());
    if (day.plannedStatuses().contains(planned)) {
      return false;
    }
    if (day.plannedStatuses().stream()
        .anyMatch(
            previous ->
                previous.start().isBefore(planned.end())
                    && previous.end().isAfter(planned.start()))) {
      throw new IllegalArgumentException("OVERLAPPING_PLANNED_ATTENDANCE_STATUS");
    }
    accounting.insertPlannedStatus(planned, staffId, day.deletionDateId(), day.now());
    return true;
  }

  /** Vormerkungen und die Wochenhistorie reichen bis zum Ende der übernächsten Kalenderwoche */
  private static LocalDate lastPreviewDate(LocalDate today) {
    return today.with(TemporalAdjusters.nextOrSame(DayOfWeek.SUNDAY)).plusWeeks(2);
  }

  /**
   * Setzt den Status im Zeitraum from bis until. Statusereignisse innerhalb des Zeitraums werden zu
   * ihrem Zeitpunkt überschrieben. Mit restoreAfterPeriod gilt ab until wieder der bisherige Status
   */
  private static List<Change> periodChanges(
      List<Audit> audits,
      AttendanceStatus status,
      LocalDateTime from,
      LocalDateTime until,
      Long staffId,
      boolean restoreAfterPeriod) {
    // Bei gleicher Ereigniszeit überschreibt das Ereignis mit der höheren ID das frühere
    var original = new TreeMap<LocalDateTime, AttendanceStatus>();
    audits.stream()
        .filter(audit -> audit.status() != null)
        .sorted(Comparator.comparing(Audit::id))
        .forEach(audit -> original.put(audit.occurredAt(), audit.status()));
    var changes = new ArrayList<Change>();
    addStatusChange(changes, statusAt(audits, from), status, from, staffId);
    original
        .subMap(from, false, until, !restoreAfterPeriod)
        .forEach((time, before) -> addStatusChange(changes, before, status, time, staffId));
    if (restoreAfterPeriod && !changes.isEmpty() && !original.containsKey(until)) {
      var restored = statusAt(audits, until);
      if (restored != status) {
        var type =
            excused(status) ? AuditEventType.EXCUSAL_PERIOD_END : AuditEventType.STATUS_CHANGE;
        changes.add(new Change(type, status, restored, until, staffId, null));
      }
    }
    return changes;
  }

  private static void addStatusChange(
      List<Change> changes,
      AttendanceStatus oldStatus,
      AttendanceStatus newStatus,
      LocalDateTime at,
      Long staffId) {
    if (oldStatus != newStatus) {
      changes.add(
          new Change(AuditEventType.STATUS_CHANGE, oldStatus, newStatus, at, staffId, null));
    }
  }

  /** Sperrt einen Tag, dessen stattfindender Unterricht bereits vollständig beendet ist */
  private Day lockHistoryDay(Long studentId, LocalDate date) {
    if (date.isAfter(berlinDate(now()))) {
      throw new IllegalArgumentException("INVALID_ATTENDANCE_DATE");
    }
    var day = lockEditableDay(studentId, date);
    if (!lessonsOver(day.date(), day.slots(), day.now())) {
      throw new IllegalArgumentException("INVALID_ATTENDANCE_DATE");
    }
    return day;
  }

  private Day lockEditableDay(Long studentId, LocalDate date) {
    return lockEditableDay(studentId, date, false);
  }

  /**
   * Sperrt einen Tag für Korrekturen der Lehrkraft. Überlappende Slots gelten als Datenproblem. Mit
   * withoutLessons genügt ein Tag, dessen Unterricht ganz ausgefallen ist
   */
  private Day lockEditableDay(Long studentId, LocalDate date, boolean withoutLessons) {
    var day = lockDay(studentId, date, withoutLessons);
    if (day == null || hasOverlappingSlots(day.slots())) {
      throw new IllegalArgumentException("ATTENDANCE_DAY_LOCKED_OR_UNPLANNED");
    }
    return day;
  }

  /** Prüft die Klassenrechte für den Schüler und liefert seine Klassen-ID */
  private Long requireStudentClassAccess(Long studentId, StaffIdentity actor) {
    var classId =
        students
            .findClassId(studentId, false)
            .orElseThrow(() -> new IllegalArgumentException("STUDENT_NOT_FOUND"));
    authorization.requireClassAccess(classId, actor);
    return classId;
  }

  private static void requireAllowedStatus(Day day, AttendanceStatus status) {
    if (status == AttendanceStatus.ABWESEND && !canMarkAbsent(day.audits())) {
      throw new IllegalArgumentException("ATTENDANCE_ALREADY_PRESENT");
    }
  }

  /** Berechnet die Auswirkungen einer Entschuldigung ohne Buchung */
  @Transactional(readOnly = true)
  public ExcusalImpact previewExcusal(Excusal request) {
    return excusalImpact(excusalBookings(request, authorization.currentStaff(), false));
  }

  /** Prüft Vorschau und Rechte erneut und bucht alle bestätigten Schultage gemeinsam */
  @Transactional
  public ExcusalImpact confirmExcusal(Excusal request, ExcusalImpact expected) {
    var bookings = excusalBookings(request, authorization.currentStaff(), true);
    var current = excusalImpact(bookings);
    if (!current.equals(expected) || !current.hasEffect()) {
      throw new IllegalStateException("EXCUSAL_PREVIEW_CHANGED");
    }
    var account = bookings.getFirst().day().account();
    for (var booking : bookings) {
      account = reconcile(booking.day().withAccount(account), booking.change()).account();
    }
    return current;
  }

  /** Zeitfenster oder ganztägige Entschuldigung mit optionalem Grund in Berliner Ortszeit */
  public record Excusal(
      @NotNull @Positive Long classId,
      @NotNull @Positive Long studentId,
      @NotNull LocalDate date,
      LocalDate endDate,
      LocalTime startsAt,
      LocalTime endsAt,
      AttendanceStatus status,
      @Size(max = 250) String reason) {}

  /** Enthält die Minutenänderungen aller betroffenen Schultage einer Entschuldigung */
  public record ExcusalImpact(long unexcusedRemoved, long excusedAdded, List<ExcusalDay> days) {
    public boolean hasEffect() {
      return !days.isEmpty();
    }
  }

  /** Enthält Status und Minutenänderungen eines Schultags; pending kennzeichnet eine Vormerkung */
  public record ExcusalDay(
      LocalDate date,
      boolean pending,
      AttendanceStatus before,
      AttendanceStatus after,
      long unexcusedRemoved,
      long excusedAdded) {}

  private record ExcusalBooking(Day day, Change change, ExcusalDay impact) {}

  /**
   * Prüft die Entschuldigung und ermittelt je Schultag die Buchung. Mit lock werden Klasse,
   * Löschdatum und Schüler wie beim Buchen gesperrt; die Vorschau liest ohne Schreibsperre
   */
  private List<ExcusalBooking> excusalBookings(Excusal request, StaffIdentity actor, boolean lock) {
    authorization.requireClassAccess(request.classId(), actor);
    if (!request.classId().equals(requireStudentClassAccess(request.studentId(), actor))) {
      throw new IllegalArgumentException("STUDENT_NOT_FOUND");
    }
    var plan =
        classes
            .findPlan(request.classId(), lock)
            .orElseThrow(() -> new IllegalArgumentException("CLASS_NOT_FOUND"));
    var endDate = request.endDate() == null ? request.date() : request.endDate();
    var status = request.status() == null ? AttendanceStatus.ENTSCHULDIGT : request.status();
    boolean timed = request.startsAt() != null || request.endsAt() != null;
    if (!excused(status)
        || endDate.isBefore(request.date())
        || (!endDate.equals(request.date())
            && (timed || status != AttendanceStatus.MIT_ATTEST_ENTSCHULDIGT))
        || (timed && (request.startsAt() == null || request.endsAt() == null))) {
      throw new IllegalArgumentException("INVALID_EXCUSAL_TIME");
    }
    if (request.date().isBefore(plan.startsOn()) || endDate.isAfter(plan.endsOn())) {
      throw new IllegalArgumentException("ATTENDANCE_DAY_LOCKED_OR_UNPLANNED");
    }
    var lessons = lessons(plan, lock);
    var now = now();
    if (!retained(plan, now)) {
      throw new IllegalArgumentException("ATTENDANCE_DAY_LOCKED_OR_UNPLANNED");
    }
    var deadlineId =
        lock ? deletionDates.getOrCreate(plan.endsOn()).id() : deletionDates.findId(plan.endsOn());
    var account = accounting.findAccount(request.studentId(), request.classId(), lock).orElse(null);
    // Nach dem Warten auf die Sperren gilt die aktuelle Zeit
    now = now();
    if (account == null || !retained(plan, now)) {
      throw new IllegalArgumentException("ATTENDANCE_DAY_LOCKED_OR_UNPLANNED");
    }
    var history = history(plan, account, deadlineId, now, lock);
    var planned =
        plannedByDate(request.studentId(), request.date(), endDate, berlinDate(now), lock);
    var reason =
        request.reason() == null || request.reason().isBlank() ? null : request.reason().strip();
    var bookings = new ArrayList<ExcusalBooking>();
    boolean scheduled = false;
    for (var date = request.date(); !date.isAfter(endDate); date = date.plusDays(1)) {
      var daySlots = lessons.on(date);
      if (daySlots.isEmpty()) {
        continue;
      }
      scheduled = true;
      if (date.isBefore(berlinDate(account.createdAt()))
          || !date.isAfter(history.resetDay())
          || hasOverlappingSlots(daySlots)) {
        throw new IllegalArgumentException("ATTENDANCE_DAY_LOCKED_OR_UNPLANNED");
      }
      var attendance = history.attendances().get(date);
      var day =
          new Day(
              plan,
              account,
              date,
              deadlineId,
              daySlots,
              attendance,
              history.dayAudits(attendance),
              planned.getOrDefault(date, List.of()),
              now);
      var start =
          timed
              ? berlinTime(date, request.startsAt(), "INVALID_EXCUSAL_TIME")
              : teachingTime(date, daySlots.getFirst().startsAt());
      var end =
          timed
              ? berlinTime(date, request.endsAt(), "INVALID_EXCUSAL_TIME")
              : teachingTime(date, daySlots.getLast().endsAt());
      if (!start.isBefore(end) || (timed && end.isAfter(now))) {
        throw new IllegalArgumentException("INVALID_EXCUSAL_TIME");
      }
      var change =
          new Change(
              AuditEventType.TIMED_EXCUSAL,
              null,
              null,
              start,
              actor.id(),
              null,
              new ExcusalWindow(end, status, reason));
      // Eine ganztägige Vormerkung zeigt die Wirkung bis zum Ende ihres Zeitraums
      boolean pending = end.isAfter(now);
      var through = pending ? end : now;
      var timeline = day.timeline();
      var before = calculate(date, daySlots, timeline, through);
      var afterTimeline =
          includePlannedStatuses(projectChanges(day, List.of(change)), day.plannedStatuses());
      var after = calculate(date, daySlots, afterTimeline, through);
      if (before.unexcusedSeconds() > after.unexcusedSeconds()) {
        bookings.add(
            new ExcusalBooking(
                day,
                change,
                new ExcusalDay(
                    date,
                    pending,
                    fullDay(day, timeline, before, through).status(),
                    fullDay(day, afterTimeline, after, through).status(),
                    before.unexcused() - after.unexcused(),
                    after.excused() - before.excused())));
      }
    }
    if (!scheduled) {
      throw new IllegalArgumentException("ATTENDANCE_DAY_LOCKED_OR_UNPLANNED");
    }
    return bookings;
  }

  private static ExcusalImpact excusalImpact(List<ExcusalBooking> bookings) {
    var days = bookings.stream().map(ExcusalBooking::impact).toList();
    return new ExcusalImpact(
        days.stream().mapToLong(ExcusalDay::unexcusedRemoved).sum(),
        days.stream().mapToLong(ExcusalDay::excusedAdded).sum(),
        days);
  }

  /** Liefert den Tagesstatus und die unentschuldigten Fehlminuten einer zugänglichen Klasse */
  @Transactional(readOnly = true)
  public List<DailyStudent> readDay(Long classId, LocalDate date) {
    authorization.requireClassAccess(classId, authorization.currentStaff());
    var now = now();
    var today = berlinDate(now);
    if (date == null || date.isAfter(today)) {
      throw new IllegalArgumentException("INVALID_ATTENDANCE_DATE");
    }
    var slots = retainedLessons(readPlan(classId), now).on(date);
    var audits =
        accounting.findClassDayAudits(classId, date, date, today).getOrDefault(date, Map.of());
    var plannedStatuses =
        accounting.findClassPlannedStatuses(classId, date, date, today).stream()
            .collect(Collectors.groupingBy(PlannedStatus::studentId));
    List<DailyStudent> result = new ArrayList<>();
    for (var student : students.findAttendanceStudents(classId)) {
      var day =
          readStudentDay(
              date,
              now,
              slots,
              student,
              audits.getOrDefault(student.id(), List.of()),
              plannedStatuses.getOrDefault(student.id(), List.of()));
      if (day != null) {
        result.add(day);
      }
    }
    return result;
  }

  /** Liest den zugeordneten Blockplan mit Tagesdetails je Unterrichtsblock und aktuellen Konten */
  @Transactional(readOnly = true)
  public List<StudentExport> readExport(Map<Long, List<Long>> selection) {
    var actor = authorization.currentStaff();
    var accessible = classes.findAccessible(actor.id(), actor.administrator());
    var accessibleIds = accessible.stream().map(ClassData::id).collect(Collectors.toSet());
    if (!accessibleIds.containsAll(selection.keySet())) {
      throw new AccessDeniedException("CLASS_ACCESS_DENIED");
    }
    var now = now();
    List<StudentExport> result = new ArrayList<>();
    for (var schoolClass : accessible) {
      var selected = selection.get(schoolClass.id());
      if (selected == null) {
        continue;
      }
      var classId = schoolClass.id();
      var ids = Set.copyOf(selected);
      var roster =
          students.findAttendanceStudents(classId).stream()
              .filter(student -> ids.isEmpty() || ids.contains(student.id()))
              .toList();
      if (!ids.isEmpty() && ids.size() != roster.size()) {
        throw new IllegalArgumentException("INVALID_EXPORT_SELECTION");
      }

      var plan = readPlan(classId);
      if (!retained(plan, now)) {
        throw new IllegalArgumentException("NO_EXPORT_BLOCK_DATA");
      }
      var blocks = exportBlocks(lessons(plan, false), roster, now);
      for (var student : students.findByClassId(classId)) {
        if (ids.isEmpty() || ids.contains(student.id())) {
          result.add(
              new StudentExport(
                  schoolClass.classCode(),
                  student.firstName(),
                  student.lastName(),
                  student.unexcusedMinutes(),
                  student.excusedMinutes(),
                  student.unexcusedHours(),
                  student.excusedHours(),
                  student.unexcusedDays(),
                  student.excusedDays(),
                  plan.startsOn(),
                  plan.endsOn(),
                  blocks.getOrDefault(student.id(), List.of())));
        }
      }
    }
    return result;
  }

  private Map<Long, List<ExportBlock>> exportBlocks(
      ClassLessons lessons, List<AttendanceStudent> roster, LocalDateTime now) {
    if (lessons.periods().isEmpty() || roster.isEmpty()) {
      return Map.of();
    }
    var today = berlinDate(now);
    var plan = lessons.plan();
    var end = plan.endsOn().isBefore(today) ? plan.endsOn() : today;
    var audits = accounting.findClassDayAudits(plan.classId(), plan.startsOn(), end, today);
    var plannedStatuses =
        accounting.findClassPlannedStatuses(plan.classId(), plan.startsOn(), end, today).stream()
            .collect(
                Collectors.groupingBy(
                    PlannedStatus::date, Collectors.groupingBy(PlannedStatus::studentId)));
    Map<Long, List<ExportBlock>> blocks = new HashMap<>();
    for (var period : lessons.periods()) {
      Map<Long, List<ExportDay>> days = new HashMap<>();
      for (var date = period.startsOn();
          !date.isAfter(period.endsOn()) && !date.isAfter(end);
          date = date.plusDays(1)) {
        var daySlots = lessons.on(date);
        var dayAudits = audits.getOrDefault(date, Map.of());
        var dayStatuses = plannedStatuses.getOrDefault(date, Map.of());
        for (var student : roster) {
          var day =
              readStudentDay(
                  date,
                  now,
                  daySlots,
                  student,
                  dayAudits.getOrDefault(student.id(), List.of()),
                  dayStatuses.getOrDefault(student.id(), List.of()));
          if (day != null) {
            days.computeIfAbsent(student.id(), id -> new ArrayList<>())
                .add(
                    new ExportDay(
                        date, day.status(), day.unexcusedMinutes(), day.excusedMinutes()));
          }
        }
      }
      for (var student : roster) {
        blocks
            .computeIfAbsent(student.id(), id -> new ArrayList<>())
            .add(
                new ExportBlock(
                    period.startsOn(),
                    period.endsOn(),
                    days.getOrDefault(student.id(), List.of())));
      }
    }
    return blocks;
  }

  /** Enthält die Tageswerte für den CSV-Export */
  public record ExportDay(
      LocalDate date, AttendanceStatus status, long unexcusedMinutes, long excusedMinutes) {}

  /** Enthält einen Unterrichtsblock mit den bisherigen Tageswerten */
  public record ExportBlock(LocalDate startsOn, LocalDate endsOn, List<ExportDay> days) {}

  /** Enthält die aktuellen Konten und die Unterrichtsblöcke des zugeordneten Blockplans */
  public record StudentExport(
      String classCode,
      String firstName,
      String lastName,
      int unexcusedMinutes,
      int excusedMinutes,
      int unexcusedHours,
      int excusedHours,
      int unexcusedDays,
      int excusedDays,
      LocalDate planStartsOn,
      LocalDate planEndsOn,
      List<ExportBlock> blocks) {}

  /**
   * Beschreibt den Tag eines Schülers für Live-Anwesenheit und Export. Liefert null, wenn für ihn
   * an diesem Tag weder Unterricht geplant noch etwas gebucht ist
   */
  private static DailyStudent readStudentDay(
      LocalDate date,
      LocalDateTime now,
      List<Slot> slots,
      AttendanceStudent student,
      List<Audit> audits,
      List<PlannedStatus> plannedStatuses) {
    var dayAudits = withoutRevokedExcusals(audits);
    boolean planned = !slots.isEmpty() && !date.isBefore(berlinDate(student.createdAt()));
    if (!planned && dayAudits.isEmpty()) {
      return null;
    }
    var timeline = includePlannedStatuses(dayAudits, plannedStatuses);
    var contribution = planned ? calculate(date, slots, timeline, now) : null;
    var full = planned ? fullAbsenceStatus(date, slots, timeline, contribution, now) : null;
    long manual = manualAbsenceMinutes(dayAudits);
    var status = statusAt(timeline, now);
    boolean present = wasPresent(dayAudits);
    if (full == AttendanceStatus.ENTSCHULDIGT && !excused(status)) {
      status = displayedExcusal(timeline, slots, date, now, full);
    } else if (status == AttendanceStatus.ABWESEND) {
      status =
          present ? AttendanceStatus.ANWESEND : displayedExcusal(timeline, slots, date, now, full);
    }
    return new DailyStudent(
        student.id(),
        student.firstName(),
        student.lastName(),
        status,
        planned ? contribution.unexcused() + manual : bookedUnexcused(dayAudits),
        present,
        full,
        manual,
        planned ? contribution.excused() : bookedExcused(dayAudits),
        planned && canMarkAbsent(dayAudits),
        student.birthDate());
  }

  /**
   * Zeigt für einen abwesenden Schüler eine wirksame Entschuldigung an. Eine ganztägige Korrektur
   * endet mit der letzten Stunde und bleibt danach sichtbar
   */
  private static AttendanceStatus displayedExcusal(
      List<Audit> timeline,
      List<Slot> slots,
      LocalDate date,
      LocalDateTime now,
      AttendanceStatus full) {
    var endOfLessons = slots.isEmpty() ? now : teachingTime(date, slots.getLast().endsAt());
    var at =
        full == AttendanceStatus.ENTSCHULDIGT && !endOfLessons.isAfter(now)
            ? endOfLessons.minusSeconds(1)
            : now;
    return timeline.stream()
        .filter(
            audit ->
                audit.excusalEndsAt() != null
                    && !audit.occurredAt().isAfter(at)
                    && audit.excusalEndsAt().isAfter(at))
        .max(Comparator.comparing(Audit::id))
        .map(AttendanceAccountingService::excusalStatus)
        .orElseGet(
            () -> {
              var status = statusAt(timeline, at);
              return excused(status) ? status : AttendanceStatus.ABWESEND;
            });
  }

  /** Liefert den Status einer befristeten Entschuldigung; Altbestand gilt als ENTSCHULDIGT */
  private static AttendanceStatus excusalStatus(Audit excusal) {
    return excusal.excusalStatus() == null
        ? AttendanceStatus.ENTSCHULDIGT
        : excusal.excusalStatus();
  }

  /** Liefert vergangene Berliner Tagesdaten der Woche eines autorisierten Schülers */
  @Transactional(readOnly = true)
  public HistoryWeek readWeek(Long studentId, LocalDate date) {
    var classId = requireStudentClassAccess(studentId, authorization.currentStaff());
    var now = now();
    var today = berlinDate(now);
    if (date.isAfter(lastPreviewDate(today))) {
      throw new IllegalArgumentException("INVALID_ATTENDANCE_DATE");
    }
    var joined = joinedOn(studentId, classId);
    var lessons = retainedLessons(readPlan(classId), now);
    var weekStart = date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
    var weekEnd = weekStart.plusDays(6);
    var audits = accounting.findStudentDayAudits(studentId, weekStart, weekEnd, today);
    var fullAbsences = accounting.findFullAbsences(studentId, weekStart, weekEnd, today);
    var plannedStatuses = plannedByDate(studentId, weekStart, weekEnd, today, false);
    var manualEntries = accounting.findManualEntries(studentId, weekStart, weekEnd, today);
    var resetDay =
        accounting.latestResetAt(studentId).map(TimeConfig::berlinDate).orElse(LocalDate.MIN);
    var days = new ArrayList<HistoryDay>();
    for (var day = weekStart; !day.isAfter(weekEnd); day = day.plusDays(1)) {
      var dayPlans = plannedStatuses.getOrDefault(day, List.of());
      var dayAudits = withoutRevokedExcusals(audits.getOrDefault(day, List.of()));
      var excusals =
          dayAudits.stream()
              .filter(audit -> audit.excusalEndsAt() != null)
              .sorted(Comparator.comparing(Audit::occurredAt))
              .map(ExcusalView::from)
              .toList();
      var entries = effectiveManualEntries(manualEntries.getOrDefault(day, List.of()));
      var slots = day.isBefore(joined) ? List.<Slot>of() : lessons.on(day);
      if (hasOverlappingSlots(slots)) {
        slots = List.of();
      }
      boolean past = day.isBefore(today);
      boolean elapsedToday = day.equals(today) && lessonsStarted(day, slots, now);
      boolean lessonsRemaining = !slots.isEmpty() && !lessonsOver(day, slots, now);
      boolean unlocked = day.isAfter(resetDay);
      boolean canPlanStatus = unlocked && !past && lessonsRemaining;
      // Dieselben Bedingungen wie lockEditableDay für einen auch ganz ausgefallenen Tag
      boolean canRevokeExcusals =
          openDay(day, joined, resetDay, lessons, true)
              && !hasOverlappingSlots(lessons.on(day))
              && hasExcusals(dayAudits, dayPlans);
      var preview =
          past
              ? List.<PlannedStatusView>of()
              : dayPlans.stream().map(PlannedStatusView::from).toList();
      if (!past && !elapsedToday) {
        days.add(
            AttendanceHistory.upcoming(
                day,
                slots,
                dayAudits,
                canPlanStatus,
                preview,
                excusals,
                entries,
                canRevokeExcusals));
        continue;
      }
      // Nach der letzten Stunde ist der heutige Tag wie ein vergangener bearbeitbar. Ein noch
      // laufender Unterrichtstag liefert den Zwischenstand bis jetzt
      boolean finished = past || lessonsOver(day, slots, now);
      var timeline = slots.isEmpty() ? dayAudits : includePlannedStatuses(dayAudits, dayPlans);
      days.add(
          AttendanceHistory.describe(
              day,
              slots,
              timeline,
              now,
              finished && unlocked,
              unlocked && !slots.isEmpty(),
              canPlanStatus,
              elapsedToday && lessonsRemaining,
              preview,
              fullAbsences.get(day),
              excusals,
              entries,
              canRevokeExcusals));
    }
    return new HistoryWeek(weekStart, weekEnd, days);
  }

  /**
   * Liefert je Kalendertag, ob Unterricht geplant ist und ob Fehlminuten angefallen sind. Der
   * Zeitraum umfasst höchstens 93 Tage. Künftige Tage gelten nie als Fehltag, der heutige Tag zählt
   * mit dem Zwischenstand bis jetzt
   */
  @Transactional(readOnly = true)
  public List<CalendarDay> readCalendar(Long studentId, LocalDate from, LocalDate to) {
    var classId = requireStudentClassAccess(studentId, authorization.currentStaff());
    if (from == null
        || to == null
        || to.isBefore(from)
        || ChronoUnit.DAYS.between(from, to) >= 93) {
      throw new IllegalArgumentException("INVALID_ATTENDANCE_DATE");
    }
    var now = now();
    var today = berlinDate(now);
    var joined = joinedOn(studentId, classId);
    var lessons = retainedLessons(readPlan(classId), now);
    var audits = accounting.findStudentDayAudits(studentId, from, to, today);
    var plannedStatuses = plannedByDate(studentId, from, to, today, false);
    var days = new ArrayList<CalendarDay>();
    for (var date = from; !date.isAfter(to); date = date.plusDays(1)) {
      var daySlots = lessons.on(date);
      var dayAudits = withoutRevokedExcusals(audits.getOrDefault(date, List.of()));
      boolean unexcusedAbsence = false;
      boolean excusedAbsence = false;
      if (!date.isAfter(today)) {
        if (daySlots.isEmpty() || hasOverlappingSlots(daySlots) || date.isBefore(joined)) {
          unexcusedAbsence = bookedUnexcused(dayAudits) > 0;
          excusedAbsence = bookedExcused(dayAudits) > 0;
        } else {
          var timeline =
              includePlannedStatuses(dayAudits, plannedStatuses.getOrDefault(date, List.of()));
          var minutes = calculate(date, daySlots, timeline, now);
          unexcusedAbsence = minutes.unexcused() + manualAbsenceMinutes(dayAudits) > 0;
          excusedAbsence = minutes.excused() > 0;
        }
      }
      days.add(new CalendarDay(date, !daySlots.isEmpty(), unexcusedAbsence, excusedAbsence));
    }
    return days;
  }

  /** Liefert den Berliner Tag der Schüleranlage in der angegebenen Klasse */
  private LocalDate joinedOn(Long studentId, Long classId) {
    return students
        .findCreatedAt(studentId, classId)
        .map(TimeConfig::berlinDate)
        .orElseThrow(() -> new IllegalArgumentException("STUDENT_NOT_FOUND"));
  }

  /** Liest den aktuellen Plan der Klasse ohne Sperre */
  private ClassPlan readPlan(Long classId) {
    return classes
        .findPlan(classId, false)
        .orElseThrow(() -> new IllegalArgumentException("CLASS_NOT_FOUND"));
  }

  /** Ein Kalendertag des Schülerprofils mit Unterrichts- und Fehlzeitkennzeichen */
  public record CalendarDay(
      LocalDate date, boolean lessonDay, boolean unexcusedAbsence, boolean excusedAbsence) {}

  /** Enthält die Tage einer Woche von Montag bis Sonntag */
  public record HistoryWeek(LocalDate startsOn, LocalDate endsOn, List<HistoryDay> days) {}

  /**
   * Ein Tag der Wochenhistorie. Fehlminuten sind null, solange der Tag noch nicht begonnen hat. Die
   * can-Felder sagen, welche Korrekturen die Oberfläche anbieten darf
   */
  public record HistoryDay(
      LocalDate date,
      Long unexcusedMinutes,
      Long excusedMinutes,
      Long lateMinutes,
      boolean didNotArrive,
      AbsenceLevel absenceLevel,
      boolean canExcuseOpenAbsences,
      boolean editable,
      long manualAbsenceMinutes,
      boolean canCorrectStatus,
      boolean canPlanStatus,
      List<PlannedStatusView> plannedStatuses,
      AttendanceStatus fullAbsence,
      boolean wasPresent,
      boolean canBookMinutes,
      List<ExcusalView> excusals,
      long plannedMinutes,
      boolean interim,
      boolean canMarkAbsent,
      List<ManualAbsenceEntry> manualAbsenceEntries,
      long manualAbsenceLimit,
      boolean canRevokeExcusals) {
    /** Ein Tag ohne Unterricht und ohne Buchungen */
    static HistoryDay empty(
        LocalDate date, List<ExcusalView> excusals, List<ManualAbsenceEntry> entries) {
      return new HistoryDay(
          date, null, null, null, false, null, false, false, 0, false, false, List.of(), null,
          false, false, excusals, 0, false, false, entries, 0, false);
    }
  }

  /** Behält nur die Buchungen nach der letzten Rücknahme des Tages */
  private static List<ManualAbsenceEntry> effectiveManualEntries(List<ManualAbsenceEntry> entries) {
    var effective = new ArrayList<ManualAbsenceEntry>();
    for (var entry : entries) {
      if (entry.minutes() < 0) {
        effective.clear();
      } else if (entry.minutes() > 0) {
        effective.add(entry);
      }
    }
    return effective;
  }

  /** Nennt die Schüler der Klasse mit wirksamen händischen Fehlminuten an diesem Tag */
  @Transactional(readOnly = true)
  public List<ManualAbsence> findManualAbsences(Long classId, LocalDate date) {
    authorization.requireClassAccess(classId, authorization.currentStaff());
    return accounting.findManualAbsences(classId, date, berlinDate(now()));
  }

  /** Eine befristete Entschuldigung mit Berliner Uhrzeiten */
  public record ExcusalView(
      LocalTime startsAt, LocalTime endsAt, AttendanceStatus status, String reason) {
    private static ExcusalView from(Audit audit) {
      return new ExcusalView(
          inBerlin(audit.occurredAt()).toLocalTime(),
          inBerlin(audit.excusalEndsAt()).toLocalTime(),
          excusalStatus(audit),
          audit.excusalReason());
    }
  }

  /** Eine Vormerkung mit Berliner Uhrzeiten */
  public record PlannedStatusView(LocalTime startsAt, LocalTime endsAt, AttendanceStatus status) {
    private static PlannedStatusView from(PlannedStatus planned) {
      return new PlannedStatusView(
          inBerlin(planned.start()).toLocalTime(),
          inBerlin(planned.end()).toLocalTime(),
          planned.status());
    }
  }

  private Map<LocalDate, List<PlannedStatus>> plannedByDate(
      Long studentId, LocalDate from, LocalDate through, LocalDate today, boolean lock) {
    return accounting.findPlannedStatuses(studentId, from, through, today, lock).stream()
        .collect(Collectors.groupingBy(PlannedStatus::date));
  }

  /** Unterscheidet ganz und teilweise unentschuldigt versäumte Tage */
  public enum AbsenceLevel {
    FULL,
    PARTIAL
  }

  /**
   * Ermittelt die zugängliche Klasse, deren Slot am heutigen Berliner Tag gerade läuft. Ohne
   * laufenden Slot gilt die Klasse mit dem nächsten heutigen Slot, sonst keine Klasse. Haben
   * mehrere Klassen gleichzeitig Unterricht, etwa bei Administratoren, gewinnt die niedrigste
   * Klassen-ID. Klassen mit planfremder Blockzuordnung werden protokolliert und übersprungen
   */
  @Transactional(readOnly = true)
  public CurrentClass findCurrentClass() {
    var actor = authorization.currentStaff();
    var now = now();
    var berlin = inBerlin(now);
    var today = berlin.toLocalDate();
    var time = berlin.toLocalTime();
    var serverTime = now.toInstant(ZoneOffset.UTC);
    Long nextClassId = null;
    LocalTime nextStart = null;
    var accessible =
        classes.findAccessible(actor.id(), actor.administrator()).stream()
            .sorted(Comparator.comparing(ClassData::id))
            .toList();
    for (var schoolClass : accessible) {
      var plan = classes.findPlan(schoolClass.id(), false).orElse(null);
      if (plan == null) {
        continue;
      }
      List<Slot> slots;
      try {
        slots = retainedLessons(plan, now).on(today);
      } catch (InvalidClassBlockAssignmentException dataProblem) {
        LOG.warn("CURRENT_CLASS_SKIPPED_INVALID_BLOCK_ASSIGNMENT classId={}", schoolClass.id());
        continue;
      }
      for (var slot : slots) {
        if (!time.isBefore(slot.startsAt()) && time.isBefore(slot.endsAt())) {
          return new CurrentClass(schoolClass.id(), serverTime);
        }
        if (slot.startsAt().isAfter(time)
            && (nextStart == null || slot.startsAt().isBefore(nextStart))) {
          nextStart = slot.startsAt();
          nextClassId = schoolClass.id();
        }
      }
    }
    return new CurrentClass(nextClassId, serverTime);
  }

  /**
   * Enthält die vorausgewählte Klasse oder null und die Serverzeit, an der die Ansicht Tag und
   * Uhrzeit unabhängig von der Browseruhr ausrichtet
   */
  public record CurrentClass(Long classId, Instant serverTime) {}

  /** Liefert die gültigen Unterrichtszeiten der gewählten Berliner Schulwoche */
  @Transactional(readOnly = true)
  public ClassWeek readClassWeek(Long classId, LocalDate date) {
    authorization.requireClassAccess(classId, authorization.currentStaff());
    var plan = readPlan(classId);
    var lessons = lessons(plan, false);
    var monday = date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
    var days = new TreeMap<LocalDate, List<Slot>>();
    var cancelled = new TreeMap<LocalDate, List<LocalTime>>();
    for (int index = 0; index < 5; index++) {
      var day = monday.plusDays(index);
      var daySlots = lessons.scheduledOn(day);
      days.put(day, daySlots);
      cancelled.put(
          day,
          daySlots.stream()
              .filter(slot -> lessons.cancelled(day, slot))
              .map(Slot::startsAt)
              .toList());
    }
    return new ClassWeek(plan.timetableId(), days, cancelled);
  }

  /**
   * Enthält die Unterrichtszeiten der Woche einschließlich ausgefallener Stunden. cancelled nennt
   * je Tag die Anfangszeiten der ausgefallenen Unterrichtszeiten
   */
  public record ClassWeek(
      Long timetableId,
      Map<LocalDate, List<Slot>> days,
      Map<LocalDate, List<LocalTime>> cancelled) {}

  /**
   * Markiert die Unterrichtszeit eines Tages, die um startsAt beginnt, als ausgefallen. Ohne
   * startsAt fallen alle Unterrichtszeiten des Tages aus. Bereits gebuchte Fehlminuten der Klasse
   * werden für diesen Tag neu abgerechnet. Liefert false, wenn alles schon ausgefallen war
   */
  @Transactional
  public boolean cancelLessons(Long classId, LocalDate date, LocalTime startsAt) {
    return changeCancellations(classId, date, startsAt, true);
  }

  /** Nimmt den Unterrichtsausfall zurück und rechnet den Tag der Klasse neu ab */
  @Transactional
  public boolean restoreLessons(Long classId, LocalDate date, LocalTime startsAt) {
    return changeCancellations(classId, date, startsAt, false);
  }

  private boolean changeCancellations(
      Long classId, LocalDate date, LocalTime startsAt, boolean cancel) {
    var actor = authorization.currentStaff();
    authorization.requireClassAccess(classId, actor);
    if (date == null) {
      throw new IllegalArgumentException("INVALID_LESSON_CANCELLATION");
    }
    var plan =
        classes
            .lockPlan(classId)
            .orElseThrow(() -> new IllegalArgumentException("CLASS_NOT_FOUND"));
    var now = now();
    var lessons = lessons(plan, true);
    var targets =
        lessons.scheduledOn(date).stream()
            .filter(slot -> startsAt == null || slot.startsAt().equals(startsAt))
            .toList();
    // Ein Ausfall gilt für jede Stunde, mit der sich seine gespeicherte Zeitspanne überschneidet
    var recorded =
        lessons.cancellations().stream()
            .filter(
                cancellation ->
                    cancellation.date().equals(date)
                        && (startsAt == null
                            || cancellation.startsAt().equals(startsAt)
                            || targets.stream()
                                .anyMatch(slot -> ClassLessons.cancels(cancellation, date, slot))))
            .toList();
    List<Slot> added = List.of();
    if (cancel) {
      if (targets.isEmpty()) {
        throw new IllegalArgumentException("INVALID_LESSON_CANCELLATION");
      }
      added =
          targets.stream()
              .filter(
                  slot ->
                      recorded.stream().noneMatch(known -> ClassLessons.cancels(known, date, slot)))
              .toList();
      if (added.isEmpty()) {
        return false;
      }
    } else if (recorded.isEmpty()) {
      return false;
    }
    // Abgelaufene Aufbewahrung, ein anderer Blockplan oder ein Kontenreset sperren den Tag
    if (!retained(plan, now) || date.isBefore(plan.startsOn()) || date.isAfter(plan.endsOn())) {
      throw new IllegalArgumentException("ATTENDANCE_DAY_LOCKED_OR_UNPLANNED");
    }
    var deadlineId = deletionDates.getOrCreate(plan.endsOn()).id();
    var accounts = accounting.lockAccounts(classId);
    var histories = new ArrayList<History>();
    for (var account : accounts) {
      var history = history(plan, account, deadlineId, now);
      if (!date.isAfter(history.resetDay())) {
        throw new IllegalArgumentException("ATTENDANCE_DAY_LOCKED_OR_UNPLANNED");
      }
      histories.add(history);
    }
    if (cancel) {
      for (var slot : added) {
        accounting.insertCancellation(
            classId, plan.planId(), date, slot.startsAt(), slot.endsAt(), actor.id(), now);
      }
    } else {
      for (var cancellation : recorded) {
        accounting.deleteCancellation(classId, plan.planId(), date, cancellation.startsAt());
      }
    }
    var today = berlinDate(now);
    if (date.isAfter(today)) {
      return true;
    }
    // Nach der Änderung zählen die neu geladenen Ausfälle
    var daySlots = lessons(plan, true).on(date);
    // Ein ganz ausgefallener Tag kann beim Tagesabschluss ohne Buchung geblieben sein
    boolean bookMissingAttendance = !cancel && lessonsOver(date, daySlots, now);
    for (int index = 0; index < accounts.size(); index++) {
      var account = accounts.get(index);
      var history = histories.get(index);
      var attendance = history.attendances().get(date);
      if (attendance == null
          && (!bookMissingAttendance || date.isBefore(berlinDate(account.createdAt())))) {
        continue;
      }
      reconcile(
          new Day(
              plan,
              account,
              date,
              deadlineId,
              daySlots,
              attendance,
              history.dayAudits(attendance),
              accounting.findPlannedStatuses(account.id(), date, date, today, true),
              now),
          new Change(
              AuditEventType.LESSON_CANCELLATION, null, null, dayStart(date), actor.id(), null));
    }
    return true;
  }

  /** Lädt Blöcke, Unterrichtszeiten und Ausfälle der Klasse, bei lock mit Lesesperren */
  private ClassLessons lessons(ClassPlan plan, boolean lock) {
    var periods = accounting.findPeriods(plan.classId(), lock);
    if (periods.stream().anyMatch(period -> !period.planId().equals(plan.planId()))) {
      throw new InvalidClassBlockAssignmentException();
    }
    return new ClassLessons(
        plan,
        periods,
        accounting.findSlots(plan.timetableId(), lock),
        accounting.findCancellations(plan.classId(), plan.planId()));
  }

  /**
   * Lädt den Unterricht ohne Sperren. Nach Ablauf der Aufbewahrungsfrist des Plans gibt es keinen
   */
  private ClassLessons retainedLessons(ClassPlan plan, LocalDateTime now) {
    return retained(plan, now) ? lessons(plan, false) : ClassLessons.none(plan);
  }

  /** Enthält sichtbare Schülerdaten mit Tagesstatus und unentschuldigten Fehlminuten des Tages */
  public record DailyStudent(
      Long studentId,
      String firstName,
      String lastName,
      AttendanceStatus status,
      long unexcusedMinutes,
      boolean wasPresent,
      AttendanceStatus fullAbsence,
      long manualAbsenceMinutes,
      long excusedMinutes,
      boolean canMarkAbsent,
      LocalDate birthDate) {}

  /**
   * Rechnet beendete geplante Unterrichtstage je Schüler ab, je Klasse in einer eigenen
   * Transaktion. Fehler einer Klasse verhindern die übrigen Klassen nicht. Der Rückgabewert zählt
   * Tagesanwesenheiten, für die eine neue Buchung entstanden ist
   */
  public int closeDueDays() {
    int changed = 0;
    for (Long classId : accounting.findClassesToClose(berlinDate(now()))) {
      try {
        changed +=
            transactions.execute(
                transaction -> {
                  var plan = classes.lockPlan(classId).orElse(null);
                  if (plan == null || !retained(plan, now())) {
                    return 0;
                  }
                  var deadline = deletionDates.getOrCreate(plan.endsOn());
                  var accounts = accounting.lockAccounts(classId);
                  return completeDays(plan, accounts, deadline.id(), now());
                });
      } catch (RuntimeException failure) {
        LOG.error(
            "DAILY_CLOSE_CLASS_FAILED classId={} type={}",
            classId,
            failure.getClass().getSimpleName());
      }
    }
    return changed;
  }

  /**
   * Rechnet geplante Tage ab, deren letzter Slot bereits beendet ist, und zählt neue
   * Tagesbuchungen. Der Aufrufer muss Klasse, Löschdatum und Schüler in derselben Transaktion
   * gesperrt haben
   */
  int completeDays(ClassPlan plan, List<Account> accounts, Long deletionDateId, LocalDateTime now) {
    if (!retained(plan, now)) {
      return 0;
    }
    var lessons = lessons(plan, true);
    var today = berlinDate(now);
    var end = plan.endsOn().isBefore(today) ? plan.endsOn() : today;
    int changed = 0;
    for (Account original : accounts) {
      var history = history(plan, original, deletionDateId, now);
      var account = original;
      var start = firstAccountingDate(plan, account, history.resetDay());
      var planned = plannedByDate(account.id(), start, end, today, true);
      for (var date = start; !date.isAfter(end); date = date.plusDays(1)) {
        var daySlots = lessons.on(date);
        if (!lessonsOver(date, daySlots, now)) {
          continue;
        }
        var attendance = history.attendances().get(date);
        var day =
            new Day(
                plan,
                account,
                date,
                deletionDateId,
                daySlots,
                attendance,
                history.dayAudits(attendance),
                planned.getOrDefault(date, List.of()),
                now);
        var lastEnd = teachingTime(date, daySlots.getLast().endsAt());
        var booked =
            reconcile(day, new Change(AuditEventType.DAILY_CLOSE, null, null, lastEnd, null, null));
        account = booked.account();
        if (booked.changed()) {
          changed++;
        }
      }
    }
    return changed;
  }

  /**
   * Lädt und sperrt die Abrechnungsdaten eines geplanten Schülertags. Die Sperre verhindert, dass
   * parallele Transaktionen dieselben Daten gleichzeitig ändern. Liefert null, wenn der Schüler
   * fehlt, der Tag ungeplant ist, die Aufbewahrungsfrist abgelaufen ist oder der Tag vor der
   * Schüleranlage beziehungsweise am oder vor dem letzten Berliner Kontenreset-Tag liegt. Mit
   * withoutLessons genügt ein geplanter Blocktag, dessen Unterricht vollständig ausgefallen ist.
   */
  private Day lockDay(Long studentId, LocalDate date, boolean withoutLessons) {
    var classId = students.findClassId(studentId, false).orElse(null);
    if (classId == null) {
      return null;
    }
    var plan = classes.lockPlan(classId).orElse(null);
    if (plan == null
        || !retained(plan, now())
        || date.isBefore(plan.startsOn())
        || date.isAfter(plan.endsOn())) {
      return null;
    }
    var deadline = deletionDates.getOrCreate(plan.endsOn());
    var account = accounting.findAccount(studentId, classId, true).orElse(null);
    // Nach dem Warten auf die Sperren gilt die aktuelle Zeit
    var now = now();
    if (account == null || !retained(plan, now) || date.isBefore(berlinDate(account.createdAt()))) {
      return null;
    }
    var history = history(plan, account, deadline.id(), now);
    if (!date.isAfter(history.resetDay())) {
      return null;
    }
    var lessons = lessons(plan, true);
    // Prüft Beitritt und Reset erneut, damit die Wochenansicht dieselbe Regel nutzt
    if (!openDay(
        date, berlinDate(account.createdAt()), history.resetDay(), lessons, withoutLessons)) {
      return null;
    }
    var slots = lessons.on(date);
    var attendance = history.attendances().get(date);
    return new Day(
        plan,
        account,
        date,
        deadline.id(),
        slots,
        attendance,
        history.dayAudits(attendance),
        accounting.findPlannedStatuses(studentId, date, date, berlinDate(now), true),
        now);
  }

  /**
   * Prüft, ob ein Tag für Korrekturen offen ist: ab dem Beitritt, nach dem letzten Kontenreset und
   * mit stattfindendem Unterricht oder, mit withoutLessons, in einem zugeordneten Block
   */
  private static boolean openDay(
      LocalDate date,
      LocalDate joined,
      LocalDate resetDay,
      ClassLessons lessons,
      boolean withoutLessons) {
    return !date.isBefore(joined)
        && date.isAfter(resetDay)
        && (!lessons.on(date).isEmpty() || (withoutLessons && lessons.inBlock(date)));
  }

  /** Prüft, ob ein Tag Entschuldigungen oder Vormerkungen hat, die sich zurücknehmen lassen */
  private static boolean hasExcusals(List<Audit> audits, List<PlannedStatus> plannedStatuses) {
    return !plannedStatuses.isEmpty() || audits.stream().anyMatch(AttendanceCalculation::isExcusal);
  }

  private Booking reconcile(Day day, Change change) {
    return reconcile(day, List.of(change), null);
  }

  /**
   * Berechnet beide Fehlminutensummen des Tages und zieht die bereits protokollierten Summen ab.
   * Nur diese Differenzen werden auf die Konten gebucht. Ein Statuswechsel wird auch ohne
   * Minutenänderung protokolliert. Ohne Status- oder Minutenänderung entsteht keine Buchung.
   * Händische Minuten bucht manual unverändert, ohne den übrigen Tag neu zu berechnen
   */
  private Booking reconcile(Day day, List<Change> changes, ManualBooking manual) {
    var events = projectChanges(day, changes);
    var timeline = includePlannedStatuses(events, day.plannedStatuses());
    var target = calculate(day.date(), day.slots(), timeline, day.now());
    var previous = day.attendance() == null ? FullDay.NONE : day.attendance().fullDay();
    long manualMinutes = manualAbsenceMinutes(day.audits());
    FullDay full;
    int unexcusedDelta;
    int excusedDelta;
    if (manual == null) {
      full = includingManualMinutes(fullDay(day, timeline, target, day.now()), manualMinutes);
      unexcusedDelta =
          Math.toIntExact(target.unexcused() + manualMinutes - bookedUnexcused(day.audits()));
      excusedDelta = Math.toIntExact(target.excused() - bookedExcused(day.audits()));
    } else {
      full = includingManualMinutes(previous, manual.minutes());
      unexcusedDelta = manual.minutes();
      excusedDelta = 0;
    }
    if (events.size() == day.audits().size() && unexcusedDelta == 0 && excusedDelta == 0) {
      if (full.equals(previous)) {
        return new Booking(day.account(), false);
      }
      if (day.attendance() != null) {
        accounting.updateFullDay(day.account().id(), day.attendance().id(), previous, full);
        return new Booking(day.account(), false);
      }
    }
    var account =
        new Account(
            day.account().id(),
            Math.addExact(day.account().unexcused(), unexcusedDelta),
            Math.addExact(day.account().excused(), excusedDelta),
            day.account().createdAt());
    if (account.unexcused() < 0 || account.excused() < 0) {
      throw new IllegalStateException("INVALID_MINUTE_ACCOUNT");
    }
    var status = statusAt(events, day.now());
    var attendanceId =
        day.attendance() == null
            ? accounting.insertAttendance(account.id(), day.date(), status, day.now())
            : day.attendance().id();
    for (var change : changes) {
      // Die Minutendeltas stehen am letzten Protokoll der Buchung
      boolean last = change == changes.getLast();
      var entry =
          audit(
              day, change, null, attendanceId, last ? unexcusedDelta : 0, last ? excusedDelta : 0);
      accounting.insertAudit(
          account.id(),
          attendanceId,
          entry,
          change.staffId(),
          change.terminalId(),
          day.now(),
          manual == null ? null : manual.requestId(),
          manual == null ? null : manual.note());
    }
    accounting.updateTotals(account, attendanceId, status, day.now());
    if (!full.equals(previous)) {
      accounting.updateFullDay(account.id(), attendanceId, previous, full);
    }
    return new Booking(account, true);
  }

  /** Händische Minuten sind unentschuldigt und gehen nur in einem unentschuldigten Fehltag auf */
  private static FullDay includingManualMinutes(FullDay day, long minutes) {
    return day.status() != AttendanceStatus.ABWESEND || minutes == 0
        ? day
        : new FullDay(
            day.status(), Math.toIntExact(day.unexcusedMinutes() + minutes), day.excusedMinutes());
  }

  private static FullDay fullDay(
      Day day, List<Audit> timeline, Contribution contribution, LocalDateTime through) {
    var status = fullAbsenceStatus(day.date(), day.slots(), timeline, contribution, through);
    return status == null
        ? FullDay.NONE
        : new FullDay(
            status,
            Math.toIntExact(contribution.unexcused()),
            Math.toIntExact(contribution.excused()));
  }

  /** Ergänzt die Protokolle des Tages um die Änderungen; ihre vorläufige ID ordnet sie zuletzt */
  private static List<Audit> projectChanges(Day day, List<Change> changes) {
    var events = new ArrayList<>(day.audits());
    for (var change : changes) {
      if (change.before() != change.after()
          || change.excusal() != null
          || change.type() == AuditEventType.EXCUSAL_REVOCATION) {
        events.add(audit(day, change, Long.MAX_VALUE, null, 0, 0));
      }
    }
    return events;
  }

  private static Audit audit(
      Day day, Change change, Long id, Long attendanceId, int unexcusedDelta, int excusedDelta) {
    boolean statusChange = change.before() != change.after();
    var excusal = change.excusal();
    return new Audit(
        id,
        attendanceId,
        day.deletionDateId(),
        change.type(),
        change.at(),
        excusal == null ? null : excusal.end(),
        excusal == null ? null : excusal.status(),
        excusal == null ? null : excusal.reason(),
        statusChange ? change.after() : null,
        unexcusedDelta,
        excusedDelta,
        statusChange ? change.before() : null);
  }

  /**
   * Prüft, ob ein Zeitpunkt angegeben ist, keine Sekundenbruchteile hat und nicht in der Zukunft
   * liegt
   */
  private boolean validTime(Instant time) {
    return time != null && time.getNano() == 0 && !time.isAfter(clock.instant());
  }

  /** Liefert die aktuelle UTC-Zeit auf ganze Sekunden gekürzt */
  private LocalDateTime now() {
    return utc(clock.instant().truncatedTo(ChronoUnit.SECONDS));
  }

  /**
   * Prüft, ob der aktuelle Berliner Tag vor dem Löschdatum sechs Kalendermonate nach Planende liegt
   */
  private static boolean retained(ClassPlan plan, LocalDateTime now) {
    return berlinDate(now).isBefore(plan.endsOn().plusMonths(6));
  }

  /**
   * Ermittelt den späteren Tag aus Planbeginn und dem Berliner Datum der Anlage des
   * Schülerdatensatzes. Gab es einen Kontenreset, beginnt die Abrechnung frühestens am Folgetag des
   * Resets
   */
  private static LocalDate firstAccountingDate(
      ClassPlan plan, Account account, LocalDate resetDay) {
    var start = plan.startsOn();
    var joined = berlinDate(account.createdAt());
    if (joined.isAfter(start)) {
      start = joined;
    }
    if (!resetDay.isBefore(start)) {
      start = resetDay.plusDays(1);
    }
    return start;
  }

  private History history(ClassPlan plan, Account account, Long deletionDateId, LocalDateTime now) {
    return history(plan, account, deletionDateId, now, true);
  }

  /**
   * Prüft die Anwesenheiten und Protokolle des aktuellen Plans gegen die Konten. Der letzte Reset
   * dieses Plans sperrt seinen Berliner Tag und alle früheren Tage des Plans
   */
  private History history(
      ClassPlan plan, Account account, Long deletionDateId, LocalDateTime now, boolean lock) {
    var attendances =
        accounting.findAttendances(account.id(), lock).stream()
            .filter(
                day -> !day.date().isBefore(plan.startsOn()) && !day.date().isAfter(plan.endsOn()))
            .toList();
    var attendanceIds = attendances.stream().map(DayAttendance::id).collect(Collectors.toSet());
    var audits =
        accounting.findAudits(account.id(), lock).stream()
            .filter(
                audit ->
                    audit.attendanceId() == null
                        ? deletionDateId != null && deletionDateId.equals(audit.deletionDateId())
                        : attendanceIds.contains(audit.attendanceId()))
            .toList();
    if (audits.stream()
        .anyMatch(
            audit ->
                // Vorgemerkte Entschuldigungen und ihre Rücknahme dürfen in der Zukunft liegen
                audit.type() != AuditEventType.TIMED_EXCUSAL
                    && audit.type() != AuditEventType.EXCUSAL_REVOCATION
                    && audit.occurredAt().isAfter(now))) {
      throw new IllegalStateException("INVALID_ATTENDANCE_HISTORY");
    }
    if (audits.stream()
        .anyMatch(
            audit ->
                (audit.status() == null) != (audit.oldStatus() == null)
                    || (audit.status() != null && audit.status() == audit.oldStatus()))) {
      throw new IllegalStateException("CLASS_NOT_FULLY_ACCOUNTED");
    }
    var reset =
        audits.stream()
            .filter(audit -> audit.type() == AuditEventType.ACCOUNT_RESET)
            .max(Comparator.comparing(Audit::id));
    long resetId = reset.map(Audit::id).orElse(0L);
    LocalDate resetDay = reset.map(audit -> berlinDate(audit.occurredAt())).orElse(LocalDate.MIN);
    var sinceReset = audits.stream().filter(audit -> audit.id() > resetId).toList();
    if (sinceReset.stream().anyMatch(audit -> !attendanceIds.contains(audit.attendanceId()))) {
      throw new IllegalStateException("CLASS_NOT_FULLY_ACCOUNTED");
    }
    if (account.unexcused() < 0
        || account.excused() < 0
        || account.unexcused() != bookedUnexcused(sinceReset)
        || account.excused() != bookedExcused(sinceReset)) {
      throw new IllegalStateException("CLASS_NOT_FULLY_ACCOUNTED");
    }
    var byDate = attendances.stream().collect(Collectors.toMap(DayAttendance::date, day -> day));
    var byAttendance =
        audits.stream()
            .filter(audit -> audit.attendanceId() != null)
            .collect(Collectors.groupingBy(Audit::attendanceId));
    byAttendance.replaceAll((id, dayAudits) -> withoutRevokedExcusals(dayAudits));
    for (var attendance : attendances) {
      var dayAudits = byAttendance.getOrDefault(attendance.id(), List.of());
      if (!attendance.date().isAfter(resetDay)
          && dayAudits.stream().anyMatch(audit -> audit.id() > resetId)) {
        throw new IllegalStateException("RESET_DAY_LOCKED");
      }
      if (dayAudits.isEmpty() || attendance.status() != statusAt(dayAudits, now)) {
        throw new IllegalStateException("CLASS_NOT_FULLY_ACCOUNTED");
      }
    }
    return new History(byDate, byAttendance, resetDay);
  }

  /**
   * Prüft nach Ende der heutigen Slots die Konten und Tagesabrechnung. Nach Ablauf der
   * Aufbewahrungsfrist entfällt die Prüfung der Historie. Der Aufrufer hält die Sperren für Klasse,
   * Löschdatum und Schüler
   */
  void requireFullyAccounted(
      ClassPlan plan, List<Account> accounts, Long deletionDateId, LocalDateTime now) {
    var lessons = lessons(plan, true);
    var today = berlinDate(now);
    if (accounts.stream().anyMatch(account -> account.unexcused() < 0 || account.excused() < 0)) {
      throw new IllegalStateException("CLASS_NOT_FULLY_ACCOUNTED");
    }
    if (!retained(plan, now)) {
      return;
    }
    for (Account account : accounts) {
      // history prüft bereits Tagesstatus und Konten; hier zählt der Abgleich jedes Tages
      var history = history(plan, account, deletionDateId, now);
      var start = firstAccountingDate(plan, account, history.resetDay());
      var planned = plannedByDate(account.id(), start, today, today, true);
      for (var date = start; !date.isAfter(today); date = date.plusDays(1)) {
        var attendance = history.attendances().get(date);
        var dayAudits = history.dayAudits(attendance);
        var timeline = includePlannedStatuses(dayAudits, planned.getOrDefault(date, List.of()));
        var target = calculate(date, lessons.on(date), timeline, now);
        if (target.unexcused() + manualAbsenceMinutes(dayAudits) != bookedUnexcused(dayAudits)
            || target.excused() != bookedExcused(dayAudits)) {
          throw new IllegalStateException("CLASS_NOT_FULLY_ACCOUNTED");
        }
      }
    }
  }

  /**
   * Verweigert den Vorgang, solange ein geplanter Slot des heutigen Berliner Tages noch nicht
   * beendet ist
   */
  void requireNoRemainingSlots(ClassPlan plan, LocalDateTime now) {
    var berlinNow = inBerlin(now);
    if (lessons(plan, true).on(berlinNow.toLocalDate()).stream()
        .anyMatch(slot -> slot.endsAt().isAfter(berlinNow.toLocalTime()))) {
      throw new IllegalStateException("CLASS_HAS_REMAINING_SLOTS");
    }
  }

  /**
   * Wandelt eine eindeutige, sekundengenaue Berliner Uhrzeit des Tages in UTC um. Sonst wird der
   * Fehlercode geworfen, etwa für eine Uhrzeit in der Zeitumstellung
   */
  private static LocalDateTime berlinTime(LocalDate date, LocalTime time, String invalidCode) {
    if (time == null || time.getNano() != 0) {
      throw new IllegalArgumentException(invalidCode);
    }
    var local = date.atTime(time);
    var offsets = BERLIN.getRules().getValidOffsets(local);
    if (offsets.size() != 1) {
      throw new IllegalArgumentException(invalidCode);
    }
    return utc(local.toInstant(offsets.getFirst()));
  }

  /**
   * Enthält Tagesanwesenheiten, deren Änderungsprotokolle und den Berliner Tag des letzten
   * Kontenresets
   */
  private record History(
      Map<LocalDate, DayAttendance> attendances,
      Map<Long, List<Audit>> byAttendance,
      LocalDate resetDay) {
    /** Liefert die Protokolle einer Tagesanwesenheit oder eine leere Liste */
    List<Audit> dayAudits(DayAttendance attendance) {
      return attendance == null ? List.of() : byAttendance.getOrDefault(attendance.id(), List.of());
    }
  }

  /** Bündelt die gesperrten Abrechnungsdaten eines Schülers für einen Tag */
  private record Day(
      ClassPlan plan,
      Account account,
      LocalDate date,
      Long deletionDateId,
      List<Slot> slots,
      DayAttendance attendance,
      List<Audit> audits,
      List<PlannedStatus> plannedStatuses,
      LocalDateTime now) {
    /** Liefert die Protokolle des Tages zusammen mit seinen Vormerkungen */
    List<Audit> timeline() {
      return includePlannedStatuses(audits, plannedStatuses);
    }

    Day withAccount(Account updated) {
      return new Day(
          plan, updated, date, deletionDateId, slots, attendance, audits, plannedStatuses, now);
    }

    /** Liefert den Tag ohne seine Entschuldigungen und Vormerkungen, wie nach deren Rücknahme */
    Day withoutDayExcusals() {
      return new Day(
          plan,
          account,
          date,
          deletionDateId,
          slots,
          attendance,
          withoutExcusals(audits),
          List.of(),
          now);
    }
  }

  /**
   * Beschreibt das auslösende Ereignis mit vorherigem und neuem Status, UTC-Zeit und optionalem
   * Akteur. Bei reinen Minutenbuchungen können beide Statuswerte null sein
   */
  private record Change(
      AuditEventType type,
      AttendanceStatus before,
      AttendanceStatus after,
      LocalDateTime at,
      Long staffId,
      Integer terminalId,
      ExcusalWindow excusal) {
    Change(
        AuditEventType type,
        AttendanceStatus before,
        AttendanceStatus after,
        LocalDateTime at,
        Long staffId,
        Integer terminalId) {
      this(type, before, after, at, staffId, terminalId, null);
    }
  }

  /** Enthält Ende, Status und Grund einer befristeten Entschuldigung */
  private record ExcusalWindow(LocalDateTime end, AttendanceStatus status, String reason) {}

  /** Enthält händisch gebuchte Minuten, die Auftrags-ID und den Vermerk */
  private record ManualBooking(int minutes, UUID requestId, String note) {}

  /**
   * Enthält die resultierenden Fehlminutenkonten und gibt an, ob ein Änderungsprotokoll geschrieben
   * wurde
   */
  private record Booking(Account account, boolean changed) {}
}
