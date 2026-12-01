import { confirmAction, type ConfirmRequest } from '@/confirm'
import { addDays, formatDate, todayInBerlin } from '@/dateTime'

// Bis zu so vielen Kalendertagen nach dem Fehltag gilt eine Entschuldigung als
// fristgerecht. Danach muss die Lehrkraft sie nicht mehr annehmen
export const EXCUSE_DEADLINE_DAYS = 3

// Trifft auf alle Status zu, die eine Fehlzeit entschuldigen
export function isExcusingStatus(status: string | undefined): boolean {
  return !!status?.endsWith('ENTSCHULDIGT')
}

// Liefert die Fehltage, deren Frist am heutigen Berliner Tag abgelaufen ist
export function lateExcuseDates(
  dates: string | string[],
  today = todayInBerlin()
): string[] {
  return [dates].flat().filter((date) => {
    const deadline = addDays(date, EXCUSE_DEADLINE_DAYS)
    return deadline !== '' && deadline < today
  })
}

// Ergänzt eine Rückfrage um den Fristhinweis. Ohne verspäteten Fehltag bleibt
// sie unverändert
export function withLateExcuseWarning(
  request: ConfirmRequest,
  dates: string | string[],
  today = todayInBerlin()
): ConfirmRequest {
  const late = lateExcuseDates(dates, today)
  if (!late.length) return request
  const days =
    late.length === 1
      ? `Der Fehltag ${formatDate(late[0]!)} liegt`
      : `${late.length} Fehltage (${late.map(formatDate).join(', ')}) liegen`
  const warning = `${days} mehr als ${EXCUSE_DEADLINE_DAYS} Tage zurück. Du bist nicht mehr verpflichtet, die Entschuldigung anzunehmen.`
  return {
    ...request,
    title: 'Frist überschritten – trotzdem entschuldigen?',
    message: request.message ? `${warning} ${request.message}` : warning,
    confirmLabel: 'Trotzdem entschuldigen'
  }
}

// Fragt nur bei überschrittener Frist nach. Liefert false, wenn die Lehrkraft
// die verspätete Entschuldigung ablehnt
export function confirmLateExcuse(dates: string | string[]): Promise<boolean> {
  return lateExcuseDates(dates).length
    ? confirmAction(withLateExcuseWarning({ title: '' }, dates))
    : Promise.resolve(true)
}
