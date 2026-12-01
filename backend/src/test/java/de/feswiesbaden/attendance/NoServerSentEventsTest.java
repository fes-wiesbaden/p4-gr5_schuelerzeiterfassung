package de.feswiesbaden.attendance;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Sichert die Entscheidung aus Issue #43/#45 ab, dass die Weboberfläche abfragt (Polling) statt
 * Server-Sent Events zu empfangen. Das Gegenstück im Frontend ist noServerSentEvents.test.ts
 */
class NoServerSentEventsTest {

  /**
   * Produktionscode und Abhängigkeiten enthalten keine Streaming- oder SSE-Infrastruktur, auch
   * nicht als ResponseEntity-Generic, manuell gesetzten Content-Type oder WebFlux. Das
   * Modulverzeichnis wird aus target/test-classes abgeleitet, damit der Test unabhängig vom
   * Arbeitsverzeichnis läuft
   */
  @Test
  void usesNoServerSentEvents() throws Exception {
    var module =
        Path.of(getClass().getProtectionDomain().getCodeSource().getLocation().toURI())
            .resolve("../..")
            .normalize();
    List<Path> sources = new ArrayList<>();
    try (var files = Files.walk(module.resolve("src/main"))) {
      files.filter(Files::isRegularFile).forEach(sources::add);
    }
    sources.add(module.resolve("pom.xml"));
    assertThat(sources).anyMatch(file -> file.endsWith("api/StaffController.java"));
    for (var file : sources) {
      assertThat(Files.readString(file))
          .as(file.toString())
          .doesNotContain(
              "SseEmitter",
              "ServerSentEvent",
              "ResponseBodyEmitter",
              "StreamingResponseBody",
              "reactor.core",
              "webflux",
              "TEXT_EVENT_STREAM",
              "text/event-stream");
    }
  }
}
