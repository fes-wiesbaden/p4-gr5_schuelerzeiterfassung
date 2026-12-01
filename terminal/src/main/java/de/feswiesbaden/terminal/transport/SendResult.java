package de.feswiesbaden.terminal.transport;

/** Ordnet die Antwort des Backends auf einen Zustellversuch ein */
public enum SendResult {
  /** Das Backend hat den Scan gebucht */
  ACCEPTED,
  /** Das Backend hat dieselbe Scan-ID bereits verarbeitet */
  ALREADY_RECEIVED,
  /** Das Backend hat den Scan endgültig mit SCAN_REJECTED abgelehnt */
  REJECTED,
  /** Keine endgültige Antwort, der Scan bleibt für einen weiteren Versuch gespeichert */
  RETRY;

  /** Prüft, ob der Scan nach der Antwort aus der Warteschlange entfernt werden kann */
  public boolean isFinal() {
    return this != RETRY;
  }
}
