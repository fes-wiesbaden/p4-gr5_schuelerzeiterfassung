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
 * Verwaltet als Administrator Räume und Lehrkräfte. Doppelte Raumnummern oder Benutzernamen und
 * noch verwendete Datensätze meldet die Datenbank; der Controller antwortet darauf mit 409
 */
@Service
@Transactional
public class MasterDataService {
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
  public Long currentStaffId() {
    return authorization.currentStaff().id();
  }

  /** Liefert alle Lehrkräfte ohne Passwörter */
  public List<TeacherEntry> teachers() {
    authorization.requireAdministrator();
    return data.findTeachers();
  }

  /** Liefert alle Räume mit ihrem Terminal */
  public List<RoomEntry> rooms() {
    authorization.requireAdministrator();
    return data.findRooms();
  }

  /** Legt einen Raum an */
  public void createRoom(String roomNumber) {
    authorization.requireAdministrator();
    data.insertRoom(roomNumber.strip());
  }

  /** Ändert die Raumnummer */
  public void updateRoom(Long id, String roomNumber) {
    authorization.requireAdministrator();
    requireRow(data.updateRoom(id, roomNumber.strip()));
  }

  /** Löscht einen Raum, auf den kein Terminal und keine Unterrichtszeit mehr verweist */
  public void deleteRoom(Long id) {
    authorization.requireAdministrator();
    requireRow(data.deleteRoom(id));
  }

  /** Legt eine Lehrkraft mit Startpasswort an; der Vorname ist optional */
  public void createTeacher(String firstName, String lastName, String username, String password) {
    authorization.requireAdministrator();
    if (!hasPassword(password)) {
      throw new IllegalArgumentException("INVALID_TEACHER_PASSWORD");
    }
    data.insertTeacher(
        optional(firstName), lastName.strip(), username.strip(), passwords.encode(password));
  }

  /**
   * Ändert die Namen einer Lehrkraft. Ein angegebenes Passwort ersetzt das bisherige und beendet
   * die Sitzungen der Lehrkraft; ohne Passwort bleibt es unverändert
   */
  public void updateTeacher(Long id, String firstName, String lastName, String password) {
    authorization.requireAdministrator();
    boolean newPassword = password != null && !password.isBlank();
    if (newPassword && !hasPassword(password)) {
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
  public void deleteTeacher(Long id) {
    authorization.requireAdministrator();
    requireRow(data.deleteTeacher(id));
  }

  /** Verlangt ein nicht leeres Passwort, das BCrypt mit höchstens 72 Bytes vollständig prüft */
  private static boolean hasPassword(String password) {
    return password != null
        && !password.isBlank()
        && password.getBytes(StandardCharsets.UTF_8).length <= 72;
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
