package de.feswiesbaden.attendance.enums;

/** Definiert die möglichen Tagesstatus für Anwesenheit und Minutenabrechnung */
public enum AttendanceStatus {
  ANWESEND,
  ABWESEND,
  BETRIEB,
  BETRIEBLICH_ENTSCHULDIGT,
  ENTSCHULDIGT,
  MIT_ATTEST_ENTSCHULDIGT;

  /** Prüft, ob der Status zum entschuldigten Minutenkonto beiträgt */
  public boolean excused() {
    return this == ENTSCHULDIGT
        || this == MIT_ATTEST_ENTSCHULDIGT
        || this == BETRIEBLICH_ENTSCHULDIGT;
  }
}
