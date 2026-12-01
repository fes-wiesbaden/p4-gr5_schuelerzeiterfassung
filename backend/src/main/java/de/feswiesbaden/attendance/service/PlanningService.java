package de.feswiesbaden.attendance.service;

import de.feswiesbaden.attendance.repository.AttendanceAccountingRepository;
import de.feswiesbaden.attendance.repository.AttendanceAccountingRepository.ManualAbsence;
import de.feswiesbaden.attendance.repository.PlanningOverviewRepository;
import de.feswiesbaden.attendance.repository.PlanningOverviewRepository.PeriodRow;
import de.feswiesbaden.attendance.repository.PlanningOverviewRepository.RoomRow;
import de.feswiesbaden.attendance.repository.PlanningOverviewRepository.SlotRow;
import de.feswiesbaden.attendance.repository.PlanningOverviewRepository.TeacherRow;
import de.feswiesbaden.attendance.repository.SchoolClassRepository;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.Month;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Liefert Administratoren die vollständige Planungsübersicht. Wochenplan, Schuljahr und
 * Unterrichtsausfall einer Klasse stehen jeder Lehrkraft mit Zugriff auf die Klasse zur Verfügung
 */
@Service
public class PlanningService {
  private final PlanningOverviewRepository overview;

  private final SchoolClassRepository classes;

  private final StaffAuthorization authorization;

  private final AttendanceAccountingService attendance;

  private final AttendanceAccountingRepository accounting;

  public PlanningService(
      PlanningOverviewRepository overview,
      SchoolClassRepository classes,
      StaffAuthorization authorization,
      AttendanceAccountingService attendance,
      AttendanceAccountingRepository accounting) {
    this.overview = overview;
    this.classes = classes;
    this.authorization = authorization;
    this.attendance = attendance;
    this.accounting = accounting;
  }

  /**
   * Liefert Stundenpläne mit Slots, Blockpläne mit Blöcken und zugeordneten Klassen sowie Räume,
   * Klassen und Lehrkräfte. Das Löschdatum eines Blockplans wird wie beim Anlegen aus dessen Ende
   * berechnet
   */
  @Transactional(readOnly = true)
  public Overview read() {
    var actor = authorization.requireAdministrator();
    var periodsByTimetable = overview.findAllPeriods();
    Map<Long, List<SlotRow>> slotsByTimetable = new HashMap<>();
    for (var slot : overview.findSlots()) {
      slotsByTimetable.computeIfAbsent(slot.timetableId(), id -> new ArrayList<>()).add(slot);
    }
    var timetables = new ArrayList<TimetableView>();
    for (var timetable : overview.findTimetables()) {
      timetables.add(
          new TimetableView(
              timetable.id(),
              timetable.name(),
              slotsByTimetable.getOrDefault(timetable.id(), List.of()),
              periodsByTimetable.getOrDefault(timetable.id(), List.of())));
    }

    // Die Zuordnungen kommen nach Klassen-ID sortiert, die Blöcke je Plan chronologisch
    Map<Long, List<Long>> classesByBlock = new HashMap<>();
    for (var assignment : overview.findClassBlocks()) {
      classesByBlock
          .computeIfAbsent(assignment.blockId(), id -> new ArrayList<>())
          .add(assignment.classId());
    }
    Map<Long, List<BlockView>> blocksByPlan = new HashMap<>();
    for (var block : overview.findBlocks()) {
      blocksByPlan
          .computeIfAbsent(block.blockPlanId(), id -> new ArrayList<>())
          .add(
              new BlockView(
                  block.id(),
                  block.startsOn(),
                  block.endsOn(),
                  classesByBlock.getOrDefault(block.id(), List.of())));
    }
    var blockPlans = new ArrayList<BlockPlanView>();
    for (var plan : overview.findBlockPlans()) {
      blockPlans.add(
          new BlockPlanView(
              plan.id(),
              plan.name(),
              plan.startsOn(),
              plan.endsOn(),
              DeletionDateService.deletionDateFor(plan.endsOn()),
              blocksByPlan.getOrDefault(plan.id(), List.of())));
    }

    var classPlans = new ArrayList<ClassPlanView>();
    for (var schoolClass : classes.findAccessible(actor.id(), true)) {
      classPlans.add(
          new ClassPlanView(
              schoolClass.id(),
              schoolClass.classCode(),
              schoolClass.blockPlanId(),
              schoolClass.timetableId()));
    }
    var teachers = new ArrayList<TeacherRow>();
    for (var teacher : overview.findTeacherNames()) {
      teachers.add(teacher.option());
    }
    return new Overview(timetables, blockPlans, overview.findRooms(), classPlans, teachers);
  }

  /** Liefert die Unterrichtszeiten mit Raum, Fach und Lehrkraft einer zugänglichen Klasse */
  @Transactional(readOnly = true)
  public List<WeekDay> readWeek(Long classId, LocalDate date) {
    var week = attendance.readClassWeek(classId, date);
    var periods = overview.findPeriods(week.timetableId());
    Map<Long, String> rooms = new HashMap<>();
    for (var room : overview.findRooms()) {
      rooms.put(room.id(), room.roomNumber());
    }
    Map<Long, String> teachers = new HashMap<>();
    for (var teacher : overview.findSlotTeachers(week.timetableId())) {
      teachers.put(teacher.id(), teacher.name());
    }
    var days = new ArrayList<WeekDay>();
    for (var day : week.days().entrySet()) {
      var cancelled = week.cancelled().get(day.getKey());
      var lessons = new ArrayList<Lesson>();
      for (var slot : day.getValue()) {
        lessons.add(
            new Lesson(
                slot.startsAt(),
                slot.endsAt(),
                rooms.get(slot.roomId()),
                slot.subject(),
                // Ohne eingetragene Lehrkraft liefert get(null) null
                teachers.get(slot.teacherId()),
                cancelled.contains(slot.startsAt())));
      }
      days.add(new WeekDay(day.getKey(), lessons, periods));
    }
    return days;
  }

  /** Liefert Schuljahr und zugeordnete Unterrichtsblöcke einer zugänglichen Klasse */
  @Transactional(readOnly = true)
  public ClassSchedule readSchedule(Long classId) {
    authorization.requireClassAccess(classId, authorization.currentStaff());
    var plan =
        classes
            .findPlan(classId, false)
            .orElseThrow(() -> new IllegalArgumentException("CLASS_NOT_FOUND"));
    var blocks = new ArrayList<TeachingBlock>();
    for (var period : accounting.findPeriods(classId, false)) {
      if (period.planId().equals(plan.planId())) {
        blocks.add(new TeachingBlock(period.startsOn(), period.endsOn()));
      }
    }
    blocks.sort(Comparator.comparing(TeachingBlock::startsOn));
    return new ClassSchedule(schoolYearStartingIn(plan.startsOn()), blocks);
  }

  /** Liefert das Anfangsjahr des Schuljahrs (1. August bis 31. Juli), in dem das Datum liegt */
  private static int schoolYearStartingIn(LocalDate date) {
    return date.getMonthValue() < Month.AUGUST.getValue() ? date.getYear() - 1 : date.getYear();
  }

  /**
   * Markiert Unterrichtszeiten einer zugänglichen Klasse als ausgefallen und nennt in derselben
   * Transaktion die Schüler mit händischen Fehlminuten an diesem Tag
   */
  @Transactional
  public CancellationOutcome cancelLessons(Long classId, LocalDate date, LocalTime startsAt) {
    boolean changed = attendance.cancelLessons(classId, date, startsAt);
    return new CancellationOutcome(changed, attendance.findManualAbsences(classId, date));
  }

  /** Nimmt den Unterrichtsausfall einer zugänglichen Klasse zurück */
  public boolean restoreLessons(Long classId, LocalDate date, LocalTime startsAt) {
    return attendance.restoreLessons(classId, date, startsAt);
  }

  /**
   * Meldet, ob sich der Ausfall geändert hat, und nennt Schüler mit händischen Fehlminuten an dem
   * Tag. Diese Buchungen bleiben bestehen und müssen bei Bedarf einzeln entfernt werden
   */
  public record CancellationOutcome(boolean changed, List<ManualAbsence> manualAbsences) {}

  /** Enthält das Schuljahr und die Unterrichtsblöcke einer Klasse */
  public record ClassSchedule(int schoolYear, List<TeachingBlock> blocks) {}

  /** Enthält Beginn und Ende eines Unterrichtsblocks */
  public record TeachingBlock(LocalDate startsOn, LocalDate endsOn) {}

  /** Enthält die Unterrichtszeiten und das Stundenraster eines Schultags */
  public record WeekDay(LocalDate date, List<Lesson> lessons, List<PeriodRow> periods) {}

  /** Enthält eine Unterrichtszeit mit Raum, Fach, Lehrkraft und Ausfallkennzeichen */
  public record Lesson(
      LocalTime startsAt,
      LocalTime endsAt,
      String roomNumber,
      String subject,
      String teacherName,
      boolean cancelled) {}

  /** Enthält alle Daten der Planungsansicht */
  public record Overview(
      List<TimetableView> timetables,
      List<BlockPlanView> blockPlans,
      List<RoomRow> rooms,
      List<ClassPlanView> classes,
      List<TeacherRow> teachers) {}

  /** Enthält einen Stundenplan mit seinen Slots */
  public record TimetableView(Long id, String name, List<SlotRow> slots, List<PeriodRow> periods) {}

  /** Enthält Zeitraum, berechnetes Löschdatum und Blöcke eines Blockplans */
  public record BlockPlanView(
      Long id,
      String name,
      LocalDate startsOn,
      LocalDate endsOn,
      LocalDate deleteAfter,
      List<BlockView> blocks) {}

  /** Enthält einen Blockzeitraum und die IDs der zugeordneten Klassen */
  public record BlockView(Long id, LocalDate startsOn, LocalDate endsOn, List<Long> classIds) {}

  /** Enthält eine Klasse mit ihrem aktuellen Block- und Stundenplan */
  public record ClassPlanView(Long id, String classCode, Long blockPlanId, Long timetableId) {}
}
