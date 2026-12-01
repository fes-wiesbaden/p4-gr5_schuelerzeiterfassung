import { afterEach, expect, it, vi } from 'vitest'

import { validityProblem } from './timetableImport'

afterEach(() => {
  vi.useRealTimers()
})

it('lässt den Plan einer bestehenden Klasse frühestens ab dem Berliner Folgetag gelten', () => {
  // 30.11.2026, 23:30 UTC ist in Berlin bereits der 01.12.2026
  vi.useFakeTimers({ toFake: ['Date'] })
  vi.setSystemTime(new Date('2026-11-30T23:30:00Z'))

  expect(validityProblem('2026-12-01', '', true)).toContain(
    'frühestens ab morgen'
  )
  expect(validityProblem('2026-12-02', '', true)).toBe('')
  // Eine neue Klasse hat keine Vergangenheit
  expect(validityProblem('2026-12-01', '', false)).toBe('')
  expect(validityProblem('', '', false)).toBe('Wähle, ab wann der Plan gilt.')
  expect(validityProblem('2026-12-07', '2026-12-04', false)).toBe(
    'Das Ende darf nicht vor dem Beginn liegen.'
  )
})
