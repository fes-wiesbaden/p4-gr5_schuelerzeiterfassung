export interface Student {
  id: number
  firstName: string
  lastName: string
  birthDate: string
  classId: number
  excusedMinutes: number
  unexcusedMinutes: number
  excusedDays: number
  unexcusedDays: number
  excusedHours: number
  unexcusedHours: number
  // Fehlminuten ohne ganze Fehltage; aus ihnen entstehen die Zeugnisstunden
  excusedPartialMinutes: number
  unexcusedPartialMinutes: number
}

type Named = Pick<Student, 'firstName' | 'lastName'>

// „Nachname, Vorname“; ohne Vornamen nur der Nachname, ohne hängendes Komma
export function personLabel(person: Named) {
  return [person.lastName, person.firstName].filter(Boolean).join(', ')
}

// Vergleichsform für Namen: ohne Groß-/Kleinschreibung und doppelte Leerzeichen
export function normalizeName(value = '') {
  return value
    .normalize()
    .trim()
    .replace(/\s+/g, ' ')
    .toLocaleLowerCase('de-DE')
}

// Suchform ohne Groß-/Kleinschreibung und Akzente: „ozdemir“ findet „Özdemir“
export function searchKey(value: string) {
  return value
    .toLocaleLowerCase('de-DE')
    .normalize('NFD')
    .replace(/[\u0300-\u036f]/g, '')
}

// Kleinschreibung mit umschriebenen Umlauten: „Müller“ wird „mueller“
function withDigraphs(value: string) {
  return value
    .toLocaleLowerCase('de-DE')
    .replace(/ä/g, 'ae')
    .replace(/ö/g, 'oe')
    .replace(/ü/g, 'ue')
    .replace(/ß/g, 'ss')
}

// Durchsuchbarer Text, der Umschreibungen in beide Richtungen findet:
// „krueger“ und „kruger“ finden „Krüger“, „müller“ findet „Mueller“
export function searchableText(value: string) {
  const key = searchKey(value)
  const digraphs = withDigraphs(value)
  // Gesucht wird mit searchKey, das aus „ü“ ein „u“ macht
  const withoutDigraphs = key
    .replace(/ae/g, 'a')
    .replace(/oe/g, 'o')
    .replace(/ue/g, 'u')
  return `${key} ${searchKey(digraphs)} ${withoutDigraphs}`
}

// Vergleichsform für Klassenkürzel wie im Backend (TimetableDraftService.normalize):
// ohne Groß-/Kleinschreibung, Leer- und Sonderzeichen, „10/11 BE“ = „10-11be“
export function classCodeKey(value = '') {
  return withDigraphs(value).replace(/[^\p{L}\p{N}]/gu, '')
}

// Passt ein Name in der Form „Vorname Nachname“ oder „Nachname, Vorname“?
export function matchesName(student: Named, name: string) {
  const target = normalizeName(name)
  return [
    personLabel(student),
    `${student.firstName} ${student.lastName}`
  ].some((candidate) => normalizeName(candidate) === target)
}

// Klasse eines eindeutig benannten Schülers, sonst undefined
export function classOfNamedStudent(
  students: Pick<Student, 'firstName' | 'lastName' | 'classId'>[],
  name: string
) {
  const matches = students.filter((student) => matchesName(student, name))
  return matches.length === 1 ? matches[0]!.classId : undefined
}

export function formatAbsenceTotals(days: number, hours: number) {
  return `${days} ${days === 1 ? 'Tag' : 'Tage'} · ${hours} ${hours === 1 ? 'Stunde' : 'Stunden'}`
}
