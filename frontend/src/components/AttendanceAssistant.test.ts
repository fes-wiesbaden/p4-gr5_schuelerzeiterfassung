import { flushPromises, mount } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import PrimeVue from 'primevue/config'
import { routeLocationKey, routerKey } from 'vue-router'
import { afterEach, expect, it, vi } from 'vitest'

import { timetableDraft } from '@/api/timetableImport'
import { useAuthStore } from '@/stores/auth'
import { stubApi } from '../../test/stubApi'
import AttendanceAssistant from './AttendanceAssistant.vue'

afterEach(() => {
  timetableDraft.value = undefined
})

const robin = {
  id: 7,
  firstName: 'Robin',
  lastName: 'Beispiel',
  classId: 2,
  birthDate: '2010-02-08'
}

function mountChat(
  routes: Record<string, unknown>,
  { admin = false, demo = true } = {}
) {
  const fetchMock = stubApi({
    '/api/assistant': { demoEnabled: demo },
    ...routes
  })
  const pinia = createPinia()
  setActivePinia(pinia)
  if (admin) useAuthStore().user = { name: 'Test', role: 'admin' }
  const push = vi.fn()
  const wrapper = mount(AttendanceAssistant, {
    attachTo: document.body,
    global: {
      plugins: [pinia, PrimeVue],
      provide: {
        [routeLocationKey as symbol]: { query: {} },
        [routerKey as symbol]: { push }
      },
      stubs: ['RouterLink']
    }
  })
  return { wrapper, fetchMock, push }
}

type Wrapper = ReturnType<typeof mountChat>['wrapper']

async function openChat(wrapper: Wrapper) {
  await wrapper.get('button[aria-label="Klassenlotse öffnen"]').trigger('click')
  await flushPromises()
}

async function send(wrapper: Wrapper, text: string) {
  const input = wrapper.get('textarea')
  await input.setValue(text)
  await input.trigger('keydown', { key: 'Enter' })
  await flushPromises()
}

async function click(wrapper: Wrapper, label: string) {
  await wrapper
    .findAll('button')
    .find((button) => button.text() === label)!
    .trigger('click')
  await flushPromises()
}

it('erstellt aus der Chatantwort eine Vorschau und bucht erst nach der Bestätigung', async () => {
  const impact = {
    unexcusedRemoved: 25,
    excusedAdded: 25,
    days: [
      {
        date: '2025-09-14',
        pending: false,
        before: null,
        after: null,
        unexcusedRemoved: 25,
        excusedAdded: 25
      }
    ]
  }
  const confirmation = '/api/assistant/excusals/demo-preview/confirm'
  const { wrapper, fetchMock } = mountChat({
    '/api/assistant/messages': {
      kind: 'excusal',
      answer: 'Prüfe den Entwurf.',
      route: null,
      studentName: 'Robin Beispiel',
      classCode: 'A1',
      date: '2025-09-14',
      startsAt: '08:15',
      endsAt: '09:00'
    },
    '/api/classes': [{ id: 1, classCode: 'A1' }],
    '/api/classes/1/students': [{ ...robin, id: 3, classId: 1 }],
    '/api/assistant/excusals/preview': { id: 'demo-preview', impact },
    [confirmation]: impact
  })

  await openChat(wrapper)
  const input = wrapper.get('textarea')
  await input.setValue('Entschuldige Robin in A1 von 08:15 bis 09:00.')
  // Umschalt + Enter und eine laufende Texteingabe senden nicht
  await input.trigger('keydown', { key: 'Enter', shiftKey: true })
  await input.trigger('keydown', { key: 'Enter', isComposing: true })
  expect(fetchMock).toHaveBeenCalledTimes(1)
  await input.trigger('keydown', { key: 'Enter' })
  await flushPromises()
  expect(wrapper.text()).toContain('Prüfe den Entwurf.')
  expect(wrapper.text()).not.toContain('Entschuldigung buchen')

  await wrapper.get('form').trigger('submit')
  await flushPromises()
  expect(wrapper.text()).toContain('−25 Min.')
  expect(JSON.parse(String(fetchMock.mock.lastCall?.[1]?.body))).toEqual({
    classId: 1,
    studentId: 3,
    date: '2025-09-14',
    startsAt: '08:15',
    endsAt: '09:00',
    status: 'ENTSCHULDIGT'
  })
  expect(fetchMock.mock.calls.map(([url]) => url)).not.toContain(confirmation)

  // Der Fehltag liegt länger als drei Tage zurück: Ohne Zustimmung zur
  // verspäteten Entschuldigung wird nichts gebucht
  const confirm = vi.spyOn(window, 'confirm').mockReturnValueOnce(false)
  await click(wrapper, 'Entschuldigung buchen')
  expect(confirm.mock.lastCall?.[0]).toContain(
    'Frist überschritten – trotzdem entschuldigen?'
  )
  expect(fetchMock.mock.calls.map(([url]) => url)).not.toContain(confirmation)

  confirm.mockReturnValue(true)
  await click(wrapper, 'Entschuldigung buchen')
  confirm.mockRestore()
  expect(fetchMock.mock.lastCall?.[0]).toBe(confirmation)
  expect(wrapper.text()).toContain(
    'Entschuldigung für Beispiel, Robin gebucht.'
  )
})

it('zeigt beim Löschen erst den konkreten Schüler an und sendet DELETE nur nach Bestätigung', async () => {
  const { wrapper, fetchMock } = mountChat({
    '/api/assistant/messages': {
      kind: 'command',
      answer: 'Ich bereite das Löschen vor.',
      command: {
        key: 'delete_student',
        fields: { classCode: 'FI26A', studentName: 'Robin Beispiel' }
      }
    },
    '/api/staff-id': 4,
    '/api/classes': [{ id: 2, classCode: 'FI26A', classTeacherId: 4 }],
    '/api/students': [robin],
    '/api/students/7': (init?: RequestInit) =>
      new Response(null, { status: init?.method === 'DELETE' ? 204 : 404 })
  })
  const deletes = () =>
    fetchMock.mock.calls
      .filter(([, init]) => init?.method === 'DELETE')
      .map(([url]) => url)

  await openChat(wrapper)
  await send(wrapper, 'Lösche Robin Beispiel aus FI26A.')
  await wrapper.get('.command form').trigger('submit')
  await flushPromises()
  expect(wrapper.get('.command__preview').text()).toContain('Beispiel, Robin')
  expect(deletes()).toEqual([])

  await click(wrapper, 'Löschen bestätigen')
  expect(deletes()).toEqual(['/api/students/7'])
  expect(wrapper.text()).toContain('Schüler gelöscht.')
})

it('legt bei einer Stunde zuerst alte und neue Zeiten vor und übernimmt die Änderung nach Freigabe', async () => {
  const { wrapper, fetchMock } = mountChat(
    {
      '/api/assistant/messages': {
        kind: 'command',
        answer: 'Bitte prüfe die Änderung.',
        command: {
          key: 'update_slot',
          fields: {
            timetable: 'Plan A',
            slot: 'Montag 07:30',
            startsAt: '08:00'
          }
        }
      },
      '/api/planning': {
        timetables: [
          {
            id: 5,
            name: 'Plan A',
            slots: [
              {
                id: 11,
                weekday: 'MONTAG',
                startsAt: '07:30:00',
                endsAt: '09:00:00',
                roomId: 3,
                roomNumber: 'H01'
              }
            ]
          }
        ],
        rooms: [{ id: 3, roomNumber: 'H01' }],
        blockPlans: [],
        classes: []
      },
      '/api/planning/timetables/5/slots/11': (init?: RequestInit) =>
        init?.method === 'PUT'
          ? Response.json({ effectiveOn: '2026-11-30' })
          : new Response(null, { status: 404 })
    },
    { admin: true }
  )
  const writes = () =>
    fetchMock.mock.calls.filter(([, init]) => init?.method === 'PUT')

  await openChat(wrapper)
  await send(wrapper, 'Verschiebe Montag 07:30 im Plan A auf 08:00.')
  await wrapper.get('.command form').trigger('submit')
  await flushPromises()
  const preview = wrapper.get('.command__preview').text()
  expect(preview).toContain('07:30')
  expect(preview).toContain('08:00')
  expect(writes()).toEqual([])

  await click(wrapper, 'Änderung bestätigen')
  const [write] = writes()
  expect(write?.[0]).toBe('/api/planning/timetables/5/slots/11')
  expect(JSON.parse(String(write?.[1]?.body))).toEqual({
    weekday: 'MONTAG',
    startsAt: '08:00',
    endsAt: '09:00',
    roomId: 3
  })
  expect(wrapper.text()).toContain('30.11.2026')
})

it('setzt den Fokus nach einer Antwort auf einen Vorschlag ins Eingabefeld und sperrt das Scrollen der Seite', async () => {
  const { wrapper } = mountChat({
    '/api/assistant/messages': {
      kind: 'answer',
      answer: 'Heute fehlt niemand.'
    }
  })

  await openChat(wrapper)
  expect(document.documentElement.style.overflow).toBe('hidden')

  await wrapper.get('.assistant__suggestion').trigger('click')
  await flushPromises()
  expect(wrapper.text()).toContain('Heute fehlt niemand.')
  const field = wrapper.get('textarea').element
  expect(field.readOnly).toBe(false)
  expect(document.activeElement).toBe(field)

  await wrapper
    .get('button[aria-label="Klassenlotse schließen"]')
    .trigger('click')
  await flushPromises()
  expect(document.documentElement.style.overflow).toBe('')
})

it('ersetzt eine leere Antwort durch einen Standardtext und sendet keine leeren Einträge', async () => {
  const sent: { content: string }[][] = []
  const { wrapper } = mountChat({
    '/api/assistant/messages': (init?: RequestInit) => {
      sent.push(JSON.parse(String(init?.body)).messages)
      return Response.json({ kind: 'answer', answer: '  ' })
    }
  })

  await openChat(wrapper)
  await send(wrapper, 'Erste Frage')
  const bubbles = wrapper.findAll('.assistant__message p')
  expect(bubbles).toHaveLength(2)
  expect(bubbles[1]!.text()).toContain('Darauf habe ich gerade keine Antwort.')

  await send(wrapper, 'Zweite Frage')
  expect(sent).toHaveLength(2)
  expect(sent[1]!.map(({ content }) => content)).toEqual([
    'Erste Frage',
    expect.stringContaining('Darauf habe ich gerade keine Antwort.'),
    'Zweite Frage'
  ])
})

it('bricht eine laufende Frage ab und behält den Eingabetext', async () => {
  // Wie fetch endet die Anfrage erst durch das Abbruchsignal
  const { wrapper } = mountChat({
    '/api/assistant/messages': (init?: RequestInit) =>
      new Promise<Response>((_resolve, reject) =>
        init?.signal?.addEventListener('abort', () =>
          reject(new DOMException('Abgebrochen', 'AbortError'))
        )
      )
  })

  await openChat(wrapper)
  await send(wrapper, 'Wer fehlt heute?')
  expect(wrapper.text()).toContain('Klassenlotse antwortet')

  await click(wrapper, 'Abbrechen')
  expect(wrapper.text()).not.toContain('Klassenlotse antwortet')
  expect(wrapper.find('.assistant__message').exists()).toBe(false)
  expect(wrapper.find('[role="alert"]').exists()).toBe(false)
  const input = wrapper.get('textarea').element
  expect(input.value).toBe('Wer fehlt heute?')
  expect(document.activeElement).toBe(input)
})

it('sendet keine erkennbaren Passwörter oder Kartenkennungen an das Modell', async () => {
  const { wrapper, fetchMock } = mountChat({
    '/api/assistant/messages': { kind: 'answer', answer: 'Unter Personal.' }
  })
  const sentMessages = () =>
    fetchMock.mock.calls.filter(([url]) => url === '/api/assistant/messages')

  await openChat(wrapper)
  for (const secret of [
    'Lege Lehrkraft Kraft an, Passwort auf Start1234!',
    'Das Passwort von Frau Beispiel lautet Sommer24',
    'Ordne Robin die Karte 04A1B2C3 zu'
  ]) {
    await send(wrapper, secret)
    expect(wrapper.get('[role="alert"]').text()).toContain(
      'Gib Passwörter oder Kartenkennungen im Formular'
    )
  }
  expect(sentMessages()).toHaveLength(0)

  await send(wrapper, 'Wie ändere ich das Passwort einer Lehrkraft?')
  expect(sentMessages()).toHaveLength(1)
})

it('bietet ohne Demo-Modus nur die Formulare an', async () => {
  const { wrapper } = mountChat({}, { demo: false })

  await openChat(wrapper)
  expect(wrapper.text()).toContain('Der Chat ist zurzeit deaktiviert.')
  expect(wrapper.find('textarea').exists()).toBe(false)
  expect(document.activeElement).toBe(wrapper.get('#assistant-title').element)

  await click(wrapper, 'Fehlzeit entschuldigen')
  expect(wrapper.find('.excusal').exists()).toBe(true)
})

it('liest ein Stundenplanbild, klärt die Klasse und öffnet erst dann den Entwurf', async () => {
  const draft = {
    name: 'Plan aus Bild',
    slots: [
      {
        weekday: 'MONTAG',
        startsAt: '07:30',
        endsAt: '09:00',
        subject: 'LF',
        teacherName: null,
        roomNumber: null,
        teacherId: null,
        roomId: null
      }
    ],
    notes: [],
    rooms: [],
    teachers: [],
    classCode: null,
    classId: null,
    classes: [],
    blockPlans: []
  }
  const { wrapper, fetchMock, push } = mountChat(
    { '/api/assistant/timetable-drafts': draft },
    { admin: true }
  )
  const upload = async () => {
    const field = wrapper.get('input[type="file"]')
    Object.defineProperty(field.element, 'files', {
      configurable: true,
      value: [new File(['x'], 'plan.png', { type: 'image/png' })]
    })
    await field.trigger('change')
    await flushPromises()
  }
  const uploads = () =>
    fetchMock.mock.calls.filter(
      ([url]) => url === '/api/assistant/timetable-drafts'
    )

  await openChat(wrapper)
  await upload()
  expect(uploads()).toHaveLength(1)
  expect(wrapper.text()).toContain('Ich habe 1 Unterrichtszeit erkannt.')
  expect(wrapper.get('.class-question h3').text()).toContain(
    'Ich konnte keine Klasse erkennen.'
  )
  expect(timetableDraft.value).toBeUndefined()

  await click(wrapper, 'Keiner Klasse zuordnen')
  expect(timetableDraft.value?.target).toEqual({ mode: 'none' })
  expect(push).toHaveBeenCalledWith({ name: 'stundenplan-entwurf' })

  // Ein weiterer Upload ersetzt den offenen Entwurf nur nach Rückfrage
  const confirm = vi.spyOn(window, 'confirm').mockReturnValue(false)
  await openChat(wrapper)
  await upload()
  expect(confirm).toHaveBeenCalledTimes(1)
  expect(uploads()).toHaveLength(1)
})
