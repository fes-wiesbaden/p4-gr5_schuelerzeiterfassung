import { expect, it } from 'vitest'

import { classCodeKey, searchableText, searchKey } from './students'

// Die Listen suchen mit searchKey(Eingabe) im Text aus searchableText(Name)
it.each([
  ['krueger', 'Krüger'],
  ['kruger', 'Krüger'],
  ['Müller', 'Mueller'],
  ['ozdemir', 'Özdemir'],
  ['strasse', 'Straße']
])('findet „%s“ in „%s“', (query, name) => {
  expect(searchableText(name)).toContain(searchKey(query))
})

// Wie im Backend: Der Stundenplan vom Bild wird so einer vorhandenen Klasse zugeordnet
it('vergleicht Klassenkürzel ohne Groß-/Kleinschreibung und Sonderzeichen', () => {
  expect(classCodeKey('10-11-12BE14')).toBe(classCodeKey('10/11/12 be14'))
  expect(classCodeKey('10/11/12BE14')).not.toBe(classCodeKey('10/11/12BE15'))
})
