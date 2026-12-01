package de.feswiesbaden.attendance.service;

import de.feswiesbaden.attendance.login.StaffPrincipal;
import de.feswiesbaden.attendance.repository.MasterDataRepository;
import de.feswiesbaden.attendance.repository.MasterDataRepository.RoomEntry;
import de.feswiesbaden.attendance.repository.MasterDataRepository.TeacherEntry;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.springframework.security.core.session.SessionInformation;
import org.springframework.security.core.session.SessionRegistry;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Verwaltet als Administrator Räume und Lehrkräfte und nennt jedem Mitarbeiter seine eigene ID.
 * Doppelte Raumnummern oder Benutzernamen und noch verwendete Datensätze meldet die Datenbank; der
 * Controller antwortet darauf mit 409
 */
@Service
public class MasterDataService {
  /** Kürzere Passwörter lassen sich zu leicht erraten */
  private static final int MIN_PASSWORD_LENGTH = 8;

  private final MasterDataRepository data;

  private final StaffAuthorization authorization;

  private final PasswordEncoder passwords;

  private final SessionRegistry sessions;

  public MasterDataService(
      MasterDataRepository data,
      StaffAuthorization authorization,
      PasswordEncoder passwords,
      SessionRegistry sessions) {
    this.data = data;
    this.authorization = authorization;
    this.passwords = passwords;
    this.sessions = sessions;
  }

  /** Liefert die ID des angemeldeten Mitarbeiters */
  @Transactional(readOnly = true)
  public Long currentStaffId() {
    return authorization.currentStaff().id();
  }

  /** Liefert alle Lehrkräfte ohne Passwörter */
  @Transactional(readOnly = true)
  public List<TeacherEntry> teachers() {
    authorization.requireAdministrator();
    return data.findTeachers();
  }

  /** Liefert alle Räume mit ihrem Terminal */
  @Transactional(readOnly = true)
  public List<RoomEntry> rooms() {
    authorization.requireAdministrator();
    return data.findRooms();
  }

  /** Legt einen Raum an */
  @Transactional
  public void createRoom(String roomNumber) {
    authorization.requireAdministrator();
    data.insertRoom(roomNumber(roomNumber));
  }

  /** Ändert die Raumnummer */
  @Transactional
  public void updateRoom(Long id, String roomNumber) {
    authorization.requireAdministrator();
    requireRow(data.updateRoom(id, roomNumber(roomNumber)));
  }

  /** Löscht einen Raum, auf den kein Terminal und keine Unterrichtszeit mehr verweist */
  @Transactional
  public void deleteRoom(Long id) {
    authorization.requireAdministrator();
    requireRow(data.deleteRoom(id));
  }

  /** Legt eine Lehrkraft mit Startpasswort an; der Vorname ist optional */
  @Transactional
  public void createTeacher(String firstName, String lastName, String username, String password) {
    authorization.requireAdministrator();
    if (!validPassword(password)) {
      throw new IllegalArgumentException("INVALID_TEACHER_PASSWORD");
    }
    data.insertTeacher(
        optional(firstName), lastName.strip(), username.strip(), passwords.encode(password));
  }

  /**
   * Ändert die Namen einer Lehrkraft. Ein angegebenes Passwort ersetzt das bisherige und beendet
   * die Sitzungen der Lehrkraft; ohne oder mit leerem Passwort bleibt es unverändert
   */
  @Transactional
  public void updateTeacher(Long id, String firstName, String lastName, String password) {
    authorization.requireAdministrator();
    boolean newPassword = password != null && !password.isEmpty();
    if (newPassword && !validPassword(password)) {
      throw new IllegalArgumentException("INVALID_TEACHER_PASSWORD");
    }
    requireRow(
        data.updateTeacher(
            id,
            optional(firstName),
            lastName.strip(),
            newPassword ? passwords.encode(password) : null));
    if (newPassword) {
      expireSessions(id);
    }
  }

  /** Löscht eine Lehrkraft, auf die keine Klasse und kein Protokolleintrag mehr verweist */
  @Transactional
  public void deleteTeacher(Long id) {
    authorization.requireAdministrator();
    requireRow(data.deleteTeacher(id));
  }

  /**
   * Verlangt mindestens 8 Zeichen, die nicht nur Leerzeichen sind, und höchstens 72 Bytes, die
   * BCrypt vollständig prüft
   */
  private static boolean validPassword(String password) {
    return password != null
        && !password.isBlank()
        && password.length() >= MIN_PASSWORD_LENGTH
        && password.getBytes(StandardCharsets.UTF_8).length <= 72;
  }

  /** Kürzt die Raumnummer und fasst Leerzeichen zusammen, damit keine fast gleichen entstehen */
  private static String roomNumber(String roomNumber) {
    return roomNumber.strip().replaceAll("\\s+", " ");
  }

  /** Speichert einen fehlenden Vornamen als leeren Text */
  private static String optional(String firstName) {
    return firstName == null ? "" : firstName.strip();
  }

  /** Beendet alle Sitzungen der Lehrkraft, damit das alte Passwort nicht weiter gilt */
  private void expireSessions(Long staffId) {
    for (Object principal : sessions.getAllPrincipals()) {
      if (principal instanceof StaffPrincipal staff && staffId.equals(staff.id())) {
        for (SessionInformation session : sessions.getAllSessions(principal, false)) {
          session.expireNow();
        }
      }
    }
  }

  private static void requireRow(int count) {
    if (count == 0) {
      throw new IllegalArgumentException("MASTER_DATA_NOT_FOUND");
    }
  }
}
