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
   * nginx prüft das Clientzertifikat beim TLS-Handshake und leitet dessen Subject weiter.
   * Diese Methode gleicht die gemeldete Terminalnummer mit diesem Subject ab und liest die Raum-ID.
   * Ein abweichendes Subject führt zur endgültigen Ablehnung (SCAN_REJECTED). Fehlt das Terminal
   * in der Datenbank, ist ein späterer Versuch möglich (TERMINAL_NOT_VERIFIED).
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
