package de.feswiesbaden.attendance.login;

import java.util.Collection;
import java.util.UUID;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.userdetails.User;

/**
 * Angemeldeter Mitarbeiter in der Sitzung. Sitzungen gelten als gleich, wenn sie zum selben
 * Mitarbeiterkonto gehören; so erkennt Spring Security eine zweite Anmeldung derselben Person
 */
public final class StaffPrincipal extends User {
  private final Long id;

  private final UUID draftSession = UUID.randomUUID();

  public StaffPrincipal(
      Long id,
      String username,
      String password,
      Collection<? extends GrantedAuthority> authorities) {
    super(username, password, authorities);
    this.id = id;
  }

  public Long id() {
    return id;
  }

  /** Kennzeichnet die Anmeldung für Entwürfe im Browser, ohne die Sitzungs-ID offenzulegen */
  public UUID draftSession() {
    return draftSession;
  }

  @Override
  public boolean equals(Object other) {
    return other instanceof StaffPrincipal staff && id.equals(staff.id);
  }

  @Override
  public int hashCode() {
    return id.hashCode();
  }
}
