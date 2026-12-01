package de.feswiesbaden.attendance.config;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Stellt die gemeinsame UTC-Uhr bereit und rechnet zwischen gespeicherter UTC-Zeit und Berliner
 * Schulzeit um. Die Datenbank speichert Zeitpunkte als UTC-Zeit ohne Zeitzone, Unterrichtszeiten
 * und Kalendertage gelten in Berlin
 */
@Configuration
public class TimeConfig {
  /** Zeitzone der Schule */
  public static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");

  /** Liefert die Systemuhr mit UTC als Zeitzone */
  @Bean
  Clock clock() {
    return Clock.systemUTC();
  }

  /** Liefert den heutigen Berliner Kalendertag */
  public static LocalDate berlinToday(Clock clock) {
    return clock.instant().atZone(BERLIN).toLocalDate();
  }

  /** Wandelt einen Zeitpunkt in die gespeicherte Form als UTC-Zeit ohne Zeitzone um */
  public static LocalDateTime utc(Instant instant) {
    return LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
  }

  /** Wandelt eine gespeicherte UTC-Zeit in Berliner Ortszeit um */
  public static ZonedDateTime inBerlin(LocalDateTime utc) {
    return utc.atOffset(ZoneOffset.UTC).atZoneSameInstant(BERLIN);
  }

  /** Wandelt eine gespeicherte UTC-Zeit in den Berliner Kalendertag um */
  public static LocalDate berlinDate(LocalDateTime utc) {
    return inBerlin(utc).toLocalDate();
  }

  /** Wandelt eine Uhrzeit des Berliner Kalendertags, etwa eines Slots, in UTC um */
  public static LocalDateTime teachingTime(LocalDate date, LocalTime time) {
    return utc(date.atTime(time).atZone(BERLIN).toInstant());
  }
}
