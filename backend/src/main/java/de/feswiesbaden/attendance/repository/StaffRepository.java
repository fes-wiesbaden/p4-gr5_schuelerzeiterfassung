package de.feswiesbaden.attendance.repository;

import de.feswiesbaden.attendance.enums.Role;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Liest Mitarbeiterkonten für die Anmeldung und die aktuelle Rolle für Rechteprüfungen */
@Repository
public class StaffRepository {
  private static final String SELECT_ACCOUNT =
      "SELECT id, first_name, last_name, username, password_hash, role FROM staff";

  private final JdbcTemplate jdbc;

  public StaffRepository(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  /** Sucht den Mitarbeiter und liest seine aktuell gespeicherte Rolle */
  public Optional<StaffIdentity> findById(Long id) {
    return jdbc
        .query(
            "SELECT id, role FROM staff WHERE id = ?",
            (row, index) ->
                new StaffIdentity(row.getLong("id"), "ADMINISTRATOR".equals(row.getString("role"))),
            id)
        .stream()
        .findFirst();
  }

  /** Sucht das Mitarbeiterkonto für die Anmeldung anhand des Benutzernamens */
  public Optional<StaffAccount> findAccount(String username) {
    return jdbc.query(SELECT_ACCOUNT + " WHERE username = ?", this::account, username).stream()
        .findFirst();
  }

  /** Lädt das Mitarbeiterkonto mit Namen und Rolle */
  public Optional<StaffAccount> findAccount(Long id) {
    return jdbc.query(SELECT_ACCOUNT + " WHERE id = ?", this::account, id).stream().findFirst();
  }

  private StaffAccount account(ResultSet row, int index) throws SQLException {
    return new StaffAccount(
        row.getLong("id"),
        row.getString("first_name"),
        row.getString("last_name"),
        row.getString("username"),
        row.getString("password_hash"),
        Role.valueOf(row.getString("role")));
  }

  /** Enthält die Mitarbeiter-ID und die aktuelle Administratorberechtigung */
  public record StaffIdentity(Long id, boolean administrator) {}

  /** Enthält ein Mitarbeiterkonto mit Passwort-Hash für die Anmeldung */
  public record StaffAccount(
      Long id, String firstName, String lastName, String username, String passwordHash, Role role) {
    /** Hält Namen und Passwort-Hash aus technischen Logs heraus */
    @Override
    public String toString() {
      return "StaffAccount[id=" + id + "]";
    }
  }
}
