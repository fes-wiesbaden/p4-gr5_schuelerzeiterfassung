package de.feswiesbaden.attendance.api;

import de.feswiesbaden.attendance.service.TimetableImportException;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartException;

/** Übersetzt bekannte Fehler der Mitarbeiter-API in HTTP-Status und feste Fehlercodes */
@RestControllerAdvice(
    assignableTypes = {
      StaffController.class,
      MasterDataController.class,
      PlanningController.class,
      AssistantController.class,
      LogController.class
    })
class StaffApiErrors {
  /** Meldet ungültige Anfragen ohne Eingabewerte in der Antwort */
  @ExceptionHandler({
    HttpMessageNotReadableException.class,
    HandlerMethodValidationException.class,
    MethodArgumentNotValidException.class,
    MethodArgumentTypeMismatchException.class,
    MissingServletRequestParameterException.class
  })
  ResponseEntity<Map<String, String>> invalidRequest() {
    return error(HttpStatus.BAD_REQUEST, "INVALID_REQUEST");
  }

  /** Meldet ein Bild oberhalb der Upload-Grenze, ohne Angaben zur Datei zu wiederholen */
  @ExceptionHandler(MaxUploadSizeExceededException.class)
  ResponseEntity<Map<String, String>> uploadTooLarge() {
    return error(HttpStatus.PAYLOAD_TOO_LARGE, "TIMETABLE_IMAGE_TOO_LARGE");
  }

  /** Meldet einen unvollständigen Upload als ungültiges Bild */
  @ExceptionHandler(MultipartException.class)
  ResponseEntity<Map<String, String>> invalidUpload() {
    return error(HttpStatus.BAD_REQUEST, "INVALID_TIMETABLE_IMAGE");
  }

  /**
   * Nennt beim Stundenplan-Import zusätzlich die Position der fehlerhaften Unterrichtszeit. Fehler
   * einer Unterrichtszeit sind 400; Fehler des Plans oder der Klasse erhalten denselben Status und
   * Code wie außerhalb des Imports, etwa 404 NOT_FOUND
   */
  @ExceptionHandler(TimetableImportException.class)
  ResponseEntity<Map<String, Object>> importError(TimetableImportException exception) {
    var known = exception.slotIndex() == null ? known(exception.getMessage()) : null;
    var body = new LinkedHashMap<String, Object>();
    body.put("code", known == null ? exception.getMessage() : known.getBody().get("code"));
    body.put("slotIndex", exception.slotIndex());
    return ResponseEntity.status(known == null ? HttpStatus.BAD_REQUEST : known.getStatusCode())
        .body(body);
  }

  /** Meldet eine wegen gleichzeitiger Änderung abgebrochene Transaktion */
  @ExceptionHandler(PessimisticLockingFailureException.class)
  ResponseEntity<Map<String, String>> concurrentChange() {
    return error(HttpStatus.CONFLICT, "CONCURRENT_PLANNING_CHANGE");
  }

  /** Verwendet dieselbe Antwort für fremde und unbekannte Datensätze */
  @ExceptionHandler({
    IllegalArgumentException.class,
    IllegalStateException.class,
    AccessDeniedException.class
  })
  ResponseEntity<Map<String, String>> serviceError(RuntimeException exception) {
    // Sobald weitere Fehlerfälle dazukommen, soll die HTTP-Zuordnung typisierte Fehlercodes aus
    // einem Enum verwenden
    var known = known(exception.getMessage());
    if (known == null) {
      throw exception;
    }
    return known;
  }

  /** Ordnet einem bekannten Fehlercode Status und Antwort zu, sonst null */
  private static ResponseEntity<Map<String, String>> known(String code) {
    return switch (String.valueOf(code)) {
      case "MASTER_DATA_NOT_FOUND",
              "CLASS_ACCESS_DENIED",
              "CLASS_NOT_FOUND",
              "STUDENT_NOT_FOUND",
              "BLOCK_ASSIGNMENT_NOT_FOUND",
              "BLOCK_PLAN_NOT_FOUND",
              "TIMETABLE_SLOT_NOT_FOUND" ->
          error(HttpStatus.NOT_FOUND, "NOT_FOUND");
      case "ADMINISTRATOR_REQUIRED",
              "CLASS_MANAGEMENT_DENIED",
              "CLASS_TEACHER_ASSIGNMENT_DENIED",
              "STAFF_REQUIRED" ->
          error(HttpStatus.FORBIDDEN, code);
      case "CLASS_HAS_STUDENTS",
              "CLASS_CODE_ALREADY_EXISTS",
              "RFID_UID_ALREADY_ASSIGNED",
              "STUDENT_HAS_HISTORY",
              "CLASS_HAS_ATTENDANCE_HISTORY",
              "CLASS_PLAN_CHANGED",
              "CLASS_HAS_REMAINING_SLOTS",
              "CLASS_NOT_FULLY_ACCOUNTED",
              "RESET_DAY_LOCKED",
              "OVERLAPPING_TIMETABLE_SLOT",
              "OVERLAPPING_BLOCK_ASSIGNMENT",
              "BLOCK_ASSIGNMENT_BELONGS_TO_ANOTHER_PLAN",
              "BLOCK_ALREADY_ASSIGNED",
              "ROOM_ALREADY_ASSIGNED",
              "TIMETABLE_REUSE_NOT_ALLOWED",
              "CURRENT_PLAN_NOT_FINISHED",
              "NEXT_PLAN_OVERLAPS_CURRENT_PLAN",
              "NEXT_PLAN_FINISHED",
              "CLASS_HAS_NO_STUDENTS",
              "ATTENDANCE_DAY_LOCKED_OR_UNPLANNED",
              "ATTENDANCE_BOOKING_CHANGED",
              "EXCUSAL_PREVIEW_CHANGED",
              "EXCUSAL_PREVIEW_EXPIRED",
              "TIMETABLE_DRAFT_SESSION_CHANGED",
              "ATTENDANCE_ALREADY_PRESENT",
              "OVERLAPPING_PLANNED_ATTENDANCE_STATUS" ->
          error(HttpStatus.CONFLICT, code);
      case "NO_ACTIVE_EXPORT_BLOCK",
              "INVALID_EXPORT_SELECTION",
              "INVALID_TEACHER_PASSWORD",
              "INVALID_TERMINAL_NUMBER",
              "INVALID_CLASS",
              "INVALID_RFID_UID",
              "INVALID_STUDENT",
              "INVALID_TIMETABLE",
              "INVALID_TIMETABLE_SLOT",
              "INVALID_BLOCK_PLAN",
              "INVALID_BLOCK_ASSIGNMENT",
              "INVALID_ASSISTANT_MESSAGE",
              "INVALID_EXCUSAL_TIME",
              "INVALID_STATUS_TIME",
              "INVALID_ATTENDANCE_DATE",
              "INVALID_MANUAL_ABSENCE_MINUTES",
              "MANUAL_ABSENCE_EXCEEDS_SCHOOL_DAY",
              "INVALID_MANUAL_ABSENCE_NOTE",
              "BIRTH_DATE_IN_FUTURE",
              "INVALID_LESSON_CANCELLATION",
              "INVALID_TIMETABLE_IMAGE",
              "INVALID_PLANNED_ATTENDANCE_DATE",
              "INVALID_PLANNED_ATTENDANCE_STATUS",
              "INVALID_PLANNED_ATTENDANCE_TIME",
              "INVALID_ATTENDANCE_STATUS" ->
          error(HttpStatus.BAD_REQUEST, code);
      case "TIMETABLE_IMAGE_TOO_LARGE" -> error(HttpStatus.PAYLOAD_TOO_LARGE, code);
      case "TIMETABLE_NOT_RECOGNIZED" -> error(HttpStatus.UNPROCESSABLE_ENTITY, code);
      case "ASSISTANT_BUSY" -> error(HttpStatus.TOO_MANY_REQUESTS, code);
      case "ASSISTANT_UNAVAILABLE" -> error(HttpStatus.SERVICE_UNAVAILABLE, code);
      case "RFID_UID_UPDATE_FAILED" -> error(HttpStatus.INTERNAL_SERVER_ERROR, code);
      default -> null;
    };
  }

  /** Erstellt die Antwort mit einem maschinenlesbaren Fehlercode */
  private static ResponseEntity<Map<String, String>> error(HttpStatus status, String code) {
    return ResponseEntity.status(status).body(Map.of("code", code));
  }
}
