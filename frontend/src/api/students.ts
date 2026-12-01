import type { SchoolClass } from './attendance'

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

// Klasse aus /api/classes mit ihrer Klassenleitung
export interface StudentClass extends SchoolClass {
  classTeacherId: number
}

type Named = Pick<Student, 'firstName' | 'lastName'>

// „Nachname, Vorname“; ohne Vornamen nur der Nachname, ohne hängendes Komma
export function personLabel(person: Named) {
  return [person.lastName, person.firstName].filter(Boolean).join(', ')
}

export const studentLabel = personLabel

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

// Durchsuchbarer Text, der Umschreibungen in beide Richtungen findet:
// „krueger“ und „kruger“ finden „Krüger“, „müller“ findet „Mueller“
export function searchableText(value: string) {
  const key = searchKey(value)
  const digraphs = value
    .toLocaleLowerCase('de-DE')
    .replace(/ä/g, 'ae')
    .replace(/ö/g, 'oe')
    .replace(/ü/g, 'ue')
    .replace(/ß/g, 'ss')
  // Gesucht wird mit searchKey, das aus „ü“ ein „u“ macht
  const withoutDigraphs = key
    .replace(/ae/g, 'a')
    .replace(/oe/g, 'o')
    .replace(/ue/g, 'u')
  return `${key} ${searchKey(digraphs)} ${withoutDigraphs}`
}

// Vergleichsform für Klassenkürzel: zusätzlich ohne Leerzeichen, „10/11 BE“ = „10/11be“
export function classCodeKey(value = '') {
  return normalizeName(value).replace(/ /g, '')
}

// Passt ein Name in der Form „Vorname Nachname“ oder „Nachname, Vorname“?
export function matchesName(student: Named, name: string) {
  const target = normalizeName(name)
  return [
    studentLabel(student),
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
