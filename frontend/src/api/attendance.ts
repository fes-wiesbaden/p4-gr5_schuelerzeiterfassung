import { changeData, loadData } from './client'

// Tagesstatus wie im Backend-Enum AttendanceStatus
export const STATUS_LABELS = {
  ANWESEND: 'Anwesend',
  ABWESEND: 'Abwesend',
  BETRIEB: 'Im Betrieb',
  BETRIEBLICH_ENTSCHULDIGT: 'Betrieblich entschuldigt',
  ENTSCHULDIGT: 'Entschuldigt',
  MIT_ATTEST_ENTSCHULDIGT: 'Mit Attest entschuldigt'
} as const

export type AttendanceStatus = keyof typeof STATUS_LABELS

// Anzeigetext eines Status; unbekannte Werte erscheinen unverändert
export function statusLabel(status: string): string {
  return STATUS_LABELS[status as AttendanceStatus] ?? status
}

export interface DailyStudent {
  studentId: number
  firstName: string
  lastName: string
  status: AttendanceStatus
  unexcusedMinutes: number
  wasPresent: boolean
  fullAbsence: 'ABWESEND' | 'ENTSCHULDIGT' | null
  manualAbsenceMinutes: number
  excusedMinutes: number
  // ABWESEND ist trotz erfasster Anwesenheit zulässig, wenn kein Scan vorliegt
  canMarkAbsent: boolean
  birthDate: string
}

export interface CurrentClass {
  classId: number | null
  serverTime: string
}

// Kurze Erklärung je Status für Auswahllisten und Hilfetexte
export const STATUS_HINTS: Record<AttendanceStatus, string> = {
  ANWESEND: 'Nimmt am Unterricht teil.',
  ABWESEND: 'Fehlt unentschuldigt.',
  BETRIEB: 'Ist im Ausbildungsbetrieb – zählt nicht als Fehlzeit.',
  BETRIEBLICH_ENTSCHULDIGT:
    'Fehlt aus betrieblichen Gründen – zählt als entschuldigt.',
  ENTSCHULDIGT: 'Fehlt mit Entschuldigung.',
  MIT_ATTEST_ENTSCHULDIGT: 'Fehlt mit ärztlichem Attest.'
}

// Klasse aus /api/classes wie im Backend-Record SchoolClassRepository.ClassData
export interface SchoolClass {
  id: number
  classCode: string
  classTeacherId: number
  blockPlanId: number
  timetableId: number
}

export function loadClasses(signal?: AbortSignal) {
  return loadData<SchoolClass[]>('/api/classes', signal)
}

// Nach Stundenplan vorausgewählte Klasse und aktuelle Serverzeit
export function loadCurrentClass(signal?: AbortSignal) {
  return loadData<CurrentClass>('/api/attendance/current-class', signal)
}

// Tagesstatus aller Schüler einer Klasse an einem Berliner Kalendertag
export function loadClassAttendance(
  classId: number,
  date: string,
  signal?: AbortSignal
) {
  return loadData<DailyStudent[]>(
    `/api/classes/${classId}/attendance?date=${date}`,
    signal
  )
}

// Ändert den Status ab dem angegebenen Zeitpunkt. `changed` ist false, wenn
// der Status bereits galt
export function correctStatus(
  studentId: number,
  date: string,
  status: AttendanceStatus,
  occurredAt: string
) {
  return changeData(
    `/api/students/${studentId}/attendance/${date}/status-corrections`,
    'POST',
    { status, occurredAt }
  )
}
