import { flushPromises, mount } from '@vue/test-utils'
import PrimeVue from 'primevue/config'
import { expect, it, vi } from 'vitest'
import StudentRfidCards from './StudentRfidCards.vue'

// Beantwortet die Kartenübersicht aus `assignments`; Änderungen gelingen
function stubFetch(assignments: { studentId: number; rfidUid: string }[]) {
  const fetchMock = vi.fn<
    (url: string, init?: RequestInit) => Promise<Response>
  >(async (url, init) => {
    if (url === '/api/students/rfid-uids') return Response.json(assignments)
    if (init?.method === 'PUT') {
      const body = JSON.parse(String(init.body)) as { uid: string }
      assignments.push({ studentId: 1, rfidUid: body.uid })
    }
    return new Response(null, { status: 204 })
  })
  vi.stubGlobal('fetch', fetchMock)
  return fetchMock
}

async function mountCards() {
  const wrapper = mount(StudentRfidCards, {
    props: { studentId: 1 },
    global: { plugins: [PrimeVue] }
  })
  await flushPromises()
  return wrapper
}

it('zeigt die zugeordnete Karte und bietet Ändern und Entfernen an', async () => {
  stubFetch([
    { studentId: 2, rfidUid: 'AAAAAAAA' },
    { studentId: 1, rfidUid: '0123ABCD' }
  ])

  const wrapper = await mountCards()

  expect(wrapper.text()).toContain('Zugeordnete Karte: 0123ABCD')
  expect(wrapper.text()).not.toContain('AAAAAAAA')
  expect(wrapper.text()).toContain('Karte ändern')
  expect(wrapper.text()).toContain('Karte entfernen')
})

it('ordnet einem Schüler ohne Karte eine Karte zu und zeigt sie danach an', async () => {
  const fetchMock = stubFetch([])

  const wrapper = await mountCards()
  expect(wrapper.text()).toContain('Noch keine Karte zugeordnet.')
  expect(wrapper.text()).not.toContain('Karte entfernen')

  await wrapper.get('input').setValue('0123abcd')
  await wrapper.get('form').trigger('submit')
  await flushPromises()

  expect(fetchMock).toHaveBeenCalledWith(
    '/api/students/1/rfid-uid',
    expect.objectContaining({ method: 'PUT' })
  )
  expect(wrapper.text()).toContain('Zugeordnete Karte: 0123abcd')
})
