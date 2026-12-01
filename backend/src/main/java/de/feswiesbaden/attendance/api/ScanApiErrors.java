package de.feswiesbaden.attendance.api;

import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Liefert neutrale Fehlerantworten für die Scan-API. Nur SCAN_REJECTED ist für das Terminal
 * endgültig; jede andere Antwort lässt den Scan für einen weiteren Versuch in seiner Warteschlange
 */
@RestControllerAdvice(assignableTypes = ScanController.class)
class ScanApiErrors {
  private static final Logger LOG = LoggerFactory.getLogger(ScanApiErrors.class);

  /**
   * Antwortet bei einer abgelehnten Terminalidentität mit 403. Passt die Nummer im Scan nicht zum
   * Zertifikat, ist der Scan selbst falsch (SCAN_REJECTED, endgültig). Ein noch nicht eingetragenes
   * Terminal ist ein Konfigurationsfehler (TERMINAL_NOT_VERIFIED); das Terminal behält den Scan
   */
  @ExceptionHandler(AccessDeniedException.class)
  ResponseEntity<Map<String, String>> identityRejected(AccessDeniedException denied) {
    var code =
        "SCAN_REJECTED".equals(denied.getMessage()) ? "SCAN_REJECTED" : "TERMINAL_NOT_VERIFIED";
    return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of("code", code));
  }

  @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentNotValidException.class})
  ResponseEntity<Map<String, String>> invalidRequest() {
    return rejected();
  }

  @ExceptionHandler(RuntimeException.class)
  ResponseEntity<Void> technicalFailure(RuntimeException failure) {
    LOG.error("SCAN_PROCESSING_FAILED type={}", failure.getClass().getSimpleName());
    return ResponseEntity.internalServerError().build();
  }

  /** Lehnt den Scan endgültig ab; das Terminal entfernt ihn aus seiner Warteschlange */
  static ResponseEntity<Map<String, String>> rejected() {
    return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(Map.of("code", "SCAN_REJECTED"));
  }
}
