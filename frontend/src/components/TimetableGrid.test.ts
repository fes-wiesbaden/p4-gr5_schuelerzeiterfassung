import { flushPromises, mount } from '@vue/test-utils'
import PrimeVue from 'primevue/config'
import { expect, it, vi } from 'vitest'

import TimetableGrid from './TimetableGrid.vue'

it('markiert ausgefallene Stunden und meldet Klicks auf Stunde und Tag', async () => {
  const regular = {
    startsAt: '07:30:00',
    endsAt: '09:00:00',
    roomNumber: 'A 213',
    subject: 'Deutsch',
    cancelled: false
  }
  const cancelled = {
    startsAt: '09:15:00',
    endsAt: '10:45:00',
    roomNumber: 'A 213',
    subject: 'Sport',
    cancelled: true
  }
  const wrapper = mount(TimetableGrid, {
    props: {
      days: [{ date: '2026-11-23', lessons: [regular, cancelled] }],
      caption: 'Wochenstundenplan',
      cancellable: true
    },
    global: { plugins: [PrimeVue] }
  })

  const lessons = wrapper.findAll('button.week-grid__toggle')
  expect(lessons[0]?.text()).not.toContain('Als Ausfall markieren')
  expect(lessons[1]?.text()).not.toContain('Ausfall zurücknehmen')
  expect(lessons.map((lesson) => lesson.attributes('aria-pressed'))).toEqual([
    'false',
    'true'
  ])
  expect(wrapper.findAll('td.week-grid__cancelled')).toHaveLength(1)
  expect(wrapper.get('td.week-grid__cancelled').text()).toContain('Fällt aus')

  await lessons[0]!.trigger('click')
  expect(wrapper.emitted('toggleLesson')).toEqual([['2026-11-23', regular]])

  const day = wrapper.get('button.week-grid__day-toggle')
  expect(day.text()).toBe('Ganzer Tag fällt aus')
  expect(day.attributes('aria-label')).toBe('Ganzer Tag fällt aus: Montag')
  await day.trigger('click')
  expect(wrapper.emitted('toggleDay')).toEqual([['2026-11-23', true]])
})

it('öffnet mobil einen Unterrichtstag, wenn der erste Wochentag frei ist', async () => {
  const media = window.matchMedia('(max-width: 44rem)')
  vi.stubGlobal('matchMedia', () => ({ ...media, matches: true }))
  const wrapper = mount(TimetableGrid, {
    props: {
      days: [
        { date: '2026-09-14', lessons: [] },
        {
          date: '2026-09-15',
          lessons: [{ startsAt: '08:00', endsAt: '08:45', roomNumber: 'A 213' }]
        }
      ],
      caption: 'Wochenstundenplan',
      cancellable: true
    },
    global: { plugins: [PrimeVue] }
  })

  await flushPromises()
  expect(
    wrapper.get('[aria-label="Di · Dienstag"]').attributes('aria-pressed')
  ).toBe('true')
  expect(wrapper.get('button.week-grid__toggle').text()).toContain('Raum A 213')
})

it('zeigt nummerierte Freistunden und trennt Unterrichtszeiten durch Pausen', () => {
  const firstLesson = {
    startsAt: '07:30',
    endsAt: '08:15',
    roomNumber: 'A 213'
  }
  const wrapper = mount(TimetableGrid, {
    props: {
      days: [
        {
          date: '2026-09-14',
          lessons: [
            firstLesson,
            {
              ...firstLesson,
              startsAt: '08:30',
              endsAt: '09:15',
              roomNumber: 'A 214'
            }
          ]
        },
        { date: '2026-09-15', lessons: [] }
      ],
      periods: [
        { number: 1, startsAt: '07:30', endsAt: '08:15' },
        { number: 2, startsAt: '08:30', endsAt: '09:15' },
        { number: 3, startsAt: '09:15', endsAt: '10:00' }
      ],
      caption: 'Wochenstundenplan'
    },
    global: { plugins: [PrimeVue] }
  })

  expect(
    wrapper.findAll('.week-grid__lesson small').map((room) => room.text())
  ).toEqual(['Raum A 213', 'Raum A 214'])
  expect(wrapper.get('table').text()).toContain('Pause')
  expect(
    wrapper.findAll('.week-grid__period').map((period) => period.text())
  ).toEqual(['1', '2', '3'])
})

it('bietet ohne Freigabe keine Ausfall-Schaltflächen an', () => {
  const wrapper = mount(TimetableGrid, {
    props: {
      days: [
        {
          lessons: [
            { startsAt: '07:30:00', endsAt: '09:00:00', roomNumber: 'A 213' }
          ]
        }
      ],
      caption: 'Stundenplan'
    },
    global: { plugins: [PrimeVue] }
  })
  expect(wrapper.find('button.week-grid__toggle').exists()).toBe(false)
  expect(wrapper.find('button.week-grid__day-toggle').exists()).toBe(false)
})
