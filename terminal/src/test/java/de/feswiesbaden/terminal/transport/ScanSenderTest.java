package de.feswiesbaden.terminal.transport;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import javax.net.ssl.SSLContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Prüft die Einordnung von Serverantworten für die Scanzustellung */
class ScanSenderTest {
  private static final String REJECTED = "{\"code\":\"SCAN_REJECTED\"}";

  private static final String ALREADY_RECEIVED = "{\"code\":\"SCAN_ALREADY_RECEIVED\"}";

  private static final String NOT_VERIFIED = "{\"code\":\"TERMINAL_NOT_VERIFIED\"}";

  /** Prüft die Ablehnung von Zieladressen ohne HTTPS-Schema oder Host */
  @ParameterizedTest
  @ValueSource(
      strings = {
        "http://127.0.0.1/api/scans",
        "ftp://127.0.0.1/api/scans",
        "/api/scans",
        "https:/api/scans"
      })
  void lehntAdressenOhneHttpsUndHostAb(String adresse) {
    assertThrows(
        IllegalArgumentException.class, () -> new ScanSender(adresse, SSLContext.getDefault()));
  }

  /** Prüft, dass der Sender ohne TLS-Kontext nicht erstellt werden kann */
  @Test
  void verlangtEinenTlsKontext() {
    assertThrows(
        NullPointerException.class, () -> new ScanSender("https://127.0.0.1/api/scans", null));
  }

  /** Prüft, dass nur HTTP 204 eine Buchung bestätigt */
  @Test
  void nurDieErwarteteErfolgsantwortBestaetigtDieBuchung() {
    assertEquals(SendResult.ACCEPTED, ScanSender.interpret(204, ""));
    assertEquals(SendResult.RETRY, ScanSender.interpret(200, ""));
  }

  /** Prüft, dass eine Ablehnung mit SCAN_REJECTED die Zustellung beendet */
  @ParameterizedTest
  @ValueSource(ints = {400, 403})
  void backendAblehnungIstEndgueltig(int status) {
    assertEquals(SendResult.REJECTED, ScanSender.interpret(status, REJECTED));
  }

  /**
   * Prüft, dass ein nicht eingetragenes Terminal oder ein fehlender Proxy-Schlüssel den Scan nicht
   * verwirft: Er wird erneut gesendet, sobald der Server richtig eingerichtet ist
   */
  @Test
  void nichtBestaetigtesTerminalSendetErneut() {
    assertEquals(SendResult.RETRY, ScanSender.interpret(403, NOT_VERIFIED));
  }

  /** Prüft, dass HTTP 409 nur mit SCAN_ALREADY_RECEIVED als bereits verarbeitet gilt */
  @Test
  void schonVerarbeiteterScanHatEinEigenesErgebnis() {
    assertEquals(SendResult.ALREADY_RECEIVED, ScanSender.interpret(409, ALREADY_RECEIVED));
    assertEquals(SendResult.RETRY, ScanSender.interpret(409, REJECTED));
  }

  /** Prüft, dass technische Serverfehler trotz Fehlercode wiederholt werden */
  @Test
  void technischeServerfehlerBleibenRetrybar() {
    assertEquals(SendResult.RETRY, ScanSender.interpret(500, REJECTED));
  }

  /** Prüft, dass HTTP 400 ohne genau den erwarteten Backend-Code wiederholt wird */
  @ParameterizedTest
  @ValueSource(
      strings = {
        "",
        "<html>Bad Request</html>",
        "null",
        "{\"code\":\"04A3B2C1\"}",
        REJECTED + "{}"
      })
  void vierhundertOhneGueltigenBackendCodeBleibtRetrybar(String antwort) {
    assertEquals(SendResult.RETRY, ScanSender.interpret(400, antwort));
  }
}
