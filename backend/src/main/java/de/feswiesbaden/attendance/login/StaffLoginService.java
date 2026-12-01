package de.feswiesbaden.attendance.login;

import de.feswiesbaden.attendance.entities.Staff;
import de.feswiesbaden.attendance.enums.Role;
import java.util.List;
import java.util.UUID;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;

/** Lädt Mitarbeiterkonten für Anmeldung, Sitzungsprüfung und Nutzeranzeige */
@Service
public class StaffLoginService implements UserDetailsService {
  private final StaffRepository staff;

  public StaffLoginService(StaffRepository staff) {
    this.staff = staff;
  }

  /**
   * Lädt Passwort-Hash und Rolle für die Prüfung durch Spring Security. Fehlende Konten melden
   * denselben neutralen Fehler wie ein falsches Passwort
   */
  @Override
  public UserDetails loadUserByUsername(String username) {
    Staff account =
        staff
            .findByUsername(username)
            .orElseThrow(() -> new UsernameNotFoundException("LOGIN_FAILED"));
    return new StaffPrincipal(
        account.getId(),
        account.getUsername(),
        account.getPasswordHash(),
        List.of(new SimpleGrantedAuthority("ROLE_" + account.getRole().name())));
  }

  /** Prüft, ob das an eine Sitzung gebundene Konto noch existiert */
  boolean accountExists(long id) {
    return staff.existsById(id);
  }

  /** Liefert Vor- und Nachnamen sowie die Frontend-Rolle admin oder lehrkraft */
  public AuthUser currentUser(Authentication authentication) {
    StaffPrincipal principal = (StaffPrincipal) authentication.getPrincipal();
    Staff account =
        staff
            .findById(principal.id())
            .orElseThrow(() -> new UsernameNotFoundException("LOGIN_FAILED"));
    return new AuthUser(
        account.getFirstName() + " " + account.getLastName(),
        account.getRole() == Role.ADMINISTRATOR ? "admin" : "lehrkraft",
        principal.draftSession());
  }

  /** Name, Frontend-Rolle und Kennung der Anmeldung für Entwürfe im Browser */
  public record AuthUser(String name, String role, UUID draftSession) {}
}
