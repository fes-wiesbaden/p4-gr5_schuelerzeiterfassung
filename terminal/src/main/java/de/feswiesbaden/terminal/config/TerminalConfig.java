package de.feswiesbaden.terminal.config;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/**
 * Enthält die Einstellungen für Scanquelle, lokale Warteschlange und HTTPS-Verbindung mit
 * Clientzertifikat
 */
public record TerminalConfig(
    String serverUrl,
    String serialPort,
    int baudRate,
    Path queueFile,
    Path clientKeystore,
    String keystorePassword,
    Path serverTruststore,
    String truststorePassword) {

  private static final String DEFAULT_URL = "https://127.0.0.1:8444/api/scans";

  /**
   * Liest verfügbare Dateieinstellungen und setzt ansonsten Standardwerte. TERMINAL_SERIAL_PORT hat
   * Vorrang vor serial.port. Zertifikatsspeicher haben keinen Standardpfad. Fehlen sie, bricht der
   * Start beim Laden des TLS-Kontexts ab
   */
  public static TerminalConfig load(Path file) {
    Properties werte = new Properties();

    if (Files.isReadable(file)) {
      try (InputStream in = Files.newInputStream(file)) {
        werte.load(in);
      } catch (IOException lesefehler) {
        System.err.println("terminal.properties nicht lesbar: " + lesefehler.getMessage());
      }
    }

    String keystore = text(werte, "client.keystore", "");
    String truststore = text(werte, "server.truststore", "");

    return new TerminalConfig(
        text(werte, "server.url", DEFAULT_URL),
        // Der Port darf auch aus einer Umgebungsvariablen kommen (Issue #29)
        umgebungOderDatei("TERMINAL_SERIAL_PORT", text(werte, "serial.port", "")),
        Integer.parseInt(text(werte, "serial.baud", "115200")),
        Path.of(text(werte, "queue.file", "scan-puffer.jsonl")),
        keystore.isEmpty() ? null : Path.of(keystore),
        werte.getProperty("client.keystore.password", ""),
        truststore.isEmpty() ? null : Path.of(truststore),
        werte.getProperty("server.truststore.password", ""));
  }

  /**
   * Liest einen Eintrag ohne Leerzeichen am Rand. Properties behält Leerzeichen am Zeilenende, die
   * beim Bearbeiten leicht stehen bleiben. Passwörter werden deshalb nicht hierüber gelesen
   */
  private static String text(Properties werte, String schluessel, String standard) {
    return werte.getProperty(schluessel, standard).trim();
  }

  /** Verwendet die Umgebungsvariable, falls sie gesetzt und nicht leer ist */
  private static String umgebungOderDatei(String variable, String ausDatei) {
    String ausUmgebung = System.getenv(variable);
    return ausUmgebung == null || ausUmgebung.isBlank() ? ausDatei : ausUmgebung.trim();
  }

  /**
   * Liefert true, wenn kein serieller Port eingetragen ist und deshalb die Testkonsole verwendet
   * wird
   */
  public boolean usesConsole() {
    return serialPort.isEmpty();
  }
}
