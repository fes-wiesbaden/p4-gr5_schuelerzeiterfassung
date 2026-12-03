import { flushPromises, mount, RouterLinkStub } from '@vue/test-utils'
import PrimeVue from 'primevue/config'
import { reactive } from 'vue'
import { routeLocationKey, routerKey } from 'vue-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

import LiveAttendanceView from './LiveAttendanceView.vue'
import { notice } from '@/notice'

const classes = [
  { id: 1, classCode: 'KL-A' },
  { id: 2, classCode: 'KL-B' }
]

const day = [
  {
    studentId: 7,
    firstName: 'Erika',
    lastName: 'Beispiel',
    status: 'ABWESEND',
    unexcusedMinutes: 30
  }
]

function attendanceCalls(fetchMock: ReturnType<typeof vi.fn>) {
  return fetchMock.mock.calls
    .map(([url]) => url as string)
    .filter((url) => url.includes('/attendance?date='))
}

describe('LiveAttendanceView', () => {
  const fetchMock = vi.fn()
  const replace = vi.fn()
  // Eine Adresse, die sich wie bei einem Link aus Klassenlotse ändern lässt
  const route = reactive({ query: {} as Record<string, string> })
  const global = {
    plugins: [PrimeVue],
    provide: {
      [routeLocationKey as symbol]: route,
      [routerKey as symbol]: { replace }
    },
    stubs: { RouterLink: RouterLinkStub }
  }

  beforeEach(() => {
    route.query = {}
    vi.useFakeTimers()
    // 08:00 Berliner Sommerzeit
    vi.setSystemTime(new Date('2026-09-14T06:00:00Z'))
    vi.stubGlobal('fetch', fetchMock)
    serve((_, options) =>
      options?.method === 'POST'
        ? Response.json({ changed: true })
        : Response.json(day)
    )
  })

  afterEach(() => {
    vi.useRealTimers()
    fetchMock.mockReset()
  })

  // Beantwortet Klassenliste und Vorauswahl; alle übrigen Abrufe übernimmt `answer`
  function serve(
    answer: (
      url: string,
      options?: RequestInit
    ) => Response | Promise<Response>,
    current: object = { classId: 2, serverTime: '2026-09-14T06:00:00Z' }
  ) {
    fetchMock.mockImplementation(async (url: string, options?: RequestInit) =>
      url === '/api/classes'
        ? Response.json(classes)
        : url === '/api/attendance/current-class'
          ? Response.json(current)
          : answer(url, options)
    )
  }

  async function mountView() {
    const wrapper = mount(LiveAttendanceView, { global })
    await flushPromises()
    return wrapper
  }

  it('wählt die Klasse nach Stundenplan vor und zeigt deren Tagesstatus', async () => {
    const wrapper = await mountView()

    expect(
      (wrapper.find('.class-filter select').element as HTMLSelectElement).value
    ).toBe('2')
    expect(attendanceCalls(fetchMock)).toEqual([
      '/api/classes/2/attendance?date=2026-09-14'
    ])
    const profileLink = wrapper.getComponent(RouterLinkStub)
    expect(profileLink.text()).toBe('Beispiel, Erika')
    expect(profileLink.props('to')).toEqual({
      name: 'schueler-detail',
      params: { studentId: 7 },
      query: { klasse: 2, datum: '2026-09-14' }
    })
    expect(wrapper.text()).toContain('Abwesend')
    expect(wrapper.text()).toContain('30')
  })

  it('fällt ohne laufenden Unterricht auf die erste Klasse zurück', async () => {
    serve(() => Response.json(day), {
      classId: null,
      serverTime: '2026-09-14T06:00:00Z'
    })
    await mountView()

    expect(attendanceCalls(fetchMock)).toEqual([
      '/api/classes/1/attendance?date=2026-09-14'
    ])
  })

  it('lädt alle 30 Sekunden per REST neu und stoppt beim Verlassen', async () => {
    const wrapper = await mountView()

    await vi.advanceTimersByTimeAsync(29_000)
    expect(attendanceCalls(fetchMock)).toHaveLength(1)
    await vi.advanceTimersByTimeAsync(1_000)
    expect(attendanceCalls(fetchMock)).toHaveLength(2)

    wrapper.unmount()
    await vi.advanceTimersByTimeAsync(60_000)
    expect(attendanceCalls(fetchMock)).toHaveLength(2)
  })

  it('übernimmt beim Polling neuen Status und aktuelle Uhrzeit in unbearbeitete Eingaben', async () => {
    const wrapper = await mountView()
    fetchMock.mockImplementation(async () =>
      Response.json([{ ...day[0], status: 'ANWESEND' }])
    )

    // Eine einzige Abfragerunde um 08:30 statt 60 Runden: schnell und eindeutig
    vi.setSystemTime(new Date('2026-09-14T06:29:30Z'))
    await vi.advanceTimersByTimeAsync(30_000)
    await flushPromises()

    const form = wrapper.find('form.correction')
    expect((form.find('select').element as HTMLSelectElement).value).toBe(
      'ANWESEND'
    )
    expect(
      (form.find('input.german-time').element as HTMLInputElement).value
    ).toBe('08:30')
    expect(form.find('option[value="ABWESEND"]').exists()).toBe(false)
  })

  it.each([
    ['nur eine händische Anwesenheit vorliegt', true, 'ABWESEND'],
    ['inzwischen eine Karte gescannt wurde', false, 'ANWESEND']
  ])(
    'behält „Abwesend“ beim Polling nur, solange %s',
    async (_, canMarkAbsent, expected) => {
      const present = {
        ...day[0],
        status: 'ANWESEND',
        unexcusedMinutes: 0,
        wasPresent: true,
        canMarkAbsent: true
      }
      serve(() => Response.json([present]))
      const wrapper = await mountView()
      const select = wrapper.find('form.correction select')
      await select.setValue('ABWESEND')
      fetchMock.mockImplementation(async () =>
        Response.json([{ ...present, canMarkAbsent }])
      )

      await vi.advanceTimersByTimeAsync(30_000)
      await flushPromises()

      expect((select.element as HTMLSelectElement).value).toBe(expected)
    }
  )

  it('zeigt nach schnellem Hin- und Herblättern den zuletzt gewählten Tag', async () => {
    let answerPreviousDay: (response: Response) => void = () => {}
    const wrapper = await mountView()
    fetchMock.mockImplementation(async (url: string) =>
      url.includes('/attendance?date=2026-09-13')
        ? new Promise<Response>((resolve) => (answerPreviousDay = resolve))
        : Response.json(day)
    )
    const button = (label: string) =>
      wrapper.get(`button[aria-label="${label}"]`)

    await button('Vorheriger Tag').trigger('click')
    await button('Nächster Tag').trigger('click')
    await flushPromises()
    answerPreviousDay(Response.json([{ ...day[0], lastName: 'Vortag' }]))
    await flushPromises()

    expect(attendanceCalls(fetchMock)).toEqual([
      '/api/classes/2/attendance?date=2026-09-14',
      '/api/classes/2/attendance?date=2026-09-13',
      '/api/classes/2/attendance?date=2026-09-14'
    ])
    expect(wrapper.getComponent(RouterLinkStub).props('to')).toMatchObject({
      query: { datum: '2026-09-14' }
    })
    expect(wrapper.text()).not.toContain('Vortag')
    // Nur ein früherer Tag steht in der Adresse, heute bleibt ohne Datum
    expect(replace).toHaveBeenCalledWith({
      query: { klasse: '2', datum: '2026-09-13' }
    })
    expect(replace).toHaveBeenLastCalledWith({ query: { klasse: '2' } })
  })

  it.each([
    ['den Status', 'select', 'ENTSCHULDIGT'],
    ['die Uhrzeit', 'input', '07:45']
  ])('behält bearbeitet %s beim Polling', async (_, field, value) => {
    const wrapper = await mountView()
    const input = wrapper.find(`form.correction ${field}`)
    await input.setValue(value)

    await vi.advanceTimersByTimeAsync(30_000)
    await flushPromises()
    expect(attendanceCalls(fetchMock)).toHaveLength(2)

    expect((input.element as HTMLInputElement).value).toBe(value)
  })

  it('richtet Tag und vorbelegte Uhrzeit an der Serverzeit statt an der Browseruhr aus', async () => {
    // Browseruhr geht 30 Minuten vor und steht schon auf dem Folgetag
    vi.setSystemTime(new Date('2026-09-14T22:20:00Z'))
    serve(() => Response.json(day), {
      classId: 2,
      serverTime: '2026-09-14T21:50:00Z'
    })
    const wrapper = await mountView()

    expect(attendanceCalls(fetchMock)).toEqual([
      '/api/classes/2/attendance?date=2026-09-14'
    ])
    expect(
      (wrapper.find('form.correction input').element as HTMLInputElement).value
    ).toBe('23:50')
  })

  it('versucht das fehlgeschlagene Laden der Klassen beim nächsten Takt erneut', async () => {
    fetchMock.mockImplementationOnce(async () =>
      Response.json({}, { status: 500 })
    )
    const wrapper = await mountView()
    expect(wrapper.get('[role="alert"]').text()).toContain(
      'Klassen konnten nicht geladen werden'
    )

    await vi.advanceTimersByTimeAsync(30_000)

    expect(wrapper.find('[role="alert"]').exists()).toBe(false)
    expect(attendanceCalls(fetchMock)).toEqual([
      '/api/classes/2/attendance?date=2026-09-14'
    ])
  })

  it('behält das Änderungsformular, wenn das Neuladen nach einer Änderung scheitert', async () => {
    const wrapper = await mountView()
    fetchMock
      .mockImplementationOnce(async () => Response.json({ changed: true }))
      .mockImplementationOnce(async () => Response.json({}, { status: 500 }))

    await wrapper.find('form.correction').trigger('submit')
    await flushPromises()

    expect(wrapper.find('form.correction').exists()).toBe(true)
  })

  it('pollt nicht weiter, wenn die Seite vor Ende des ersten Ladens verlassen wird', async () => {
    let finishClasses: (response: Response) => void = () => {}
    fetchMock.mockImplementationOnce(
      () => new Promise<Response>((resolve) => (finishClasses = resolve))
    )
    const wrapper = mount(LiveAttendanceView, { global })

    wrapper.unmount()
    finishClasses(Response.json(classes))
    await flushPromises()
    const calls = fetchMock.mock.calls.length
    await vi.advanceTimersByTimeAsync(90_000)

    expect(fetchMock.mock.calls.length).toBe(calls)
  })

  it('meldet einen Verbindungsabbruch bei der Statusänderung', async () => {
    const wrapper = await mountView()
    fetchMock.mockImplementationOnce(async () => {
      throw new TypeError('Failed to fetch')
    })

    await wrapper.find('form.correction').trigger('submit')
    await flushPromises()

    expect(wrapper.text()).toContain('Prüfe die Verbindung')
  })

  it('meldet ein gescheitertes Neuladen nach der Statusänderung als gespeichert', async () => {
    const wrapper = await mountView()
    fetchMock.mockImplementation(async (_url: string, init?: RequestInit) =>
      init?.method === 'POST'
        ? Response.json({ changed: true })
        : new Response(null, { status: 500 })
    )

    await wrapper.find('form.correction').trigger('submit')
    await flushPromises()

    expect(wrapper.get('[role="alert"]').text()).toBe(
      'Gespeichert. Anwesenheit konnte nicht geladen werden. Versuch es über „Aktualisieren“ erneut.'
    )
  })

  it('folgt einem Link von Klassenlotse auf eine andere Klasse und einen früheren Tag', async () => {
    const wrapper = await mountView()

    route.query = { klasse: '1', datum: '2026-09-13' }
    await flushPromises()

    expect(attendanceCalls(fetchMock).at(-1)).toBe(
      '/api/classes/1/attendance?date=2026-09-13'
    )
    expect(
      (wrapper.find('.class-filter select').element as HTMLSelectElement).value
    ).toBe('1')
  })

  it('lädt bei manuellem Aktualisieren sofort neu', async () => {
    const wrapper = await mountView()

    await wrapper
      .findAll('button')
      .find((button) => button.text().includes('Aktualisieren'))!
      .trigger('click')
    await flushPromises()

    expect(attendanceCalls(fetchMock)).toHaveLength(2)
  })

  it('lädt nach Klassenwechsel die gewählte Klasse', async () => {
    const wrapper = await mountView()

    await wrapper.find('.class-filter select').setValue('1')
    await flushPromises()

    expect(attendanceCalls(fetchMock).at(-1)).toBe(
      '/api/classes/1/attendance?date=2026-09-14'
    )
  })

  it('sendet eine Statusänderung ab der gewählten Uhrzeit und lädt die Minuten neu', async () => {
    const wrapper = await mountView()
    fetchMock.mockImplementation(async (_: string, options: RequestInit) =>
      options?.method === 'POST'
        ? Response.json({ changed: true })
        : Response.json([
            { ...day[0], status: 'ENTSCHULDIGT', unexcusedMinutes: 15 }
          ])
    )

    const form = wrapper.find('form.correction')
    await form.find('select').setValue('ENTSCHULDIGT')
    await form.find('input.german-time').setValue('07:45')
    await form.trigger('submit')
    await flushPromises()

    const post = fetchMock.mock.calls.find(
      ([, options]) => options?.method === 'POST'
    )!
    expect(post[0]).toBe(
      '/api/students/7/attendance/2026-09-14/status-corrections'
    )
    expect(JSON.parse(post[1].body)).toEqual({
      status: 'ENTSCHULDIGT',
      occurredAt: '2026-09-14T05:45:00.000Z'
    })
    const cells = wrapper.findAll('tbody td').map((cell) => cell.text())
    expect(cells[1]).toBe('Entschuldigt')
    expect(cells[2]).toBe('15 Min.')
    expect(notice.value).toBe(
      'Beispiel, Erika: Entschuldigt ab 07:45 Uhr gespeichert.'
    )
  })

  it('zeigt händische Fehlminuten bei einem entschuldigten Fehltag nach einem Scan', async () => {
    serve(() =>
      Response.json([
        {
          ...day[0],
          status: 'ENTSCHULDIGT',
          wasPresent: true,
          fullAbsence: 'ENTSCHULDIGT',
          unexcusedMinutes: 15,
          manualAbsenceMinutes: 15
        }
      ])
    )

    const wrapper = await mountView()
    const cells = wrapper.get('tbody tr').findAll('td')
    expect(cells[1]?.text()).toBe('Entschuldigt')
    expect(cells[2]?.text()).toBe('15 Min. (ganzer Tag entschuldigt)')
  })

  it('meldet eine Statusänderung ohne Wirkung nicht als gespeichert', async () => {
    const wrapper = await mountView()
    fetchMock.mockImplementationOnce(async () =>
      Response.json({ changed: false })
    )

    await wrapper.find('form.correction').trigger('submit')
    await flushPromises()

    expect(notice.value).toContain('Keine Änderung')
    expect(notice.value).not.toContain('gespeichert')
  })

  it('wechselt nach Mitternacht beim nächsten Abruf auf den neuen Tag', async () => {
    await mountView()

    vi.setSystemTime(new Date('2026-09-14T22:00:30Z'))
    await vi.advanceTimersByTimeAsync(30_000)

    expect(attendanceCalls(fetchMock).at(-1)).toBe(
      '/api/classes/2/attendance?date=2026-09-15'
    )
  })

  it('behält bei gescheitertem Abruf nach Mitternacht den Vortag samt Änderungsformular und meldet den Fehler', async () => {
    const wrapper = await mountView()
    fetchMock.mockImplementationOnce(async () =>
      Response.json({}, { status: 500 })
    )

    vi.setSystemTime(new Date('2026-09-14T22:00:30Z'))
    await vi.advanceTimersByTimeAsync(30_000)

    expect(wrapper.get('[role="alert"]').text()).toContain(
      'konnte nicht geladen werden'
    )
    expect(wrapper.text()).toContain('Beispiel, Erika')
    expect(wrapper.find('form.correction').exists()).toBe(true)
  })

  it('zeigt während des Ladens den Ladehinweis und keine leere Liste', async () => {
    serve(() => new Promise<Response>(() => {}))
    const wrapper = await mountView()

    expect(wrapper.text()).toContain('Anwesenheit wird geladen')
    expect(wrapper.text()).not.toContain('keine Anwesenheitsdaten')
  })

  it('zeigt eine abgelehnte Statusänderung verständlich an', async () => {
    const wrapper = await mountView()
    fetchMock.mockImplementationOnce(async () =>
      Response.json(
        { code: 'ATTENDANCE_DAY_LOCKED_OR_UNPLANNED' },
        { status: 409 }
      )
    )

    await wrapper.find('form.correction').trigger('submit')
    await flushPromises()

    expect(wrapper.text()).toContain(
      'Für diesen Tag ist keine Änderung möglich'
    )
    expect(attendanceCalls(fetchMock)).toHaveLength(1)
  })
})
