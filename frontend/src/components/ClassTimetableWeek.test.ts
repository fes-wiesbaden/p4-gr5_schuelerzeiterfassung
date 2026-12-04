import { flushPromises, mount } from '@vue/test-utils'
import { createPinia } from 'pinia'
import PrimeVue from 'primevue/config'
import { afterEach, expect, it, vi } from 'vitest'
import { createMemoryHistory, createRouter } from 'vue-router'

import { notice } from '@/notice'
import ClassTimetableWeek from './ClassTimetableWeek.vue'

const lesson = { startsAt: '07:30:00', endsAt: '09:00:00', roomNumber: 'R01' }

// Antwortet je nach Adresse; `weeks` liefert die Tage zur angefragten Woche
function serve(
  weeks: Record<string, unknown>,
  blocks = [{ startsOn: '2026-09-14', endsOn: '2026-09-18' }]
) {
  const fetchMock = vi.fn<
    (url: string, request?: RequestInit) => Promise<Response>
  >(async (url) => {
    if (url === '/api/classes')
      return Response.json([
        { id: 1, classCode: 'KL-A' },
        { id: 2, classCode: 'KL-B' }
      ])
    if (url.endsWith('/schedule')) return Response.json({ blocks })
    if (url.endsWith('/lesson-cancellations'))
      return Response.json({
        changed: true,
        manualAbsences: [
          {
            studentId: 5,
            firstName: 'Mia',
            lastName: 'Muster',
            date: '2026-09-14',
            minutes: 45
          }
        ]
      })
    const date = new URL(url, 'http://localhost').searchParams.get('date')
    return Response.json(weeks[date ?? ''] ?? [])
  })
  vi.stubGlobal('fetch', fetchMock)
  return fetchMock
}

async function mountWeek(query: Record<string, string>) {
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/', name: 'planung', component: { template: '<div />' } },
      {
        path: '/schueler/:studentId',
        name: 'schueler-detail',
        component: { template: '<div />' }
      }
    ]
  })
  await router.push({ name: 'planung', query })
  const wrapper = mount(ClassTimetableWeek, {
    global: { plugins: [createPinia(), PrimeVue, router] }
  })
  await flushPromises()
  return wrapper
}

afterEach(() => {
  vi.useRealTimers()
})

it('trägt eine Stunde nach Rückfrage als Ausfall ein und nennt händische Fehlminuten', async () => {
  const fetchMock = serve({
    '2026-09-14': [
      { date: '2026-09-14', lessons: [lesson] },
      { date: '2026-09-15', lessons: [] }
    ]
  })
  const confirm = vi.spyOn(window, 'confirm').mockReturnValue(true)
  const wrapper = await mountWeek({ klasse: '1', datum: '2026-09-14' })

  await wrapper.get('button.week-grid__toggle').trigger('click')
  await flushPromises()

  expect(confirm).toHaveBeenCalledWith(
    expect.stringContaining('wird als Ausfall eingetragen')
  )
  expect(fetchMock).toHaveBeenCalledWith(
    '/api/planning/classes/1/lesson-cancellations',
    expect.objectContaining({
      method: 'POST',
      body: '{"date":"2026-09-14","startsAt":"07:30"}'
    })
  )
  expect(notice.value).toBe(
    'Ausfall eingetragen: Unterricht am 14.09.2026, 07:30–09:00 Uhr.'
  )
  const hint = wrapper.get('.class-week__manual')
  expect(hint.text()).toContain('Muster, Mia')
  expect(hint.get('a').attributes('href')).toBe('/schueler/5?woche=2026-09-14')

  // Die Hinweise gehören zur bisherigen Klasse
  await wrapper.get('.class-week__header select').setValue('2')
  await flushPromises()
  expect(wrapper.find('.class-week__manual').exists()).toBe(false)
})

it('trägt den Ausfall nur für den gewählten Tag ein', async () => {
  const fetchMock = serve({
    '2026-09-14': [
      { date: '2026-09-14', lessons: [lesson] },
      { date: '2026-09-15', lessons: [lesson] }
    ]
  })
  vi.spyOn(window, 'confirm').mockReturnValue(true)
  const wrapper = await mountWeek({ klasse: '1', datum: '2026-09-14' })

  expect(wrapper.text()).not.toContain('Ganze Woche fällt aus')
  await wrapper
    .get('[aria-label="Ganzer Tag fällt aus: Dienstag"]')
    .trigger('click')
  await flushPromises()

  expect(
    fetchMock.mock.calls
      .filter(([url]) => url.endsWith('/lesson-cancellations'))
      .map(([, request]) => JSON.parse(String(request?.body)))
  ).toEqual([{ date: '2026-09-15', startsAt: null }])
})

it('zeigt den Blockzeitraum und springt aus einer blockfreien Woche zum nächsten Block', async () => {
  const fetchMock = serve(
    {
      '2026-09-14': [{ date: '2026-09-14', lessons: [] }],
      '2026-09-28': [{ date: '2026-09-28', lessons: [lesson] }]
    },
    [{ startsOn: '2026-09-28', endsOn: '2026-10-02' }]
  )
  const wrapper = await mountWeek({ klasse: '1', datum: '2026-09-14' })

  expect(wrapper.text()).toContain('kein Unterrichtsblock zugeordnet')
  expect(wrapper.get('.class-week__controls select').text()).toContain(
    '28.09.2026 – 02.10.2026'
  )
  await wrapper.get('.class-week__break button').trigger('click')
  await flushPromises()

  expect(fetchMock.mock.lastCall?.[0]).toBe(
    '/api/planning/classes/1/week?date=2026-09-28'
  )
  expect(wrapper.text()).toContain('40. KW 2026')
  expect(wrapper.text()).not.toContain('kein Unterrichtsblock zugeordnet')
  expect(wrapper.get('table').text()).toContain('Unterricht')
})

it('bietet „Diese Woche“ am Wochenende nur außerhalb der aktuellen Kalenderwoche an', async () => {
  // Samstag, 28.11.2026, mittags in Berlin
  vi.useFakeTimers({ toFake: ['Date'] })
  vi.setSystemTime(new Date('2026-11-28T11:00:00Z'))
  const days = ['23', '24', '25', '26', '27'].map((day) => ({
    date: `2026-11-${day}`,
    lessons: [lesson]
  }))
  serve({ '2026-11-28': days, '2026-11-30': [], '2026-11-23': days }, [
    { startsOn: '2026-11-23', endsOn: '2026-12-04' }
  ])
  const wrapper = await mountWeek({ klasse: '1' })
  const currentWeekButton = () =>
    wrapper.findAll('button').find((button) => button.text() === 'Diese Woche')

  expect(wrapper.text()).toContain('48. KW 2026')
  expect(currentWeekButton()).toBeUndefined()

  await wrapper
    .get('button[aria-label="Nächste Stundenplanwoche"]')
    .trigger('click')
  await flushPromises()
  expect(currentWeekButton()).toBeDefined()

  await wrapper
    .get('button[aria-label="Vorherige Stundenplanwoche"]')
    .trigger('click')
  await flushPromises()
  expect(wrapper.text()).toContain('48. KW 2026')
  expect(currentWeekButton()).toBeUndefined()
})
