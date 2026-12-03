package de.feswiesbaden.attendance.api;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import de.feswiesbaden.attendance.repository.MasterDataRepository.RoomEntry;
import de.feswiesbaden.attendance.repository.MasterDataRepository.TeacherEntry;
import de.feswiesbaden.attendance.service.MasterDataService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.PessimisticLockingFailureException;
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
 * Stellt die Pflege von Räumen und Lehrkräften für Administratoren bereit. Pflichtfelder und Längen
 * prüft die Bean Validation. Die Klassenpfade stehen gesammelt im StaffController
 */
@RestController
@RequestMapping("/api")
public class MasterDataController {
  private final MasterDataService masterData;

  public MasterDataController(MasterDataService masterData) {
    this.masterData = masterData;
  }

  /** Liefert die ID des angemeldeten Mitarbeiters */
  @GetMapping("/staff-id")
  public Long currentStaffId() {
    return masterData.currentStaffId();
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
    masterData.createRoom(request.roomNumber(), request.terminalId());
  }

  /** Ändert die Raumnummer und die Terminalzuordnung */
  @PutMapping("/rooms/{id}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void updateRoom(@PathVariable Long id, @Valid @RequestBody RoomRequest request) {
    masterData.updateRoom(id, request.roomNumber(), request.terminalId());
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

  /** Meldet doppelte Werte und noch verwendete Datensätze ohne Angaben aus der Datenbank */
  @ExceptionHandler({
    DataIntegrityViolationException.class,
    PessimisticLockingFailureException.class
  })
  public ResponseEntity<Map<String, String>> conflict() {
    return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("code", "MASTER_DATA_CONFLICT"));
  }

  /** Enthält die Raumnummer und die optionale Terminalnummer aus dem Raumformular */
  public record RoomRequest(
      @NotBlank @Size(max = 30) String roomNumber,
      @Pattern(regexp = "[0-9]{0,10}") String terminalId) {}

  /**
   * Enthält die Daten einer neuen Lehrkraft. Der Vorname ist optional; der Benutzername darf nur am
   * Rand Leerzeichen haben, die der Service entfernt. Das Passwort prüft der Service
   */
  public record TeacherRequest(
      @Size(max = 100) String firstName,
      @NotBlank @Size(max = 100) String lastName,
      @NotBlank @Size(max = 120) @Pattern(regexp = "\\s*\\S+\\s*") String username,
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
}
