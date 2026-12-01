import { expect, it } from 'vitest'

import { searchableText, searchKey } from './students'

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
