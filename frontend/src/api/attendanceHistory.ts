import { changeData, loadData } from './client'

// Ein Tag der Wochenhistorie wie im Backend-Record HistoryDay
export interface HistoryDay {
  date: string
  // null an Tagen ohne berechnete Fehlzeit, etwa in der Zukunft
  unexcusedMinutes: number | null
  excusedMinutes: number | null
  lateMinutes: number | null
  didNotArrive: boolean
  absenceLevel: 'FULL' | 'PARTIAL' | null
  canExcuseOpenAbsences: boolean
  editable: boolean
  manualAbsenceMinutes: number
  canCorrectStatus: boolean
  canPlanStatus: boolean
  plannedStatuses: {
    startsAt: string
    endsAt: string
    status: 'ENTSCHULDIGT' | 'BETRIEBLICH_ENTSCHULDIGT'
  }[]
  fullAbsence: 'ABWESEND' | 'ENTSCHULDIGT' | null
  wasPresent: boolean
  canBookMinutes: boolean
  excusals: {
    startsAt: string
    endsAt: string
    status:
      'ENTSCHULDIGT' | 'BETRIEBLICH_ENTSCHULDIGT' | 'MIT_ATTEST_ENTSCHULDIGT'
    reason: string | null
  }[]
  // Geplante Unterrichtsminuten des Tages
  plannedMinutes: number
  // Zwischenstand eines noch laufenden Unterrichtstags
  interim: boolean
  // ABWESEND ist trotz erfasster Anwesenheit zulässig, wenn kein Scan vorliegt
  canMarkAbsent: boolean
  // Wirksame händische Einträge des Tages samt Vermerk
  manualAbsenceEntries: { minutes: number; note: string | null }[]
  // Noch zulässige händische Fehlminuten: geplanter Unterricht abzüglich der
  // bereits berechneten und händischen Fehlminuten
  manualAbsenceLimit: number
  // Der Tag hat Entschuldigungen oder Vormerkungen, die sich zurücknehmen lassen
  canRevokeExcusals: boolean
}

export interface HistoryWeek {
  startsOn: string
  endsOn: string
  days: HistoryDay[]
}

export function loadAttendanceWeek(studentId: number, date: string) {
  return loadData<HistoryWeek>(
    `/api/students/${studentId}/attendance/week?date=${date}`
  )
}

// Die Änderungen liefern `{ changed }`; false heißt, der Tag war schon so eingetragen
export function excuseOpenAbsences(studentId: number, date: string) {
  return changeData(
    `/api/students/${studentId}/attendance/${date}/open-absence-excuses`,
    'POST',
    {}
  )
}

export function addManualAbsence(
  studentId: number,
  date: string,
  minutes: number,
  requestId: string,
  note: string
) {
  return changeData(
    `/api/students/${studentId}/attendance/${date}/manual-absence-minutes`,
    'POST',
    { minutes, requestId, note }
  )
}

export function excuseSchoolDay(studentId: number, date: string) {
  return changeData(
    `/api/students/${studentId}/attendance/${date}/school-day-excuses`,
    'POST',
    {}
  )
}

export function correctStatusPeriod(
  studentId: number,
  date: string,
  status: string,
  startsAt: string,
  endsAt: string
) {
  return changeData(
    `/api/students/${studentId}/attendance/${date}/status-periods`,
    'POST',
    { status, startsAt, endsAt }
  )
}

export function removeManualAbsence(studentId: number, date: string) {
  return changeData(
    `/api/students/${studentId}/attendance/${date}/manual-absence-minutes`,
    'DELETE'
  )
}

export function revokeExcusals(studentId: number, date: string) {
  return changeData(
    `/api/students/${studentId}/attendance/${date}/excuses`,
    'DELETE'
  )
}

export interface CalendarDay {
  date: string
  // Tag liegt in einem zugeordneten Unterrichtsblock und hat Unterricht
  lessonDay: boolean
  // An diesem Tag gibt es Fehlminuten
  absent: boolean
}

export function loadAttendanceCalendar(
  studentId: number,
  from: string,
  to: string
) {
  return loadData<CalendarDay[]>(
    `/api/students/${studentId}/attendance/calendar?from=${from}&to=${to}`
  )
}
