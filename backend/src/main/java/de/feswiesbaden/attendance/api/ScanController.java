package de.feswiesbaden.attendance.api;

import de.feswiesbaden.attendance.service.AttendanceAccountingService;
import de.feswiesbaden.attendance.service.AttendanceAccountingService.ScanRequest;
import jakarta.validation.Valid;
import java.time.Instant;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Nimmt die Scanaufträge des JavaFX-Terminals entgegen. Den nginx-Nachweis und die Eingangszeit
 * setzt vorher der TerminalScanFilter
 */
@RestController
@RequestMapping("/api/scans")
public class ScanController {
  private final AttendanceAccountingService accounting;

  public ScanController(AttendanceAccountingService accounting) {
    this.accounting = accounting;
  }

  /** Verarbeitet einen Scan und liefert den neutralen Zustellstatus */
  @PostMapping
  public ResponseEntity<Map<String, String>> registerScan(
      @RequestAttribute String verifiedTerminalSubject,
      @RequestAttribute Instant scanReceivedAt,
      @Valid @RequestBody ScanRequest scan) {
    return switch (accounting.recordScan(verifiedTerminalSubject, scan, scanReceivedAt)) {
      case SUCCESS -> ResponseEntity.noContent().build();
      case DUPLICATE ->
          ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("code", "SCAN_ALREADY_RECEIVED"));
      case REJECTED -> ScanApiErrors.rejected();
    };
  }
}
