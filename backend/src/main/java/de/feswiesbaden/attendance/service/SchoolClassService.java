package de.feswiesbaden.attendance.service;

import de.feswiesbaden.attendance.repository.AttendanceAccountingRepository;
import de.feswiesbaden.attendance.repository.BlockPlanRepository;
import de.feswiesbaden.attendance.repository.SchoolClassRepository;
import de.feswiesbaden.attendance.repository.SchoolClassRepository.ClassOptions;
import de.feswiesbaden.attendance.repository.SchoolClassRepository.ClassPlan;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Verwaltet Klassen: berechtigte Klassenlisten, Anlage, Änderung und Löschung, Kontenresets,
 * Planwechsel und Blockzuordnungen
 */
@Service
public class SchoolClassService {
  private final SchoolClassRepository classes;

  private final StaffAuthorization authorization;

  private final AttendanceAccountingRepository accounting;

  private final AttendanceAccountingService attendance;

  private final DeletionDateService deletionDates;

  private final RetentionService retention;

  private final Clock clock;

  private final BlockPlanRepository blockPlans;

  private final TimetableService timetables;

  public SchoolClassService(
      SchoolClassRepository classes,
      StaffAuthorization authorization,
      AttendanceAccountingRepository accounting,
      AttendanceAccountingService attendance,
      DeletionDateService deletionDates,
      RetentionService retention,
      Clock clock,
      BlockPlanRepository blockPlans,
      TimetableService timetables) {
    this.classes = classes;
    this.authorization = authorization;
    this.accounting = accounting;
    this.attendance = attendance;
    this.deletionDates = deletionDates;
    this.retention = retention;
    this.clock = clock;
    this.blockPlans = blockPlans;
    this.timetables = timetables;
  }

  /** Liefert die für den angemeldeten Mitarbeiter zugänglichen Klassen */
  @Transactional(readOnly = true)
  public List<ClassView> list() {
    var actor = authorization.currentStaff();
    return classes.findAccessible(actor.id(), actor.administrator()).stream()
        .map(
            schoolClass ->
                new ClassView(
                    schoolClass.id(),
                    schoolClass.classCode(),
                    schoolClass.classTeacherId(),
                    schoolClass.blockPlanId(),
                    schoolClass.timetableId()))
        .toList();
  }

  /** Liefert jedem Mitarbeiter die Blockpläne und Stundenpläne zur Auswahl für eine neue Klasse */
  @Transactional(readOnly = true)
  public ClassOptions options() {
    authorization.currentStaff();
    return classes.options();
  }

  /** Prüft die Klassendaten und weist anlegende Lehrkräfte selbst als Klassenleitung zu */
  @Transactional
  public Long create(String classCode, Long classTeacherId, Long blockPlanId, Long timetableId) {
    var actor = authorization.currentStaff();
    if (!actor.administrator()) {
      if (classTeacherId != null && !classTeacherId.equals(actor.id())) {
        throw new AccessDeniedException("CLASS_TEACHER_ASSIGNMENT_DENIED");
      }
      classTeacherId = actor.id();
    }
    if (classCode == null
        || classCode.isBlank()
        || classCode.strip().length() > 30
        || !classes.hasTeacher(classTeacherId)
        || !classes.hasBlockPlan(blockPlanId)
        || !classes.hasTimetable(timetableId)) {
      throw new IllegalArgumentException("INVALID_CLASS");
    }
    try {
      return classes.insert(classCode.strip(), classTeacherId, blockPlanId, timetableId);
    } catch (DuplicateKeyException conflict) {
      throw new IllegalArgumentException("CLASS_CODE_ALREADY_EXISTS");
    }
  }

  /**
   * Ändert als Administrator Klassenkürzel und Klassenleitung. Eine fehlende Klasse oder ein
   * Mitarbeiter ohne Rolle LEHRKRAFT wird als nicht gefunden gemeldet. Länge und Pflichtangaben
   * prüft der Controller
   */
  @Transactional
  public void update(Long classId, String classCode, Long classTeacherId) {
    authorization.requireAdministrator();
    if (classes.updateClass(classId, classCode.strip(), classTeacherId) == 0) {
      throw new IllegalArgumentException("MASTER_DATA_NOT_FOUND");
    }
  }

  /**
   * Löscht als Administrator eine Klasse ohne Schüler samt Lehr- und Blockzuordnungen. Blockpläne,
   * Blöcke und Stundenpläne bleiben erhalten
   */
  @Transactional
  public void delete(Long classId) {
    authorization.requireAdministrator();
    if (classes.lockClassTeacher(classId).isEmpty()) {
      throw new IllegalArgumentException("MASTER_DATA_NOT_FOUND");
    }
    if (classes.hasStudents(classId)) {
      throw new IllegalStateException("CLASS_HAS_STUDENTS");
    }
    classes.deleteEmptyClass(classId);
  }

  /**
   * Setzt als Administrator beide Fehlminutenkonten aller Klassenschüler zurück. Offene
   * Tagesabrechnungen werden vorher nachgeholt. Noch laufende oder spätere heutige Slots verhindern
   * den Reset. Jeder Schüler erhält ein ACCOUNT_RESET-Protokoll, auch bei leeren Konten. Der
   * Rückgabewert ist die Zahl der zurückgesetzten Schüler. Eine leere Klasse liefert 0
   */
  @Transactional
  public int resetAccounts(Long classId, Long expectedPlanId) {
    var actor = authorization.requireAdministrator();
    return resetAccounts(lockExpectedPlan(classId, expectedPlanId), actor.id(), false);
  }

  private int resetAccounts(ClassPlan plan, Long actorId, boolean requireStudents) {
    var deadline = deletionDates.getOrCreate(plan.endsOn());
    var accounts = accounting.lockAccounts(plan.classId());
    if (accounts.isEmpty()) {
      if (requireStudents) {
        throw new IllegalStateException("CLASS_HAS_NO_STUDENTS");
      }
      return 0;
    }
    var now =
        LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC).truncatedTo(ChronoUnit.SECONDS);
    attendance.requireNoRemainingSlots(plan, now);
    if (attendance.completeDays(plan, accounts, deadline.getId(), now) > 0) {
      accounts = accounting.lockAccounts(plan.classId());
    }
    attendance.requireFullyAccounted(plan, accounts, deadline.getId(), now);
    for (var account : accounts) {
      accounting.reset(account, actorId, deadline.getId(), now);
    }
    var today = AttendanceAccountingService.berlinDate(now);
    if (!today.isBefore(deadline.getDeleteAfter())) {
      retention.deleteDueAccountResets(plan.classId(), deadline.getId(), today);
    }
    return accounts.size();
  }

  /**
   * Setzt als Administrator oder zuständige Klassenleitung nach Ende des bisherigen Plans und
   * seiner Blöcke die Konten zurück und aktiviert den Folgeplan in derselben Transaktion
   */
  @Transactional
  public void changeBlockPlan(Long classId, Long expectedPlanId, Long nextPlanId) {
    var actor = authorization.currentStaff();
    authorization.requireClassManagement(classId, actor);
    var plan = lockExpectedPlan(classId, expectedPlanId);
    var now = LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
    var today = AttendanceAccountingService.berlinDate(now);
    if (!today.isAfter(plan.endsOn()) || blockPlans.hasUnfinishedBlocks(plan.planId(), today)) {
      throw new IllegalStateException("CURRENT_PLAN_NOT_FINISHED");
    }
    var nextPlan =
        blockPlans
            .lockPlanDates(nextPlanId)
            .orElseThrow(() -> new IllegalArgumentException("BLOCK_PLAN_NOT_FOUND"));
    if (!nextPlan.startsOn().isAfter(plan.endsOn())) {
      throw new IllegalArgumentException("NEXT_PLAN_OVERLAPS_CURRENT_PLAN");
    }
    if (nextPlan.endsOn().isBefore(today)) {
      throw new IllegalArgumentException("NEXT_PLAN_FINISHED");
    }
    resetAccounts(plan, actor.id(), true);
    classes.replacePlan(classId, nextPlanId);
  }

  /**
   * Ordnet der Klasse einen Blockzeitraum zu. Der Block muss zum aktuellen Blockplan der Klasse
   * gehören, darf sich nicht mit dem Block einer anderen Klasse mit demselben Stundenplan
   * überschneiden und keinen Raum verwenden, den eine gleichzeitig aktive Klasse belegt
   */
  // SERIALIZABLE, damit parallele Planungsänderungen die Konfliktprüfung nicht umgehen
  @Transactional(isolation = Isolation.SERIALIZABLE)
  public void assignBlock(Long classId, Long blockAssignmentId) {
    authorization.requireAdministrator();
    var plan =
        classes
            .lockPlan(classId)
            .orElseThrow(() -> new IllegalArgumentException("CLASS_NOT_FOUND"));
    var block =
        blockPlans
            .lockBlockAssignment(blockAssignmentId)
            .orElseThrow(() -> new IllegalArgumentException("BLOCK_ASSIGNMENT_NOT_FOUND"));
    if (!block.blockPlanId().equals(plan.planId())) {
      throw new IllegalArgumentException("BLOCK_ASSIGNMENT_BELONGS_TO_ANOTHER_PLAN");
    }
    // Vor der Raumprüfung, da eine geteilte Stundenplannutzung sonst als Raumkonflikt erscheint
    for (var other : classes.findPeriodsByTimetable(plan.timetableId())) {
      if (!other.classId().equals(classId) && other.overlaps(block.startsOn(), block.endsOn())) {
        throw new IllegalStateException("TIMETABLE_REUSE_NOT_ALLOWED");
      }
    }
    timetables.requireRoomAvailable(
        classId, plan.timetableId(), block.startsOn(), block.endsOn(), null);
    try {
      classes.insertClassBlockAssignment(classId, blockAssignmentId);
    } catch (DuplicateKeyException duplicate) {
      throw new IllegalStateException("BLOCK_ALREADY_ASSIGNED");
    }
  }

  /**
   * Sperrt Klasse und aktuellen Blockplan und vergleicht dessen ID mit der vom Aufrufer erwarteten
   * ID
   */
  private ClassPlan lockExpectedPlan(Long classId, Long expectedPlanId) {
    var plan =
        classes
            .lockPlan(classId)
            .orElseThrow(() -> new IllegalArgumentException("CLASS_NOT_FOUND"));
    if (!plan.planId().equals(expectedPlanId)) {
      throw new IllegalStateException("CLASS_PLAN_CHANGED");
    }
    return plan;
  }

  /** Enthält die sichtbaren Klassendaten mit Klassenleitung und Planverweisen */
  public record ClassView(
      Long id, String classCode, Long classTeacherId, Long blockPlanId, Long timetableId) {}
}
