package de.feswiesbaden.attendance.service;

import static de.feswiesbaden.attendance.config.TimeConfig.berlinToday;

import de.feswiesbaden.attendance.entities.Student;
import de.feswiesbaden.attendance.repository.StudentRepository;
import de.feswiesbaden.attendance.repository.StudentRepository.StudentView;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.regex.Pattern;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Verwaltet Schülerdaten mit Klassenrechten und Schutz bestehender Historie */
@Service
public class StudentService {
  /** Frühestes plausibles Geburtsdatum */
  private static final LocalDate EARLIEST_BIRTH_DATE = LocalDate.of(1900, 1, 1);

  /** Jüngere Schüler gibt es an der Schule nicht; ein solches Datum ist ein Tippfehler */
  private static final int MINIMUM_AGE = 10;

  /** Steuerzeichen wie Zeilenumbruch, Tabulator oder Nullzeichen gehören in keinen Namen */
  private static final Pattern CONTROL_CHARACTER = Pattern.compile("\\p{Cntrl}");

  private final StudentRepository students;

  private final StaffAuthorization authorization;

  private final Clock clock;

  public StudentService(StudentRepository students, StaffAuthorization authorization, Clock clock) {
    this.students = students;
    this.authorization = authorization;
    this.clock = clock;
  }

  /** Liefert die Schüler einer zugänglichen Klasse ohne Kartenkennungen */
  @Transactional(readOnly = true)
  public List<StudentView> list(Long classId) {
    authorization.requireClassAccess(classId, authorization.currentStaff());
    return students.findByClassId(classId);
  }

  /** Liefert die Schüler aller für den Mitarbeiter zugänglichen Klassen */
  @Transactional(readOnly = true)
  public List<StudentView> listAccessible() {
    var actor = authorization.currentStaff();
    return students.findAccessible(actor.id(), actor.administrator());
  }

  /** Liefert die Daten eines zugänglichen Schülers ohne Kartenkennung */
  @Transactional(readOnly = true)
  public StudentView get(Long studentId) {
    var actor = authorization.currentStaff();
    authorization.requireClassAccess(classOf(studentId), actor);
    return students.findById(studentId);
  }

  /** Legt als Administrator oder Klassenlehrkraft einen Schüler mit leeren Minutenkonten an */
  @Transactional
  public Long create(Long classId, String firstName, String lastName, LocalDate birthDate) {
    authorization.requireClassManagement(classId, authorization.currentStaff());
    validate(firstName, lastName, birthDate);
    Student student = new Student();
    student.setFirstName(firstName.strip());
    student.setLastName(lastName.strip());
    student.setBirthDate(birthDate);
    student.setUnexcusedMinutesAccount(0);
    student.setExcusedMinutesAccount(0);
    students.insert(student, classId);
    return student.getId();
  }

  /** Prüft Verwaltungsrechte und ändert Namen und Geburtsdatum des Schülers */
  @Transactional
  public void update(Long studentId, String firstName, String lastName, LocalDate birthDate) {
    lockManagedStudent(studentId);
    validate(firstName, lastName, birthDate);
    students.update(studentId, firstName.strip(), lastName.strip(), birthDate);
  }

  /**
   * Löscht den Schüler nach Prüfung der Verwaltungsrechte. Verweise aus Tagesanwesenheiten oder
   * Änderungsprotokollen verhindern die Löschung
   */
  @Transactional
  public void delete(Long studentId) {
    lockManagedStudent(studentId);
    try {
      students.delete(studentId);
    } catch (DataIntegrityViolationException history) {
      throw new IllegalStateException("STUDENT_HAS_HISTORY");
    }
  }

  /** Ermittelt die Klasse eines vorhandenen Schülers */
  private Long classOf(Long studentId) {
    return students
        .findClassId(studentId, false)
        .orElseThrow(() -> new IllegalArgumentException("STUDENT_NOT_FOUND"));
  }

  /** Prüft Verwaltungsrechte und sperrt den Schüler bei unveränderter Klassenzuordnung */
  private void lockManagedStudent(Long studentId) {
    var actor = authorization.currentStaff();
    Long classId = classOf(studentId);
    authorization.requireClassManagement(classId, actor);
    if (students.findClassId(studentId, true).filter(classId::equals).isEmpty()) {
      throw new IllegalArgumentException("STUDENT_NOT_FOUND");
    }
  }

  /**
   * Prüft Namen und Geburtsdatum. Ein Geburtsdatum nach dem heutigen Berliner Tag meldet
   * BIRTH_DATE_IN_FUTURE, ein Datum vor 1900 oder von jemandem unter zehn Jahren INVALID_STUDENT
   */
  private void validate(String firstName, String lastName, LocalDate birthDate) {
    if (!validName(firstName)
        || !validName(lastName)
        || birthDate == null
        || birthDate.isBefore(EARLIEST_BIRTH_DATE)) {
      throw new IllegalArgumentException("INVALID_STUDENT");
    }
    var today = berlinToday(clock);
    if (birthDate.isAfter(today)) {
      throw new IllegalArgumentException("BIRTH_DATE_IN_FUTURE");
    }
    if (birthDate.isAfter(today.minusYears(MINIMUM_AGE))) {
      throw new IllegalArgumentException("INVALID_STUDENT");
    }
  }

  /**
   * Verlangt einen nicht leeren Namen mit höchstens 100 Zeichen und ohne Steuerzeichen. Leerraum am
   * Rand wie ein Tabulator wird ohnehin entfernt und zählt nicht
   */
  private static boolean validName(String name) {
    return name != null
        && !name.isBlank()
        && name.strip().length() <= 100
        && !CONTROL_CHARACTER.matcher(name.strip()).find();
  }
}
