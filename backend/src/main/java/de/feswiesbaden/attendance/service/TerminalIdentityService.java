package de.feswiesbaden.attendance.service;

import de.feswiesbaden.attendance.repository.TerminalRepository;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Prüft die Terminalidentität und ermittelt den Raum */
@Service
public class TerminalIdentityService {
  private final TerminalRepository terminals;

  public TerminalIdentityService(TerminalRepository terminals) {
    this.terminals = terminals;
  }

  /**
   * Vergleicht die gemeldete Terminalnummer mit dem Zertifikat und liest die Raum-ID. Eine Nummer,
   * die nicht zum Zertifikat passt, steht im Scan selbst; er wird endgültig abgelehnt
   * (SCAN_REJECTED). Fehlt nur das Terminal in der Datenbank, hilft ein späterer Versuch
   * (TERMINAL_NOT_VERIFIED)
   */
  @Transactional
  public Long resolveRoom(String verifiedSubject, int terminalId) {
    if (terminalId <= 0 || !("CN=terminal-" + terminalId).equals(verifiedSubject)) {
      throw new AccessDeniedException("SCAN_REJECTED");
    }
    return terminals
        .findRoomId(terminalId)
        .orElseThrow(() -> new AccessDeniedException("TERMINAL_NOT_VERIFIED"));
  }
}
