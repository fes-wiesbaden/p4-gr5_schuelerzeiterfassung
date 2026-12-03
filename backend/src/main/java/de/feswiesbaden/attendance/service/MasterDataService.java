package de.feswiesbaden.attendance.service;

import de.feswiesbaden.attendance.login.StaffPrincipal;
import de.feswiesbaden.attendance.repository.MasterDataRepository;
import de.feswiesbaden.attendance.repository.MasterDataRepository.RoomEntry;
import de.feswiesbaden.attendance.repository.MasterDataRepository.TeacherEntry;
import de.feswiesbaden.attendance.repository.TerminalRepository;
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

  private final TerminalRepository terminals;

  private final StaffAuthorization authorization;

  private final PasswordEncoder passwords;

  private final SessionRegistry sessions;

  public MasterDataService(
      MasterDataRepository data,
      TerminalRepository terminals,
      StaffAuthorization authorization,
      PasswordEncoder passwords,
      SessionRegistry sessions) {
    this.data = data;
    this.terminals = terminals;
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

  /** Legt einen Raum samt optionaler Terminalzuordnung an */
  @Transactional
  public void createRoom(String roomNumber, String terminalNumber) {
    authorization.requireAdministrator();
    var terminalId = terminalId(terminalNumber);
    var id = data.insertRoom(roomNumber(roomNumber));
    if (terminalId != null) {
      terminals.assignRoom(terminalId, id);
    }
  }

  /** Ändert Raumnummer und Terminalzuordnung gemeinsam */
  @Transactional
  public void updateRoom(Long id, String roomNumber, String terminalNumber) {
    authorization.requireAdministrator();
    var terminalId = terminalId(terminalNumber);
    requireRow(data.updateRoom(id, roomNumber(roomNumber)));
    terminals.detachRoom(id, terminalId);
    if (terminalId != null) {
      terminals.assignRoom(terminalId, id);
    }
  }

  /** Leere Eingaben lösen die Zuordnung; Terminalnummern müssen positiv sein */
  private static Integer terminalId(String terminalNumber) {
    if (terminalNumber == null || terminalNumber.isEmpty()) {
      return null;
    }
    try {
      int number = Integer.parseInt(terminalNumber);
      if (number > 0) {
        return number;
      }
    } catch (NumberFormatException invalid) {
      throw new IllegalArgumentException("INVALID_TERMINAL_NUMBER");
    }
    throw new IllegalArgumentException("INVALID_TERMINAL_NUMBER");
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
