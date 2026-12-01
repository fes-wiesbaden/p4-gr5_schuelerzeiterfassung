import { expect, it, vi } from 'vitest'

import { changeData, errorText, problemText } from './client'

it('zeigt eigene Hinweise und ersetzt englische Browserfehler', () => {
  const fallback = 'Server nicht erreichbar.'
  expect(errorText(new Error('Eigener Hinweis.'), fallback)).toBe(
    'Eigener Hinweis.'
  )
  expect(errorText(new TypeError('Failed to fetch'), fallback)).toBe(fallback)
  expect(errorText(new SyntaxError('Unexpected token'), fallback)).toBe(
    fallback
  )
})

it.each([
  ['CLASS_HAS_STUDENTS', 409, 'Die Klasse hat noch Schüler'],
  [undefined, 401, 'Sitzung ist abgelaufen'],
  [undefined, 403, 'fehlt dir die Berechtigung'],
  ['NOT_FOUND', 404, 'Der Eintrag wurde nicht gefunden'],
  [undefined, 409, 'inzwischen geändert'],
  [undefined, 500, 'Der Server hat einen Fehler gemeldet'],
  [undefined, 400, 'unvollständig oder ungültig']
])('erklärt Code %s mit HTTP %i verständlich', (code, status, text) => {
  expect(problemText(code, status)).toContain(text)
})

it('bevorzugt den Wortlaut der Aufrufstelle', () => {
  expect(
    problemText('NOT_FOUND', 404, {
      NOT_FOUND: 'Die Klasse gibt es nicht mehr.'
    })
  ).toBe('Die Klasse gibt es nicht mehr.')
})

// Listen und Klassenlotse schreiben beide über changeData
it.each([
  ['POST', 'bereits vorhanden'],
  ['DELETE', 'wird noch verwendet']
] as const)(
  'nennt bei MASTER_DATA_CONFLICT für %s den passenden Grund',
  async (method, text) => {
    vi.stubGlobal(
      'fetch',
      vi
        .fn()
        .mockResolvedValue(
          Response.json({ code: 'MASTER_DATA_CONFLICT' }, { status: 409 })
        )
    )
    await expect(changeData('/api/rooms', method, {})).rejects.toThrow(text)
  }
)
