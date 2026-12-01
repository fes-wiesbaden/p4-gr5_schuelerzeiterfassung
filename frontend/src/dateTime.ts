// Gemeinsame Helfer für Datum und Uhrzeit. Die Schule rechnet immer in
// Berliner Zeit, unabhängig von der Zeitzone des Browsers

const BERLIN = 'Europe/Berlin'

// Liefert den Berliner Kalendertag als YYYY-MM-DD
export function berlinDate(at: Date): string {
  return new Intl.DateTimeFormat('sv-SE', { timeZone: BERLIN }).format(at)
}

export function todayInBerlin(): string {
  return berlinDate(new Date())
}

// Liefert die Berliner Uhrzeit als HH:MM
export function berlinTime(at: Date): string {
  return new Intl.DateTimeFormat('de-DE', {
    timeZone: BERLIN,
    hour: '2-digit',
    minute: '2-digit',
    hourCycle: 'h23'
  }).format(at)
}

// Wandelt Berliner Datum und Uhrzeit unabhängig von der Zeitzone des Browsers
// in einen sekundengenauen UTC-Zeitpunkt um
// Vereinfachung: Der Offset wird zur als UTC gelesenen Uhrzeit bestimmt. In der
// Stunde der nächtlichen Zeitumstellung kann er um eine Stunde abweichen; das
// genügt, weil dann kein Unterricht stattfindet
export function berlinInstant(date: string, time: string): string {
  const local = `${date}T${time.length === 5 ? time + ':00' : time}`
  const offset = new Intl.DateTimeFormat('en-US', {
    timeZone: BERLIN,
    timeZoneName: 'longOffset'
  })
    .formatToParts(new Date(`${local}Z`))
    .find((part) => part.type === 'timeZoneName')!
    .value.replace('GMT', '')
  return new Date(`${local}${offset}`).toISOString()
}

// Zeitpunkt aus dem Backend als Berliner Datum mit Uhrzeit, etwa in den Logs
export function formatDateTime(at: string): string {
  return new Intl.DateTimeFormat('de-DE', {
    timeZone: BERLIN,
    dateStyle: 'medium',
    timeStyle: 'medium'
  }).format(new Date(at))
}

export const timePattern = '(?:[01][0-9]|2[0-3]):[0-5][0-9]'

// Gemeinsame Hinweise für Datums- und Zeitfelder
export const dateHint = 'Gib ein gültiges Datum im Format TT.MM.JJJJ ein.'
export const timeHint =
  'Gib die Uhrzeit im Format HH:MM ein, zum Beispiel 08:00.'

const clockTime = new RegExp(`^${timePattern}$`)

// Prüft eine Uhrzeit im Format HH:MM
export function isClockTime(value: string): boolean {
  return clockTime.test(value)
}

// Zeigt Uhrzeiten als HH:MM, auch wenn die Daten Sekunden enthalten
export function formatTime(time: string): string {
  return /^\d{2}:\d{2}:\d{2}$/.test(time) ? time.slice(0, 5) : time
}

export function toCalendarDate(value: string): Date | null {
  if (!/^\d{4}-\d{2}-\d{2}$/.test(value)) return null
  const date = new Date(value + 'T12:00:00')
  return Number.isFinite(date.getTime()) && toIsoDate(date) === value
    ? date
    : null
}

export function toIsoDate(date: Date): string {
  const year = String(date.getFullYear()).padStart(4, '0')
  const month = String(date.getMonth() + 1).padStart(2, '0')
  const day = String(date.getDate()).padStart(2, '0')
  return `${year}-${month}-${day}`
}

// Verschiebt ein ISO-Datum um ganze Tage; ein ungültiges Datum ergibt ''
export function addDays(iso: string, days: number): string {
  const date = toCalendarDate(iso)
  if (!date) return ''
  date.setDate(date.getDate() + days)
  return toIsoDate(date)
}

export function formatDate(iso: string): string {
  const [year, month, day] = iso.split('-')
  return day && month && year ? `${day}.${month}.${year}` : '—'
}

export function parseGermanDate(text: string): string | null {
  const match = text.trim().match(/^(\d{1,2})\.(\d{1,2})\.(\d{4})$/)
  if (!match) return null
  const [, day, month, year] = match
  const iso = `${year}-${month?.padStart(2, '0')}-${day?.padStart(2, '0')}`
  return toCalendarDate(iso) ? iso : null
}

export function formatCalendarWeek(iso: string): string {
  if (!toCalendarDate(iso)) return ''
  const thursday = new Date(iso + 'T00:00:00Z')
  thursday.setUTCDate(thursday.getUTCDate() + 4 - (thursday.getUTCDay() || 7))
  const year = thursday.getUTCFullYear()
  const first = new Date(thursday)
  first.setUTCMonth(0, 1)
  const week =
    Math.floor((thursday.getTime() - first.getTime()) / (7 * 86_400_000)) + 1
  return `${week}. KW ${year}`
}
