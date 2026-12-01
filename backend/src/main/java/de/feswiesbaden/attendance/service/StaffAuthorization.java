package de.feswiesbaden.attendance.service;

import de.feswiesbaden.attendance.login.StaffPrincipal;
import de.feswiesbaden.attendance.repository.SchoolClassRepository;
import de.feswiesbaden.attendance.repository.StaffAccessRepository;
import de.feswiesbaden.attendance.repository.StaffAccessRepository.StaffIdentity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

/**
 * Prüft Mitarbeiterrechte anhand der aktuell gespeicherten Rolle und Klassenzuordnung. Eine fremde
 * oder fehlende Klasse meldet CLASS_ACCESS_DENIED; die API antwortet darauf wie bei einem
 * unbekannten Datensatz mit 404
 */
@Component
class StaffAuthorization {
  private final StaffAccessRepository staff;

  private final SchoolClassRepository classes;

  StaffAuthorization(StaffAccessRepository staff, SchoolClassRepository classes) {
    this.staff = staff;
    this.classes = classes;
  }

  /** Liefert den angemeldeten Mitarbeiter mit seiner aktuell gespeicherten Rolle */
  StaffIdentity currentStaff() {
    var authentication = SecurityContextHolder.getContext().getAuthentication();
    if (authentication == null
        || !authentication.isAuthenticated()
        || !(authentication.getPrincipal() instanceof StaffPrincipal principal)) {
      throw new AccessDeniedException("STAFF_REQUIRED");
    }
    return staff
        .findById(principal.id())
        .orElseThrow(() -> new AccessDeniedException("STAFF_REQUIRED"));
  }

  /** Verlangt die aktuelle Administratorrolle und liefert den Mitarbeiter */
  StaffIdentity requireAdministrator() {
    var actor = currentStaff();
    if (!actor.administrator()) {
      throw new AccessDeniedException("ADMINISTRATOR_REQUIRED");
    }
    return actor;
  }

  /** Verlangt Zugriff über Administratorrolle, Klassenleitung oder Unterrichtszuordnung */
  void requireClassAccess(Long classId, StaffIdentity actor) {
    if (!classes.isAccessible(classId, actor.id(), actor.administrator())) {
      throw new AccessDeniedException("CLASS_ACCESS_DENIED");
    }
  }

  /**
   * Sperrt die Klasse und verlangt Administratorrechte oder die zugewiesene Klassenleitung. Eine
   * Lehrkraft, die die Klasse nur unterrichtet, erhält CLASS_MANAGEMENT_DENIED
   */
  void requireClassManagement(Long classId, StaffIdentity actor) {
    var classTeacher = classes.lockClassTeacher(classId);
    if (classTeacher.isEmpty()) {
      throw new AccessDeniedException("CLASS_ACCESS_DENIED");
    }
    if (actor.administrator() || classTeacher.get().equals(actor.id())) {
      return;
    }
    requireClassAccess(classId, actor);
    throw new AccessDeniedException("CLASS_MANAGEMENT_DENIED");
  }
}
