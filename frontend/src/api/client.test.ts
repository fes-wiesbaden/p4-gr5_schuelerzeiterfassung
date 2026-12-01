import { expect, it } from 'vitest'

import { errorText } from './client'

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
