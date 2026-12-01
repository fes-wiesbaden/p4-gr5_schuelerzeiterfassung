package de.feswiesbaden.terminal.queue;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import de.feswiesbaden.terminal.model.Scan;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Prüft die Speicherung offener Scans und den Umgang mit beschädigten Puffereinträgen */
class ScanQueueTest {

  /** Prüft, dass ID, Kartenkennung und sekundengenauer Zeitpunkt eines Scans erhalten bleiben */
  @Test
  void behaeltIdKartenkennungUndZeitpunkt(@TempDir Path ordner) throws IOException {
    ScanQueue puffer = new ScanQueue(ordner.resolve("puffer.jsonl"));
    Scan scan = Scan.of("TEST-UID-001", 3);

    puffer.add(scan);

    List<Scan> offen = puffer.pending();
    assertEquals(1, offen.size());
    assertEquals("TEST-UID-001", offen.get(0).rfidUid());
    assertEquals(scan.scanId(), offen.get(0).scanId());
    assertEquals(scan.capturedAt(), offen.get(0).capturedAt());
    assertEquals(0, offen.get(0).capturedAt().getNano());
  }

  /** Prüft, dass das Entfernen eines Scans andere Einträge im Puffer erhält */
  @Test
  void entferntNurDenZugestelltenScan(@TempDir Path ordner) throws IOException {
    ScanQueue puffer = new ScanQueue(ordner.resolve("puffer.jsonl"));
    Scan erster = Scan.of("UID-A", 3);
    puffer.add(erster);
    puffer.add(Scan.of("UID-B", 3));

    puffer.remove(erster.scanId());

    List<Scan> offen = puffer.pending();
    assertEquals(1, offen.size());
    assertEquals("UID-B", offen.get(0).rfidUid());
  }

  /**
   * Prüft, dass eine beschädigte Zeile die Scans davor und danach lesbar lässt und ihre
   * Kartenkennung nicht im Log erscheint
   */
  @Test
  void ueberspringtKaputteZeilenOhneUidImLog(@TempDir Path ordner) throws IOException {
    Path datei = ordner.resolve("puffer.jsonl");
    ScanQueue puffer = new ScanQueue(datei);
    Scan davor = Scan.of("UID-D", 3);
    puffer.add(davor);
    String kaputt = "{\"rfidUid\":\"04A3B2C1\",\"terminalNumber\":\"04A3B2C1\"}\n";
    Files.writeString(datei, kaputt, StandardCharsets.UTF_8, StandardOpenOption.APPEND);
    Scan danach = Scan.of("UID-E", 3);
    puffer.add(danach);

    ByteArrayOutputStream log = new ByteArrayOutputStream();
    PrintStream original = System.err;
    try (PrintStream mitschnitt = new PrintStream(log, true, StandardCharsets.UTF_8)) {
      System.setErr(mitschnitt);
      assertEquals(List.of(davor, danach), puffer.pending());
    } finally {
      System.setErr(original);
    }
    assertTrue(log.toString(StandardCharsets.UTF_8).contains("INVALID_QUEUE_ENTRY"));
    assertFalse(log.toString(StandardCharsets.UTF_8).contains("04A3B2C1"));
  }

  /** Prüft eine leere Warteschlange bei noch nicht vorhandener Pufferdatei */
  @Test
  void istLeerWennNochNichtsGescanntWurde(@TempDir Path ordner) throws IOException {
    assertEquals(0, new ScanQueue(ordner.resolve("gibtsnicht.jsonl")).size());
  }
}
