package de.feswiesbaden.attendance.api;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import de.feswiesbaden.attendance.repository.MasterDataRepository.RoomEntry;
import de.feswiesbaden.attendance.repository.MasterDataRepository.TeacherEntry;
import de.feswiesbaden.attendance.repository.SchoolClassRepository.ClassOptions;
import de.feswiesbaden.attendance.service.MasterDataService;
import de.feswiesbaden.attendance.service.SchoolClassService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Stellt die Stammdatenpflege bereit: Räume und Lehrkräfte für Administratoren sowie das Ändern und
 * Löschen von Klassen. Pflichtfelder und Längen prüft die Bean Validation
 */
@RestController
@RequestMapping("/api")
public class MasterDataController {
  private final MasterDataService masterData;

  private final SchoolClassService classes;

  /** Übernimmt die Services für Räume, Lehrkräfte und Klassen */
  public MasterDataController(MasterDataService masterData, SchoolClassService classes) {
    this.masterData = masterData;
    this.classes = classes;
  }

  /** Liefert die ID des angemeldeten Mitarbeiters */
  @GetMapping("/staff-id")
  public Long currentStaffId() {
    return masterData.currentStaffId();
  }

  /** Liefert Blockpläne und Stundenpläne zur Auswahl beim Anlegen einer Klasse */
  @GetMapping("/class-options")
  public ClassOptions options() {
    return classes.options();
  }

  /** Liefert alle Räume mit ihrem Terminal */
  @GetMapping("/rooms")
  public List<RoomEntry> rooms() {
    return masterData.rooms();
  }

  /** Legt einen Raum an */
  @PostMapping("/rooms")
  @ResponseStatus(HttpStatus.CREATED)
  public void createRoom(@Valid @RequestBody RoomRequest request) {
    masterData.createRoom(request.roomNumber());
  }

  /** Ändert die Raumnummer */
  @PutMapping("/rooms/{id}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void updateRoom(@PathVariable Long id, @Valid @RequestBody RoomRequest request) {
    masterData.updateRoom(id, request.roomNumber());
  }

  /** Löscht einen nicht mehr verwendeten Raum */
  @DeleteMapping("/rooms/{id}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void deleteRoom(@PathVariable Long id) {
    masterData.deleteRoom(id);
  }

  /** Liefert alle Lehrkräfte ohne Passwörter */
  @GetMapping("/teachers")
  public List<TeacherEntry> teachers() {
    return masterData.teachers();
  }

  /** Legt eine Lehrkraft mit Benutzername und Startpasswort an */
  @PostMapping("/teachers")
  @ResponseStatus(HttpStatus.CREATED)
  public void createTeacher(@Valid @RequestBody TeacherRequest request) {
    masterData.createTeacher(
        request.firstName(), request.lastName(), request.username(), request.password());
  }

  /** Ändert Namen und auf Wunsch das Passwort einer Lehrkraft */
  @PutMapping("/teachers/{id}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void updateTeacher(@PathVariable Long id, @Valid @RequestBody TeacherUpdate request) {
    masterData.updateTeacher(id, request.firstName(), request.lastName(), request.password());
  }

  /** Löscht eine nicht mehr verwendete Lehrkraft */
  @DeleteMapping("/teachers/{id}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void deleteTeacher(@PathVariable Long id) {
    masterData.deleteTeacher(id);
  }

  /** Ändert Klassenkürzel und Klassenleitung */
  @PutMapping("/classes/{id}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void updateClass(@PathVariable Long id, @Valid @RequestBody ClassUpdate request) {
    classes.update(id, request.classCode(), request.classTeacherId());
  }

  /** Löscht eine Klasse ohne Schüler */
  @DeleteMapping("/classes/{id}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void deleteClass(@PathVariable Long id) {
    classes.delete(id);
  }

  /** Meldet doppelte Werte und noch verwendete Datensätze ohne Angaben aus der Datenbank */
  @ExceptionHandler(DataIntegrityViolationException.class)
  public ResponseEntity<Map<String, String>> conflict() {
    return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("code", "MASTER_DATA_CONFLICT"));
  }

  /** Enthält die Raumnummer */
  public record RoomRequest(@NotBlank @Size(max = 30) String roomNumber) {}

  /**
   * Enthält die Daten einer neuen Lehrkraft. Der Vorname ist optional; das Passwort prüft der
   * Service
   */
  public record TeacherRequest(
      @Size(max = 100) String firstName,
      @NotBlank @Size(max = 100) String lastName,
      @NotBlank @Size(max = 120) String username,
      String password) {}

  /**
   * Enthält die änderbaren Daten einer Lehrkraft. Ohne oder mit leerem Passwort bleibt es bestehen
   */
  public record TeacherUpdate(
      @Size(max = 100) String firstName,
      @NotBlank @Size(max = 100) String lastName,
      String password) {
    /** Lehnt weitere Felder wie den Benutzernamen ab; die API antwortet mit INVALID_REQUEST */
    @JsonAnySetter
    public void rejectField(String field, Object value) {
      throw new IllegalArgumentException("UNEXPECTED_FIELD");
    }
  }

  /** Enthält das neue Klassenkürzel und die neue Klassenleitung */
  public record ClassUpdate(
      @NotBlank @Size(max = 30) String classCode, @NotNull Long classTeacherId) {}
}
