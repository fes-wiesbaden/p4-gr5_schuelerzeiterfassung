package de.feswiesbaden.attendance.repository;

import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Liest und speichert Terminalzuordnungen */
@Repository
public class TerminalRepository {
  private final JdbcTemplate jdbc;

  public TerminalRepository(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  /** Liest und sperrt die Raumzuordnung eines gespeicherten Terminals */
  public Optional<Long> findRoomId(int terminalId) {
    return jdbc
        .queryForList(
            "SELECT room_id FROM terminal WHERE terminal_id = ? AND room_id IS NOT NULL FOR SHARE",
            Long.class,
            terminalId)
        .stream()
        .findFirst();
  }

  /** Löst die Zuordnung im Raum, außer das ausgewählte Terminal steht dort bereits */
  public void detachRoom(Long roomId, Integer terminalIdToKeep) {
    jdbc.update(
        "UPDATE terminal SET room_id = NULL WHERE room_id = ? AND NOT (terminal_id <=> ?)",
        roomId,
        terminalIdToKeep);
  }

  /** Registriert ein Terminal oder verschiebt seine bestehende Zuordnung */
  public void assignRoom(int terminalId, Long roomId) {
    jdbc.update(
        """
        INSERT INTO terminal (terminal_id, room_id) VALUES (?, ?)
        ON DUPLICATE KEY UPDATE room_id = ?
        """,
        terminalId,
        roomId,
        roomId);
  }
}
