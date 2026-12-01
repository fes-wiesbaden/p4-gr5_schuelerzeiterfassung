package de.feswiesbaden.attendance;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/** Startet das Backend der RFID-Anwesenheitserfassung */
@SpringBootApplication
public class AttendanceApplication {
  public static void main(String[] args) {
    SpringApplication.run(AttendanceApplication.class, args);
  }
}
