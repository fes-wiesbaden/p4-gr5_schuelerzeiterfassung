import { loadData } from './client'

export interface RawScanEntry {
  scanId: string
  scannedAt: string
  student: string | null
  classCode: string | null
}

export interface AuditEntry {
  id: number
  // Zeitpunkt, ab dem die Änderung wirkt
  occurredAt: string
  // Zeitpunkt, an dem die Änderung gebucht wurde
  recordedAt: string
  eventType: AuditEventType
  student: string
  classCode: string
  // Lehrkraft mit Benutzername, Terminal mit Raum oder System
  actor: string
  oldStatus: string | null
  newStatus: string | null
  unexcusedMinutesDelta: number
  excusedMinutesDelta: number
}

export interface LogPage<T> {
  items: T[]
  total: number
}

// Ereignistypen wie im Backend-Enum AuditEventType. Das Backend sortiert die
// Spalte „Ereignis“ alphabetisch nach diesen Texten (LogRepository.AUDIT_SORT);
// ein geänderter Text braucht dort die passende Reihenfolge
export const EVENT_LABELS = {
  SCAN: 'Scan',
  STATUS_CHANGE: 'Statuskorrektur',
  DAILY_CLOSE: 'Tagesabschluss',
  ACCOUNT_RESET: 'Kontenreset',
  MANUAL_ABSENCE_MINUTES: 'Manuelle Fehlminuten',
  LESSON_CANCELLATION: 'Unterrichtsausfall',
  TIMED_EXCUSAL: 'Zeitlich befristete Entschuldigung',
  EXCUSAL_REVOCATION: 'Rücknahme von Entschuldigungen',
  EXCUSAL_PERIOD_END: 'Ende eines Entschuldigungszeitraums'
} as const

export type AuditEventType = keyof typeof EVENT_LABELS

export function loadLogPage<T>(
  kind: 'raw-scans' | 'audits',
  params: Record<string, string | number>
): Promise<LogPage<T>> {
  const query = new URLSearchParams()
  for (const [key, value] of Object.entries(params)) {
    if (value !== '') query.set(key, String(value))
  }
  return loadData(`/api/logs/${kind}?${query}`)
}
