package de.feswiesbaden.terminal.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import de.feswiesbaden.terminal.model.ScanState;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import javafx.application.Platform;
import javafx.scene.Node;
import javafx.scene.control.Control;
import javafx.scene.control.Label;
import javafx.util.Duration;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** Prüft Statusanzeige und Datenschutz der Terminaloberfläche */
class TerminalViewTest {

  /** Startet JavaFX einmal für die Oberflächentests und wartet auf die Bereitschaft */
  @BeforeAll
  static void javafxStarten() throws InterruptedException {
    CountDownLatch bereit = new CountDownLatch(1);

    try {
      Platform.startup(() -> bereit.countDown());
    } catch (IllegalStateException laeuftSchon) {
      bereit.countDown();
    }

    assertTrue(bereit.await(10, TimeUnit.SECONDS), "JavaFX ist nicht gestartet");
  }

  /** Prüft, dass die Terminalansicht keine bedienbaren Steuerelemente enthält */
  @Test
  void hatKeineBedienelemente() throws Exception {
    TerminalView ansicht = imFxThread(TerminalView::new);

    for (Node knoten : ansicht.node().lookupAll("*")) {
      // Label ist zwar ein Control, kann man aber nicht bedienen
      boolean bedienbar = knoten instanceof Control && !(knoten instanceof Label);
      assertFalse(bedienbar, "Bedienelement gefunden: " + knoten);
    }
  }

  /** Prüft den Hinweis zum Auflegen der Karte im Grundzustand */
  @Test
  void zeigtImGrundzustandKarteAuflegen() throws Exception {
    TerminalView ansicht = imFxThread(TerminalView::new);

    assertEquals("Karte auflegen", leseText(ueberschrift(ansicht)));
  }

  /** Prüft die automatische Rückkehr zur Bereitschaft nach einer lokalen Vormerkung */
  @Test
  void kehrtNachVormerkungWiederAufBereitZurueck() throws Exception {
    TerminalView ansicht = imFxThread(() -> new TerminalView(Duration.millis(120)));
    Label ueberschrift = ueberschrift(ansicht);

    ansicht.showState(ScanState.QUEUED);

    warteAufText(ueberschrift, "Lokal vorgemerkt");
    warteAufText(ueberschrift, "Karte auflegen");
  }

  /** Prüft, dass eine schnelle Antwort erst nach der Mindestanzeige der Verarbeitung erscheint */
  @Test
  void zeigtSchnelleAntwortErstNachDerVerarbeitung() throws Exception {
    TerminalView ansicht = imFxThread(() -> new TerminalView(Duration.seconds(5)));
    Label ueberschrift = ueberschrift(ansicht);

    ansicht.showState(ScanState.PROCESSING);
    ansicht.showState(ScanState.SUCCESS);

    assertEquals("Wird verarbeitet", leseText(ueberschrift));
    warteAufText(ueberschrift, "Buchung erfolgreich");
  }

  /** Prüft, dass ein als Fehlercode übergebener UID-Testwert nicht angezeigt wird */
  @Test
  void zeigtNurNeutraleRueckmeldungen() throws Exception {
    TerminalView ansicht = imFxThread(() -> new TerminalView(Duration.seconds(5)));
    Label ueberschrift = ueberschrift(ansicht);

    ansicht.showState(ScanState.SUCCESS);
    warteAufText(ueberschrift, "Buchung erfolgreich");
    ansicht.showState(ScanState.ALREADY_RECEIVED);
    warteAufText(ueberschrift, "Scan bereits verarbeitet");
    ansicht.showState(ScanState.QUEUED);
    warteAufText(ueberschrift, "Lokal vorgemerkt");
    ansicht.showError("04A3B2C1");
    warteAufText(ueberschrift, "Nicht gebucht");

    List<String> texte =
        imFxThread(
            () -> {
              List<String> gefunden = new ArrayList<>();
              for (Node knoten : ansicht.node().lookupAll("*")) {
                if (knoten instanceof Label label) {
                  gefunden.add(label.getText());
                }
              }
              return gefunden;
            });
    for (String text : texte) {
      assertFalse(text.contains("04A3B2C1"), "Kartenkennung angezeigt: " + text);
    }
    assertTrue(texte.stream().anyMatch(text -> text.contains("(SCAN_REJECTED)")));
  }

  /** Liest den Text im JavaFX-Thread, bis der erwartete Wert erscheint oder die Wartezeit endet */
  private static void warteAufText(Label label, String erwartet) throws Exception {
    long grenze = System.currentTimeMillis() + 5000;

    while (System.currentTimeMillis() < grenze) {
      if (erwartet.equals(leseText(label))) {
        return;
      }
      Thread.sleep(20);
    }

    throw new AssertionError("Anzeige zeigte nie: " + erwartet);
  }

  /** Liest den aktuellen Text eines Labels im JavaFX-Thread */
  private static String leseText(Label label) throws Exception {
    return imFxThread(label::getText);
  }

  /** Liefert die Überschrift der Statusanzeige */
  private static Label ueberschrift(TerminalView ansicht) {
    return (Label) ansicht.node().lookup(".headline");
  }

  /** Führt die Aufgabe im JavaFX-Thread aus und wartet auf ihr Ergebnis */
  private static <T> T imFxThread(Callable<T> aufgabe) throws Exception {
    FutureTask<T> auftrag = new FutureTask<>(aufgabe);
    Platform.runLater(auftrag);
    return auftrag.get(10, TimeUnit.SECONDS);
  }
}
