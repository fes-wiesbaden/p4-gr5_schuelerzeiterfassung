package de.feswiesbaden.terminal.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Prüft das Einlesen der Terminalkonfiguration */
class TerminalConfigTest {

  /** Prüft, dass Leerzeichen am Zeilenende Adresse, Baudrate und Pfade nicht verfälschen */
  @Test
  void ignoriertLeerzeichenAmZeilenende(@TempDir Path ordner) throws IOException {
    Path datei = ordner.resolve("terminal.properties");
    Files.writeString(
        datei,
        """
        server.url=https://127.0.0.1:8444/api/scans \s
        serial.baud=9600 \s
        queue.file=puffer.jsonl \s
        client.keystore=client.p12 \s
        """,
        StandardCharsets.UTF_8);

    TerminalConfig config = TerminalConfig.load(datei);

    assertEquals("https://127.0.0.1:8444/api/scans", config.serverUrl());
    assertEquals(9600, config.baudRate());
    assertEquals(Path.of("puffer.jsonl"), config.queueFile());
    assertEquals(Path.of("client.p12"), config.clientKeystore());
  }

  /** Prüft die Standardwerte ohne Konfigurationsdatei */
  @Test
  void nutztOhneDateiDieStandardwerte(@TempDir Path ordner) {
    TerminalConfig config = TerminalConfig.load(ordner.resolve("fehlt.properties"));

    assertEquals("https://127.0.0.1:8444/api/scans", config.serverUrl());
    assertEquals(115200, config.baudRate());
    assertEquals(Path.of("scan-puffer.jsonl"), config.queueFile());
    assertNull(config.clientKeystore());
    assertNull(config.serverTruststore());
  }
}
