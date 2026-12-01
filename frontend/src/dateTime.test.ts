import { expect, it } from 'vitest'

import {
  addDays,
  formatCalendarWeek,
  formatTime,
  isClockTime,
  parseGermanDate
} from './dateTime'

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
