import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import { createPinia } from 'pinia'
import PrimeVue from 'primevue/config'
import { afterEach, expect, it } from 'vitest'

import type { CommandHint } from '@/api/assistantCommands'
import { stubApi } from '../../test/stubApi'
import AssistantCommandDraft from './AssistantCommandDraft.vue'

enableAutoUnmount(afterEach)

const studentRoutes = {
  '/api/classes': [{ id: 2, classCode: 'FI26A' }],
  '/api/students': [
    {
      id: 7,
      firstName: 'Robin',
      lastName: 'Beispiel',
      classId: 2,
      birthDate: '2010-02-08'
    }
  ]
}

async function mountDraft(hint: CommandHint) {
  const wrapper = mount(AssistantCommandDraft, {
    props: { hint },
    global: { plugins: [createPinia(), PrimeVue] }
  })
  await flushPromises()
  return wrapper
}

it('behält die Anfrage-ID für dieselben Fehlminuten nach einem Verbindungsabbruch', async () => {
  const bookings: RequestInit['body'][] = []
  stubApi({
    ...studentRoutes,
    '/api/students/7/attendance/2025-09-15/manual-absence-minutes': (
      init?: RequestInit
    ) => {
      bookings.push(init?.body)
      if (bookings.length === 1) throw new TypeError('Verbindungsabbruch')
      return Response.json({ changed: false })
    }
  })
  const wrapper = await mountDraft({
    key: 'add_absence_minutes',
    fields: {
      classCode: 'FI26A',
      studentName: 'Robin Beispiel',
      date: '2025-09-15',
      minutes: '45',
      note: 'Nach der 4. Stunde gegangen'
    }
  })
  const confirm = async () => {
    await wrapper.get('form').trigger('submit')
    await wrapper
      .findAll('button')
      .find((button) => button.text() === 'Änderung bestätigen')!
      .trigger('click')
    await flushPromises()
  }

  await confirm()
  expect(wrapper.get('[role="alert"]').text()).toContain(
    'Das Ergebnis konnte nicht abgerufen werden.'
  )
  await confirm()

  expect(bookings).toHaveLength(2)
  expect(JSON.parse(String(bookings[0]))).toEqual({
    minutes: 45,
    note: 'Nach der 4. Stunde gegangen',
    requestId: expect.any(String)
  })
  expect(bookings[1]).toEqual(bookings[0])
  expect(wrapper.emitted('saved')).toHaveLength(1)
})

it('nennt beim Klick auf die Vorschau den Grund, wenn das Ende vor dem Beginn liegt', async () => {
  stubApi(studentRoutes)
  const wrapper = await mountDraft({
    key: 'correct_period',
    fields: {
      classCode: 'FI26A',
      studentName: 'Robin Beispiel',
      date: '2025-09-15',
      status: 'Entschuldigt',
      startsAt: '10:00:00',
      endsAt: '09:00'
    }
  })
  const submit = async () => {
    await wrapper.get('form').trigger('submit')
    await flushPromises()
  }

  await submit()
  expect(wrapper.get('[role="alert"]').text()).toContain(
    'Das Ende muss nach dem Beginn liegen.'
  )
  expect(wrapper.find('.command__preview').exists()).toBe(false)

  const times = wrapper.findAll<HTMLInputElement>('input.german-time')
  expect(times[0]!.element.value).toBe('10:00')
  await times[1]!.setValue('8:00')
  await submit()
  expect(wrapper.get('[role="alert"]').text()).toContain(
    'Gib die Uhrzeit im Format HH:MM ein'
  )

  // Ein korrigierter Wert entfernt den Hinweis sofort
  await times[1]!.setValue('11:00')
  await flushPromises()
  expect(wrapper.find('[role="alert"]').exists()).toBe(false)
  await submit()
  const preview = wrapper.get('.command__preview').text()
  expect(preview).toContain('10:00 Uhr')
  expect(preview).not.toContain('10:00:00')
})

it('meldet eine fehlende Verbindung beim Laden auf Deutsch', async () => {
  stubApi({
    '/api/classes': () => {
      throw new TypeError('Failed to fetch')
    }
  })
  const wrapper = await mountDraft({ key: 'read_attendance', fields: {} })

  expect(wrapper.get('[role="alert"]').text()).toBe(
    'Die Auswahl konnte nicht geladen werden.'
  )
})
