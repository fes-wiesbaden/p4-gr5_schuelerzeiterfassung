import { flushPromises, mount, RouterLinkStub } from '@vue/test-utils'
import { createPinia } from 'pinia'
import PrimeVue from 'primevue/config'
import { expect, it, vi } from 'vitest'
import { routeLocationKey, routerKey } from 'vue-router'
import type { Student } from '@/api/students'
import { useAuthStore } from '@/stores/auth'
import StudentsView from './StudentsView.vue'

const classes = [
  { id: 1, classCode: 'Eigene Klasse', classTeacherId: 11 },
  { id: 2, classCode: 'Unterrichtete Klasse', classTeacherId: 42 }
]

// Beantwortet Klassen und eigene Mitarbeiter-ID; Schreibzugriffe mit `{ id: 4 }`
function stubFetch(students: Student[] = []) {
  const fetchMock = vi.fn(async (url: string, init?: RequestInit) => {
    if (init?.method === 'POST')
      return Response.json({ id: 4 }, { status: 201 })
    if (url === '/api/classes') return Response.json(classes)
    if (url === '/api/staff-id') return Response.json(11)
    if (url === '/api/students/rfid-uids') return Response.json([])
    return Response.json(students)
  })
  vi.stubGlobal('fetch', fetchMock)
  return fetchMock
}

async function mountAsTeacher() {
  const pinia = createPinia()
  useAuthStore(pinia).user = { name: 'Lehrkraft', role: 'lehrkraft' }
  const wrapper = mount(StudentsView, {
    global: {
      plugins: [pinia, PrimeVue],
      provide: {
        [routeLocationKey as symbol]: { query: {} },
        [routerKey as symbol]: { replace: vi.fn() }
      },
      stubs: { RouterLink: RouterLinkStub }
    }
  })
  await flushPromises()
  return wrapper
}

function student(
  id: number,
  lastName: string,
  unexcused: {
    minutes: number
    days: number
    hours: number
    partialMinutes: number
  }
): Student {
  return {
    id,
    firstName: 'Kim',
    lastName,
    birthDate: '2010-01-01',
    classId: 1,
    excusedMinutes: 0,
    unexcusedMinutes: unexcused.minutes,
    excusedDays: 0,
    unexcusedDays: unexcused.days,
    excusedHours: 0,
    unexcusedHours: unexcused.hours,
    excusedPartialMinutes: 0,
    unexcusedPartialMinutes: unexcused.partialMinutes
  }
}

it('legt aus der Gesamtübersicht einen Schüler in einer verwaltbaren Klasse an', async () => {
  const fetchMock = stubFetch()
  const wrapper = await mountAsTeacher()

  expect(wrapper.text()).toContain('Keine Einträge vorhanden.')
  expect(wrapper.find('details').exists()).toBe(false)
  expect(fetchMock.mock.calls.map(([url]) => url)).not.toContain(
    '/api/students/rfid-uids'
  )

  expect(wrapper.text()).toContain(
    'in deiner eigenen Klasse anlegen (Eigene Klasse).'
  )
  await wrapper.get('.list-heading button').trigger('click')
  expect(wrapper.get('form select').text()).toContain('Eigene Klasse')
  expect(wrapper.get('form select').text()).not.toContain(
    'Unterrichtete Klasse'
  )
  expect(wrapper.get('button[type="submit"]').attributes()).toHaveProperty(
    'disabled'
  )
  await wrapper.get('form select').setValue('1')
  await wrapper.get('input[name="firstName"]').setValue('Mika')
  await wrapper.get('input[name="lastName"]').setValue('Beispiel')
  const birthday = wrapper.get('input[placeholder="TT.MM.JJJJ"]')
  await birthday.setValue('14.07.2010')
  await birthday.trigger('blur')
  await wrapper.get('form').trigger('submit')
  await flushPromises()

  const post = fetchMock.mock.calls.find(
    ([, request]) => request?.method === 'POST'
  )
  expect(post?.[0]).toBe('/api/classes/1/students')
  expect(JSON.parse(String(post?.[1]?.body))).toEqual({
    firstName: 'Mika',
    lastName: 'Beispiel',
    birthDate: '2010-07-14'
  })
  expect(fetchMock.mock.lastCall?.[0]).toBe('/api/students')
})

it('sortiert nach unentschuldigten Fehlzeiten erst nach Tagen und findet Umlaute in Umschreibung', async () => {
  stubFetch([
    // Mehr Fehlminuten als Krüger, aber kein ganzer Fehltag
    student(1, 'Adler', {
      minutes: 135,
      days: 0,
      hours: 3,
      partialMinutes: 135
    }),
    // Ein ganzer, kurzer Schultag
    student(2, 'Krüger', { minutes: 90, days: 1, hours: 0, partialMinutes: 0 }),
    student(3, 'Berg', { minutes: 50, days: 0, hours: 1, partialMinutes: 50 })
  ])
  const wrapper = await mountAsTeacher()
  const names = () => wrapper.findAll('tbody th').map((cell) => cell.text())
  expect(wrapper.get('details summary').text()).toBe('RFID-Karten anzeigen')

  await wrapper
    .findAll('th button.sort')
    .find((button) => button.text().includes('Unentschuldigt'))!
    .trigger('click')
  expect(names()).toEqual(['Krüger, Kim', 'Adler, Kim', 'Berg, Kim'])

  await wrapper.get('input[type="search"]').setValue('Krueger')
  expect(names()).toEqual(['Krüger, Kim'])
})
