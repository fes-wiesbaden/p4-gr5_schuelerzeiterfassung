import { expect, it } from 'vitest'

import {
  addDays,
  berlinDate,
  berlinInstant,
  berlinTime,
  formatCalendarWeek,
  formatTime,
  isClockTime,
  parseGermanDate
} from './dateTime'

it.each([
  ['2026-09-14', '07:45', '2026-09-14T05:45:00.000Z'],
  ['2026-12-14', '07:45', '2026-12-14T06:45:00.000Z']
])('rechnet Berliner Zeit %s %s in UTC %s um', (date, time, expected) => {
  expect(berlinInstant(date, time)).toBe(expected)
})

it('liefert Berliner Tag und Uhrzeit unabhängig vom UTC-Datum', () => {
  const at = new Date('2026-09-13T22:30:00Z')

  expect(berlinDate(at)).toBe('2026-09-14')
  expect(berlinTime(at)).toBe('00:30')
})

it('berechnet die Kalenderwoche auch beim Jahreswechsel nach ISO', () => {
  expect(formatCalendarWeek('2027-01-01')).toBe('53. KW 2026')
  expect(formatCalendarWeek('2027-01-04')).toBe('1. KW 2027')
})

it('zeigt Uhrzeiten ohne Sekunden und prüft das Format HH:MM', () => {
  expect(formatTime('08:15:00')).toBe('08:15')
  expect(formatTime('08:15')).toBe('08:15')
  expect(isClockTime('08:15')).toBe(true)
  expect(isClockTime('8:15')).toBe(false)
  expect(isClockTime('24:00')).toBe(false)
})

it('verschiebt Tage über Monatsgrenzen und lehnt ungültige Daten ab', () => {
  expect(addDays('2026-02-28', 1)).toBe('2026-03-01')
  expect(addDays('2027-01-01', -1)).toBe('2026-12-31')
  expect(addDays('2026-02-30', 1)).toBe('')
})

// Ungültige Tage wie der 31.02. prüft GermanDateInput.test.ts
it('liest deutsche Daten auch mit einstelligem Tag und Monat', () => {
  expect(parseGermanDate('1.3.2026')).toBe('2026-03-01')
})
