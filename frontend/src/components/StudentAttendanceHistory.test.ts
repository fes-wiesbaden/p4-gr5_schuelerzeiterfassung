import { flushPromises, mount } from '@vue/test-utils'
import PrimeVue from 'primevue/config'
import { afterEach, expect, it, vi } from 'vitest'
import StudentAttendanceHistory from './StudentAttendanceHistory.vue'
import type { HistoryDay } from '@/api/attendanceHistory'

// Ein Tag, wie ihn das Backend liefert; Tests setzen nur die geprüften Felder
function historyDay(fields: Partial<HistoryDay>): HistoryDay {
  return {
    date: '2026-09-14',
    unexcusedMinutes: null,
    excusedMinutes: null,
    lateMinutes: null,
    didNotArrive: false,
    absenceLevel: null,
    canExcuseOpenAbsences: false,
    editable: false,
    manualAbsenceMinutes: 0,
    canCorrectStatus: false,
    canPlanStatus: false,
    plannedStatuses: [],
    fullAbsence: null,
    wasPresent: false,
    canBookMinutes: false,
    excusals: [],
    plannedMinutes: 0,
    interim: false,
    canMarkAbsent: false,
    manualAbsenceEntries: [],
    manualAbsenceLimit: 0,
    canRevokeExcusals: false,
    ...fields
  }
}

// Die Kalendermarkierungen laden unabhängig von der Woche und stören die
// Reihenfolge der geprüften Aufrufe nicht
function stubFetch(
  fetchMock: (url: string, options?: RequestInit) => Promise<Response>
) {
  vi.stubGlobal('fetch', (url: string, options?: RequestInit) =>
    String(url).includes('/attendance/calendar')
      ? Promise.resolve(Response.json([]))
      : options === undefined
        ? fetchMock(url)
        : fetchMock(url, options)
  )
}

afterEach(() => {
  vi.useRealTimers()
  document.cookie = 'XSRF-TOKEN=; Max-Age=0'
})

it('zeigt die Woche eines Schülers und entschuldigt alle offenen Fehlzeiten des gewählten Tages', async () => {
  vi.useFakeTimers({ toFake: ['Date'] })
  vi.setSystemTime(new Date('2026-09-15T07:00:00Z'))
  document.cookie = 'XSRF-TOKEN=csrf-test'
  const monday = historyDay({
    unexcusedMinutes: 20,
    excusedMinutes: 0,
    lateMinutes: 20,
    absenceLevel: 'PARTIAL',
    editable: true,
    canCorrectStatus: true,
    plannedMinutes: 90,
    canExcuseOpenAbsences: true
  })
  const week = {
    startsOn: '2026-09-14',
    endsOn: '2026-09-20',
    days: [monday]
  }
  let resolveWeek!: (response: Response) => void
  const refreshedWeek = new Promise<Response>((resolve) => {
    resolveWeek = resolve
  })
  const fetchMock = vi
    .fn()
    .mockResolvedValueOnce(Response.json(week))
    .mockResolvedValueOnce(Response.json({ changed: true }))
    .mockReturnValueOnce(refreshedWeek)
  stubFetch(fetchMock)
  const wrapper = mount(StudentAttendanceHistory, {
    props: { studentId: 4 },
    global: { plugins: [PrimeVue] }
  })

  await flushPromises()
  const url = '/api/students/4/attendance/week?date=2026-09-15'
  expect(fetchMock.mock.calls.map(([path]) => path)).toEqual([url])
  expect(wrapper.get('tr.history-partial').text()).toContain('14.09.2026')
  expect(wrapper.get('tr.history-partial').classes()).toContain(
    'history-editable'
  )
  await wrapper.get('button.day-select').trigger('click')
  await wrapper.get('form select').setValue('excuse')
  const confirm = vi.spyOn(window, 'confirm').mockReturnValue(true)
  await wrapper.get('form').trigger('submit')
  await flushPromises()

  expect(confirm).toHaveBeenCalledWith(
    expect.stringContaining('Offene Fehlzeiten entschuldigen?')
  )
  expect(fetchMock).toHaveBeenNthCalledWith(
    2,
    '/api/students/4/attendance/2026-09-14/open-absence-excuses',
    expect.objectContaining({
      method: 'POST',
      headers: expect.objectContaining({ 'X-XSRF-TOKEN': 'csrf-test' }),
      body: '{}'
    })
  )
  expect(fetchMock.mock.calls[2]?.[0]).toBe(url)
  expect(wrapper.find('tr.history-partial').exists()).toBe(true)
  expect(wrapper.find('[role="status"]').exists()).toBe(false)

  resolveWeek(
    Response.json({
      ...week,
      days: [
        {
          ...monday,
          unexcusedMinutes: 0,
          excusedMinutes: 20,
          absenceLevel: null,
          canExcuseOpenAbsences: false
        }
      ]
    })
  )
  await flushPromises()

  expect(wrapper.find('[role="status"]').exists()).toBe(false)
  expect(wrapper.find('option[value="excuse"]').exists()).toBe(false)
  expect(wrapper.find('option[value="minutes"]').exists()).toBe(false)
  expect(wrapper.find('tr.history-partial').exists()).toBe(false)
  expect(
    wrapper
      .findAll('tbody td')
      .map((cell) => cell.text())
      .slice(1, 5)
  ).toEqual(['20 Min.', '20 Min.', '0 Min.', '20 Min.'])
})

it('blättert zwei Kalenderwochen vor und merkt nur die erlaubten Status vor', async () => {
  vi.useFakeTimers({ toFake: ['Date'] })
  vi.setSystemTime(new Date('2026-09-15T07:00:00Z'))
  const day = historyDay({
    date: '2026-09-28',
    plannedMinutes: 90,
    canPlanStatus: true
  })
  const lastWeek = { startsOn: '2026-09-28', endsOn: '2026-10-04', days: [day] }
  const fetchMock = vi
    .fn()
    .mockResolvedValueOnce(
      Response.json({ startsOn: '2026-09-14', endsOn: '2026-09-20', days: [] })
    )
    .mockResolvedValueOnce(
      Response.json({ startsOn: '2026-09-21', endsOn: '2026-09-27', days: [] })
    )
    .mockResolvedValueOnce(Response.json(lastWeek))
    .mockResolvedValueOnce(Response.json({ changed: true }))
    .mockResolvedValueOnce(
      Response.json({
        ...lastWeek,
        days: [
          {
            ...day,
            plannedStatuses: [
              {
                startsAt: '09:30:00',
                endsAt: '11:00:00',
                status: 'BETRIEBLICH_ENTSCHULDIGT'
              }
            ]
          }
        ]
      })
    )
  stubFetch(fetchMock)
  const wrapper = mount(StudentAttendanceHistory, {
    props: { studentId: 4 },
    global: { plugins: [PrimeVue] }
  })
  await flushPromises()
  const nextWeek = wrapper.get<HTMLButtonElement>(
    'button[aria-label="Nächste Woche"]'
  )
  for (const date of ['2026-09-22', '2026-09-29']) {
    expect(nextWeek.element.disabled).toBe(false)
    await nextWeek.trigger('click')
    await flushPromises()
    expect(fetchMock.mock.lastCall?.[0]).toBe(
      `/api/students/4/attendance/week?date=${date}`
    )
  }
  expect(nextWeek.element.disabled).toBe(true)
  await wrapper.get('button.day-select').trigger('click')
  const [action, status] = wrapper.findAll('form select')
  expect(
    action?.findAll('option').map((option) => option.element.value)
  ).toEqual(['status'])
  expect(
    status?.findAll('option').map((option) => option.element.value)
  ).toEqual(['', 'BETRIEBLICH_ENTSCHULDIGT', 'ENTSCHULDIGT'])
  await status?.setValue('BETRIEBLICH_ENTSCHULDIGT')
  const [start, end] = wrapper.findAll('form input.german-time')
  await start?.setValue('09:30')
  await end?.setValue('11:00')
  await wrapper.get('form').trigger('submit')
  await flushPromises()

  expect(fetchMock).toHaveBeenNthCalledWith(
    4,
    '/api/students/4/attendance/2026-09-28/status-periods',
    expect.objectContaining({
      method: 'POST',
      body: '{"status":"BETRIEBLICH_ENTSCHULDIGT","startsAt":"09:30","endsAt":"11:00"}'
    })
  )
  expect(wrapper.text()).toContain(
    'Vorgemerkt 09:30–11:00 Uhr · Betrieblich entschuldigt'
  )
  // Nach dem Speichern ist das Formular wieder leer
  expect(
    wrapper.findAll<HTMLSelectElement>('form select')[1]?.element.value
  ).toBe('')
  expect(
    wrapper
      .findAll<HTMLInputElement>('form input.german-time')
      .map((input) => input.element.value)
  ).toEqual(['', ''])
  await wrapper.get('form input[type="checkbox"]').setValue(true)
  expect(wrapper.find('form input.german-time').exists()).toBe(false)
  expect(wrapper.get('form button[type="submit"]').text()).toBe(
    'Schultag vormerken'
  )
  fetchMock
    .mockResolvedValueOnce(Response.json({ changed: true }))
    .mockResolvedValueOnce(Response.json(lastWeek))
  // Der ganze Schultag wird wie andere folgenreiche Korrekturen erst nach Rückfrage gebucht
  const confirm = vi.spyOn(window, 'confirm').mockReturnValue(true)
  await wrapper.get('form').trigger('submit')
  await flushPromises()
  expect(confirm).toHaveBeenCalledWith(
    expect.stringContaining('Ganzen Schultag vormerken?')
  )
  expect(fetchMock).toHaveBeenNthCalledWith(
    6,
    '/api/students/4/attendance/2026-09-28/school-day-excuses',
    expect.objectContaining({ method: 'POST', body: '{}' })
  )
  expect(wrapper.emitted('corrected')).toBeUndefined()
})

it('bietet Fehlminuten nur an, solange welche offen sein können, und nimmt nur ganze Zahlen an', async () => {
  vi.useFakeTimers({ toFake: ['Date'] })
  vi.setSystemTime(new Date('2026-09-17T07:00:00Z'))
  const bookable = {
    editable: true,
    canCorrectStatus: true,
    canBookMinutes: true,
    plannedMinutes: 90,
    excusedMinutes: 0
  }
  const week = {
    startsOn: '2026-09-14',
    endsOn: '2026-09-20',
    days: [
      historyDay({
        ...bookable,
        date: '2026-09-14',
        unexcusedMinutes: 90,
        manualAbsenceLimit: 0
      }),
      historyDay({
        ...bookable,
        date: '2026-09-15',
        unexcusedMinutes: 60,
        manualAbsenceLimit: 30
      })
    ]
  }
  const fetchMock = vi.fn().mockResolvedValue(Response.json(week))
  stubFetch(fetchMock)
  const wrapper = mount(StudentAttendanceHistory, {
    props: { studentId: 4 },
    global: { plugins: [PrimeVue] }
  })
  await flushPromises()
  const actions = () =>
    wrapper
      .findAll('form select')[0]
      ?.findAll('option')
      .map((option) => option.element.value)

  const [fullDay, openDay] = wrapper.findAll('button.day-select')
  await fullDay?.trigger('click')
  expect(actions()).toEqual(['status'])
  await openDay?.trigger('click')
  expect(actions()).toEqual(['status', 'minutes'])

  await wrapper.get('form select').setValue('minutes')
  await wrapper.get('input[type="number"]').setValue('1e2')
  await wrapper.get('input[maxlength="200"]').setValue('früher gegangen')
  await wrapper.get('form').trigger('submit')
  await flushPromises()

  expect(wrapper.get('form [role="alert"]').text()).toContain('ganze Zahl')
  expect(fetchMock).toHaveBeenCalledTimes(1)
})

it.each([
  [
    'einem Konflikt',
    Response.json({ code: 'ATTENDANCE_BOOKING_CHANGED' }, { status: 409 }),
    'bereits mit anderen Minuten gespeichert',
    3
  ],
  [
    'einer abgelehnten Eingabe',
    Response.json({ code: 'INVALID_ATTENDANCE_DATE' }, { status: 400 }),
    'Für dieses Datum ist die Änderung nicht möglich',
    2
  ],
  [
    'gescheitertem Neuladen nach dem Speichern',
    Response.json({ changed: true }),
    'Gespeichert. Die Woche konnte nicht aktualisiert werden.',
    3
  ]
])(
  'meldet nach %s den passenden Hinweis und lädt die Woche nur bei Bedarf neu',
  async (_, answer, message, calls) => {
    vi.useFakeTimers({ toFake: ['Date'] })
    vi.setSystemTime(new Date('2026-09-15T07:00:00Z'))
    const week = {
      startsOn: '2026-09-14',
      endsOn: '2026-09-20',
      days: [
        historyDay({
          unexcusedMinutes: 20,
          excusedMinutes: 0,
          absenceLevel: 'PARTIAL',
          editable: true,
          plannedMinutes: 90,
          canExcuseOpenAbsences: true
        })
      ]
    }
    // Nach der Antwort auf die Buchung scheitert jedes weitere Laden
    const fetchMock = vi
      .fn()
      .mockResolvedValueOnce(Response.json(week))
      .mockResolvedValueOnce(answer)
      .mockResolvedValue(new Response(null, { status: 500 }))
    stubFetch(fetchMock)
    vi.spyOn(window, 'confirm').mockReturnValue(true)
    const wrapper = mount(StudentAttendanceHistory, {
      props: { studentId: 4 },
      global: { plugins: [PrimeVue] }
    })
    await flushPromises()

    await wrapper.get('button.day-select').trigger('click')
    await wrapper.get('form select').setValue('excuse')
    await wrapper.get('form').trigger('submit')
    await flushPromises()

    expect(fetchMock).toHaveBeenCalledTimes(calls)
    expect(wrapper.get('[role="alert"]').text()).toContain(message)
  }
)

it('nimmt die Entschuldigungen eines versehentlich entschuldigten Tages zurück', async () => {
  vi.useFakeTimers({ toFake: ['Date'] })
  vi.setSystemTime(new Date('2026-09-15T07:00:00Z'))
  document.cookie = 'XSRF-TOKEN=csrf-test'
  const week = {
    startsOn: '2026-09-14',
    endsOn: '2026-09-20',
    days: [
      historyDay({
        unexcusedMinutes: 0,
        excusedMinutes: 180,
        editable: true,
        canCorrectStatus: true,
        plannedMinutes: 180,
        fullAbsence: 'ENTSCHULDIGT',
        canRevokeExcusals: true
      })
    ]
  }
  const fetchMock = vi
    .fn()
    .mockResolvedValueOnce(Response.json(week))
    .mockResolvedValueOnce(Response.json({ changed: true }))
    .mockResolvedValue(Response.json(week))
  stubFetch(fetchMock)
  const wrapper = mount(StudentAttendanceHistory, {
    props: { studentId: 4 },
    global: { plugins: [PrimeVue] }
  })
  await flushPromises()

  await wrapper.get('button.day-select').trigger('click')
  await wrapper.get('form select').setValue('revokeExcusals')
  expect(wrapper.get('.form-note').text()).toContain('abgewiesen')
  const confirm = vi.spyOn(window, 'confirm').mockReturnValue(true)
  await wrapper.get('form').trigger('submit')
  await flushPromises()

  expect(confirm).toHaveBeenCalledWith(
    expect.stringContaining('Entschuldigungen zurücknehmen?')
  )
  expect(fetchMock).toHaveBeenNthCalledWith(
    2,
    '/api/students/4/attendance/2026-09-14/excuses',
    expect.objectContaining({ method: 'DELETE' })
  )
})

it('zeigt händische Minuten neben einem entschuldigten Fehltag als unentschuldigt', async () => {
  vi.useFakeTimers({ toFake: ['Date'] })
  vi.setSystemTime(new Date('2026-09-15T07:00:00Z'))
  const week = {
    startsOn: '2026-09-14',
    endsOn: '2026-09-20',
    days: [
      historyDay({
        unexcusedMinutes: 15,
        excusedMinutes: 180,
        manualAbsenceMinutes: 15,
        fullAbsence: 'ENTSCHULDIGT'
      })
    ]
  }
  stubFetch(() => Promise.resolve(Response.json(week)))
  const wrapper = mount(StudentAttendanceHistory, {
    props: { studentId: 4 },
    global: { plugins: [PrimeVue] }
  })

  await flushPromises()
  const headers = wrapper.findAll('thead th').map((cell) => cell.text())
  const cells = wrapper.get('tbody tr').findAll('td')
  expect(cells[headers.indexOf('Entschuldigt')]?.text()).toBe('1 Tag')
  expect(cells[headers.indexOf('Unentschuldigt')]?.get('span').text()).toBe(
    '15 Min.'
  )
})
