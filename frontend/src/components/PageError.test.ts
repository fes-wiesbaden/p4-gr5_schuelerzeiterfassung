import { flushPromises, mount } from '@vue/test-utils'
import { expect, it } from 'vitest'

import { notice, showNotice } from '@/notice'
import PageError from './PageError.vue'

it('schließt eine ältere Erfolgsmeldung, sobald ein Fehler erscheint', async () => {
  showNotice('Raum angelegt.')
  const wrapper = mount(PageError, {
    props: { message: '' },
    attachTo: document.body
  })
  await flushPromises()
  expect(notice.value).toBe('Raum angelegt.')

  await wrapper.setProps({ message: 'Speichern nicht möglich.' })
  await flushPromises()
  expect(notice.value).toBe('')
})
