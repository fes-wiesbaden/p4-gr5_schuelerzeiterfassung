import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import { createPinia } from 'pinia'
import PrimeVue from 'primevue/config'
import { afterEach, expect, it } from 'vitest'

import { stubApi } from '../../test/stubApi'
import ExcusalDraft from './ExcusalDraft.vue'

enableAutoUnmount(afterEach)

it('erklärt den fehlenden Attest-Haken und führt unveränderte Tage in der Vorschau auf', async () => {
  const fetchMock = stubApi({
    '/api/classes': [{ id: 1, classCode: 'A1' }],
    '/api/classes/1/students': [
      {
        id: 3,
        firstName: 'Robin',
        lastName: 'Beispiel',
        birthDate: '2009-01-01'
      }
    ],
    '/api/assistant/excusals/preview': {
      id: 'demo',
      impact: {
        unexcusedRemoved: 0,
        excusedAdded: 0,
        days: [
          {
            date: '2025-09-15',
            pending: false,
            before: 'ABWESEND',
            after: 'ENTSCHULDIGT',
            unexcusedRemoved: 0,
            excusedAdded: 0
          }
        ]
      }
    }
  })
  const wrapper = mount(ExcusalDraft, {
    props: {
      hint: {
        classCode: 'A1',
        studentName: 'Robin Beispiel',
        date: '2025-09-15',
        endDate: '2025-09-17',
        scope: 'range'
      }
    },
    global: { plugins: [createPinia(), PrimeVue] }
  })
  await flushPromises()

  await wrapper.get('form').trigger('submit')
  await flushPromises()
  expect(wrapper.get('[role="alert"]').text()).toContain(
    'Setze den Haken bei „Ein Attest liegt vor“'
  )
  expect(fetchMock.mock.calls.some(([url]) => url.endsWith('/preview'))).toBe(
    false
  )

  await wrapper.get('input[type="checkbox"]').setValue(true)
  await wrapper.get('form').trigger('submit')
  await flushPromises()
  const days = wrapper.findAll('.excusal__days li').map((li) => li.text())
  expect(days).toHaveLength(3)
  expect(days[0]).toContain('1 entschuldigter Fehltag')
  expect(days[1]).toContain('16.09.2025')
  expect(days[1]).toContain('keine Änderung')
})
