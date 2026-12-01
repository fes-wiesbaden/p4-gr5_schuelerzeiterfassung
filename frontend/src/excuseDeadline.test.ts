import { afterEach, expect, it, vi } from 'vitest'

import {
  confirmLateExcuse,
  isExcusingStatus,
  lateExcuseDates,
  withLateExcuseWarning
} from '@/excuseDeadline'

afterEach(() => {
  vi.useRealTimers()
  vi.restoreAllMocks()
})

it('lässt drei Tage nach dem Fehltag als fristgerecht gelten', () => {
  expect(lateExcuseDates('2026-11-10', '2026-11-13')).toEqual([])
  expect(lateExcuseDates('2026-11-10', '2026-11-14')).toEqual(['2026-11-10'])
  expect(lateExcuseDates('2026-11-20', '2026-11-14')).toEqual([])
})

it('rechnet die Frist über Monatsgrenzen', () => {
  expect(lateExcuseDates('2026-11-29', '2026-12-02')).toEqual([])
  expect(lateExcuseDates('2026-11-29', '2026-12-03')).toEqual(['2026-11-29'])
})

it('erkennt nur entschuldigende Status', () => {
  expect(isExcusingStatus('ENTSCHULDIGT')).toBe(true)
  expect(isExcusingStatus('MIT_ATTEST_ENTSCHULDIGT')).toBe(true)
  expect(isExcusingStatus('BETRIEBLICH_ENTSCHULDIGT')).toBe(true)
  expect(isExcusingStatus('ANWESEND')).toBe(false)
  expect(isExcusingStatus('ABWESEND')).toBe(false)
  expect(isExcusingStatus(undefined)).toBe(false)
})

it('ergänzt die Rückfrage nur bei überschrittener Frist', () => {
  const request = { title: 'Entschuldigen?', message: 'Wird entschuldigt.' }
  expect(withLateExcuseWarning(request, '2026-11-12', '2026-11-14')).toBe(
    request
  )
  expect(
    withLateExcuseWarning(request, ['2026-11-09', '2026-11-12'], '2026-11-14')
  ).toEqual({
    title: 'Frist überschritten – trotzdem entschuldigen?',
    message:
      'Der Fehltag 09.11.2026 liegt mehr als 3 Tage zurück. Du bist nicht mehr verpflichtet, die Entschuldigung anzunehmen. Wird entschuldigt.',
    confirmLabel: 'Trotzdem entschuldigen'
  })
})

it('fragt nur bei überschrittener Frist nach', async () => {
  vi.useFakeTimers()
  vi.setSystemTime(new Date('2026-11-14T10:00:00Z'))
  const confirm = vi.spyOn(window, 'confirm').mockReturnValue(false)

  expect(await confirmLateExcuse('2026-11-12')).toBe(true)
  expect(confirm).not.toHaveBeenCalled()

  expect(await confirmLateExcuse('2026-11-10')).toBe(false)
  expect(confirm).toHaveBeenCalledOnce()

  confirm.mockReturnValue(true)
  expect(await confirmLateExcuse('2026-11-10')).toBe(true)
})
