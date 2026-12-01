package de.feswiesbaden.attendance.service;

import de.feswiesbaden.attendance.repository.AttendanceAccountingRepository.Cancellation;
import de.feswiesbaden.attendance.repository.AttendanceAccountingRepository.Period;
import de.feswiesbaden.attendance.repository.AttendanceAccountingRepository.Slot;
import de.feswiesbaden.attendance.repository.SchoolClassRepository.ClassPlan;
import java.time.LocalDate;
import java.util.List;

/**
 * Enthält den Unterricht einer Klasse im aktuellen Blockplan: die zugeordneten Blöcke, die
 * Unterrichtszeiten ihres Stundenplans und die eingetragenen Ausfälle
 */
record ClassLessons(
    ClassPlan plan, List<Period> periods, List<Slot> slots, List<Cancellation> cancellations) {

  /** Liefert eine Klasse ohne Unterricht, etwa nach Ablauf der Aufbewahrungsfrist ihres Plans */
  static ClassLessons none(ClassPlan plan) {
    return new ClassLessons(plan, List.of(), List.of(), List.of());
  }

  /** Prüft, ob der Tag im Plan und einschließlich der Grenzen in einem zugeordneten Block liegt */
  boolean inBlock(LocalDate date) {
    return !date.isBefore(plan.startsOn())
        && !date.isAfter(plan.endsOn())
        && periods.stream()
            .anyMatch(
                period -> !date.isBefore(period.startsOn()) && !date.isAfter(period.endsOn()));
  }

  /** Liefert die nach Beginn sortierten Slots des Tages einschließlich ausgefallener Stunden */
  List<Slot> scheduledOn(LocalDate date) {
    if (!inBlock(date)) {
      return List.of();
    }
    return slots.stream().filter(slot -> slot.occursOn(date)).toList();
  }

  /**
   * Liefert die stattfindenden Slots des Tages; ausgefallene Stunden zählen nicht als Unterricht
   */
  List<Slot> on(LocalDate date) {
    return scheduledOn(date).stream().filter(slot -> !cancelled(date, slot)).toList();
  }

  /** Prüft, ob ein eingetragener Ausfall den Slot am Datum betrifft */
  boolean cancelled(LocalDate date, Slot slot) {
    return cancellations.stream().anyMatch(cancellation -> cancels(cancellation, date, slot));
  }

  /**
   * Prüft, ob sich der Ausfall am Datum zeitlich mit dem Slot überschneidet. So gilt er auch nach
   * einer späteren Verschiebung der Stunde
   */
  static boolean cancels(Cancellation cancellation, LocalDate date, Slot slot) {
    return cancellation.date().equals(date)
        && cancellation.startsAt().isBefore(slot.endsAt())
        && cancellation.endsAt().isAfter(slot.startsAt());
  }
}
