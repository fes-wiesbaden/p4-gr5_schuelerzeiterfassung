package de.feswiesbaden.attendance.login;

import de.feswiesbaden.attendance.enums.Role;
import de.feswiesbaden.attendance.repository.StaffRepository;
import de.feswiesbaden.attendance.repository.StaffRepository.StaffAccount;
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
    StaffAccount account =
        staff
            .findAccount(username)
            .orElseThrow(() -> new UsernameNotFoundException("LOGIN_FAILED"));
    return new StaffPrincipal(
        account.id(),
        account.username(),
        account.passwordHash(),
        List.of(new SimpleGrantedAuthority("ROLE_" + account.role().name())));
  }

  /** Prüft, ob das an eine Sitzung gebundene Konto noch existiert */
  boolean accountExists(long id) {
    return staff.findById(id).isPresent();
  }

  /**
   * Liefert den Anzeigenamen und die Frontend-Rolle admin oder lehrkraft. Ohne Vorname besteht der
   * Name nur aus dem Nachnamen
   */
  public AuthUser currentUser(Authentication authentication) {
    StaffPrincipal principal = (StaffPrincipal) authentication.getPrincipal();
    StaffAccount account =
        staff
            .findAccount(principal.id())
            .orElseThrow(() -> new UsernameNotFoundException("LOGIN_FAILED"));
    return new AuthUser(
        (account.firstName() + " " + account.lastName()).strip(),
        account.role() == Role.ADMINISTRATOR ? "admin" : "lehrkraft",
        // Stundenplan-Entwürfe gibt es nur für die Verwaltung
        account.role() == Role.ADMINISTRATOR ? principal.draftSession() : null);
  }

  /** Name, Frontend-Rolle und Kennung der Anmeldung für Entwürfe im Browser */
  public record AuthUser(String name, String role, UUID draftSession) {}
}
