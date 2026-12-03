package de.feswiesbaden.attendance.repository;

import java.sql.Statement;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;

/**
 * Liest und speichert Räume und Lehrkräfte. Ändernde Methoden liefern die Zahl betroffener Zeilen,
 * damit der Service fehlende Datensätze melden kann
 */
@Repository
public class MasterDataRepository {
  private final JdbcTemplate jdbc;

  public MasterDataRepository(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  /** Liefert alle Lehrkräfte nach Nachname und Vorname sortiert */
  public List<TeacherEntry> findTeachers() {
    return jdbc.query(
        "SELECT id, first_name, last_name, username FROM staff WHERE role = 'LEHRKRAFT'"
            + " ORDER BY last_name, first_name, id",
        (row, index) ->
            new TeacherEntry(
                row.getLong("id"),
                row.getString("first_name"),
                row.getString("last_name"),
                row.getString("username")));
  }

  /** Liefert alle Räume nach Raumnummer sortiert, jeweils mit dem zugeordneten Terminal */
  public List<RoomEntry> findRooms() {
    return jdbc.query(
        """
        SELECT r.id, r.room_number, t.terminal_id
        FROM room r LEFT JOIN terminal t ON t.room_id = r.id
        ORDER BY r.room_number
        """,
        (row, index) ->
            new RoomEntry(
                row.getLong("id"),
                row.getString("room_number"),
                row.getObject("terminal_id", Integer.class)));
  }

  /** Legt einen Raum an und liefert seine ID */
  public Long insertRoom(String roomNumber) {
    var key = new GeneratedKeyHolder();
    jdbc.update(
        connection -> {
          var insert =
              connection.prepareStatement(
                  "INSERT INTO room (room_number) VALUES (?)", Statement.RETURN_GENERATED_KEYS);
          insert.setString(1, roomNumber);
          return insert;
        },
        key);
    return key.getKey().longValue();
  }

  /** Ändert die Raumnummer */
  public int updateRoom(Long id, String roomNumber) {
    return jdbc.update("UPDATE room SET room_number = ? WHERE id = ?", roomNumber, id);
  }

  /** Löscht den Raum, sofern keine Datenbankverweise die Löschung verhindern */
  public int deleteRoom(Long id) {
    return jdbc.update("DELETE FROM room WHERE id = ?", id);
  }

  /** Legt eine Lehrkraft mit dem bereits verschlüsselten Passwort an */
  public void insertTeacher(
      String firstName, String lastName, String username, String passwordHash) {
    jdbc.update(
        "INSERT INTO staff (first_name, last_name, username, password_hash, role)"
            + " VALUES (?, ?, ?, ?, 'LEHRKRAFT')",
        firstName,
        lastName,
        username,
        passwordHash);
  }

  /** Ändert die Namen der Lehrkraft und ohne neuen Passwort-Hash nicht das Passwort */
  public int updateTeacher(Long id, String firstName, String lastName, String passwordHash) {
    return jdbc.update(
        "UPDATE staff SET first_name = ?, last_name = ?, password_hash = COALESCE(?, password_hash)"
            + " WHERE id = ? AND role = 'LEHRKRAFT'",
        firstName,
        lastName,
        passwordHash,
        id);
  }

  /** Löscht die Lehrkraft, sofern keine Datenbankverweise die Löschung verhindern */
  public int deleteTeacher(Long id) {
    return jdbc.update("DELETE FROM staff WHERE id = ? AND role = 'LEHRKRAFT'", id);
  }

  /** Enthält die sichtbaren Kontodaten einer Lehrkraft ohne Passwort */
  public record TeacherEntry(Long id, String firstName, String lastName, String username) {}

  /** Enthält Raumnummer und, falls vorhanden, die Nummer des Terminals im Raum */
  public record RoomEntry(Long id, String roomNumber, Integer terminalId) {}
}
