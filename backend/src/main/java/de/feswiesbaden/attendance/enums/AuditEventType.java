package de.feswiesbaden.attendance.enums;

/** Unterscheidet die Arten von Ereignissen im Änderungsprotokoll */
public enum AuditEventType {
  SCAN,
  STATUS_CHANGE,
  DAILY_CLOSE,
  ACCOUNT_RESET,
  MANUAL_ABSENCE_MINUTES,
  TIMED_EXCUSAL,
  LESSON_CANCELLATION,
  EXCUSAL_REVOCATION,
  EXCUSAL_PERIOD_END
}
