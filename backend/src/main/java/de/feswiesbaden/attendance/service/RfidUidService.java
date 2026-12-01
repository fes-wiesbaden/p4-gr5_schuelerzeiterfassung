package de.feswiesbaden.attendance.service;

import de.feswiesbaden.attendance.repository.StudentRepository;
import de.feswiesbaden.attendance.repository.StudentRepository.RfidAssignment;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Verwaltet die Zuordnung von RFID-Karten zu Schülern */
@Service
public class RfidUidService {
  private static final Pattern UID = Pattern.compile("(?:[0-9A-F]{8}|[0-9A-F]{14}|[0-9A-F]{20})");

  private final StudentRepository students;

  private final StaffAuthorization authorization;

  public RfidUidService(StudentRepository students, StaffAuthorization authorization) {
    this.students = students;
    this.authorization = authorization;
  }

  /**
   * Liefert Lehrkräften die RFID-Kartenzuordnungen der Schüler ihrer zugänglichen Klassen. Es gilt
   * dieselbe Sichtbarkeit wie bei der Schülerliste
   */
  @Transactional(readOnly = true)
  public List<RfidAssignment> listForTeacher() {
    var actor = authorization.currentStaff();
    if (actor.administrator()) {
      throw new AccessDeniedException("TEACHER_REQUIRED");
    }
    return students.findRfidAssignments(actor.id());
  }

  /**
   * Verlangt Administratorrechte und eine UID aus 8, 14 oder 20 Hexzeichen. Sie wird ohne Ränder in
   * Großschreibung gespeichert. Gehört sie bereits einem anderen Schüler, wird die Zuordnung
   * abgelehnt
   */
  @Transactional
  public void assign(Long studentId, String uid) {
    authorization.requireAdministrator();
    String normalized = uid == null ? null : uid.strip().toUpperCase(Locale.ROOT);
    if (normalized == null || !UID.matcher(normalized).matches()) {
      throw new IllegalArgumentException("INVALID_RFID_UID");
    }
    update(studentId, normalized);
  }

  /** Entfernt die Kartenzuordnung nach Prüfung der Administratorrechte */
  @Transactional
  public void remove(Long studentId) {
    authorization.requireAdministrator();
    update(studentId, null);
  }

  /** Speichert die Zuordnung und meldet Fehler ohne die UID offenzulegen */
  private void update(Long studentId, String uid) {
    try {
      if (students.updateUid(studentId, uid) == 0) {
        throw new IllegalArgumentException("STUDENT_NOT_FOUND");
      }
    } catch (DuplicateKeyException conflict) {
      throw new IllegalArgumentException("RFID_UID_ALREADY_ASSIGNED");
    } catch (DataAccessException failure) {
      throw new IllegalStateException("RFID_UID_UPDATE_FAILED");
    }
  }
}
