import { flushPromises, mount } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { routeLocationKey } from 'vue-router'
import PrimeVue from 'primevue/config'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

import type { PlanningOverview } from '@/api/planning'
import { notice } from '@/notice'
import { useAuthStore } from '@/stores/auth'
import SchedulePlanningView from './SchedulePlanningView.vue'

const overview: PlanningOverview = {
  timetables: [
    {
      id: 1,
      name: 'Stundenplan A',
      slots: [
        {
          id: 1,
          weekday: 'MONTAG',
          startsAt: '07:30:00',
          endsAt: '09:00:00',
          roomId: 1,
          roomNumber: 'R01',
          validFrom: null
        }
      ]
    }
  ],
  blockPlans: [
    {
      id: 1,
      name: 'Blockplan 2026',
      startsOn: '2026-09-01',
      endsOn: '2026-12-31',
      deleteAfter: '2027-06-30',
      blocks: [
        { id: 1, startsOn: '2026-09-14', endsOn: '2026-09-18', classIds: [1] },
        { id: 2, startsOn: '2026-09-21', endsOn: '2026-09-25', classIds: [] }
      ]
    },
    {
      id: 2,
      name: 'Fremder Blockplan',
      startsOn: '2026-09-01',
      endsOn: '2026-12-31',
      deleteAfter: '2027-06-30',
      blocks: [
        { id: 3, startsOn: '2026-10-05', endsOn: '2026-10-09', classIds: [] }
      ]
    }
  ],
  rooms: [
    { id: 1, roomNumber: 'R01' },
    { id: 2, roomNumber: 'R02' }
  ],
  classes: [{ id: 1, classCode: 'KL-A', blockPlanId: 1, timetableId: 1 }]
}

function mountAs(role: 'admin' | 'lehrkraft', attachTo?: HTMLElement) {
  const pinia = createPinia()
  setActivePinia(pinia)
  useAuthStore().user = { name: 'Test', role }
  return mount(SchedulePlanningView, {
    attachTo,
    global: {
      plugins: [pinia, PrimeVue],
      stubs: { ClassTimetableWeek: role === 'admin' },
      provide: {
        [routeLocationKey as symbol]: {
          query: { klasse: '1', datum: '2026-09-14' }
        }
      }
    }
  })
}

describe('SchedulePlanningView', () => {
  const fetchMock = vi.fn()

  beforeEach(() => {
    vi.stubGlobal('fetch', fetchMock)
    vi.stubGlobal(
      'ResizeObserver',
      class {
        observe() {}
        unobserve() {}
        disconnect() {}
      }
    )
  })

  afterEach(() => {
    fetchMock.mockReset()
  })

  it('zeigt Lehrkräften den Kalenderstundenplan ihrer Klassen ohne Bearbeitung', async () => {
    fetchMock
      .mockResolvedValueOnce(Response.json([{ id: 1, classCode: 'KL-A' }]))
      .mockResolvedValueOnce(
        Response.json({
          blocks: [{ startsOn: '2026-09-14', endsOn: '2026-09-18' }]
        })
      )
      .mockResolvedValueOnce(
        Response.json([
          {
            date: '2026-09-14',
            lessons: [
              {
                startsAt: '07:30:00',
                endsAt: '09:00:00',
                roomNumber: 'R01'
              }
            ]
          },
          { date: '2026-09-15', lessons: [] },
          { date: '2026-09-16', lessons: [] },
          { date: '2026-09-17', lessons: [] },
          { date: '2026-09-18', lessons: [] }
        ])
      )
    const wrapper = mountAs('lehrkraft')
    await flushPromises()

    expect(fetchMock.mock.calls.map(([url]) => url)).toEqual([
      '/api/classes',
      '/api/planning/classes/1/schedule',
      '/api/planning/classes/1/week?date=2026-09-14'
    ])
    const table = wrapper.get('table')
    expect(table.text()).toContain('Montag')
    expect(table.text()).toContain('Freitag')
    expect(table.text()).toContain('Unterricht')
    expect(table.get('.week-grid__lesson').text()).toContain('Raum R01')
    expect(wrapper.text()).toContain('38. KW 2026')
    expect(wrapper.text()).toContain('Schuljahr 2026/27')
    expect(wrapper.find('[role="tablist"]').exists()).toBe(false)
  })

  it('startet mit dem Stundenplan und zeigt jeweils nur den gewählten Planungsbereich', async () => {
    fetchMock.mockResolvedValue(Response.json(overview))
    const wrapper = mountAs('admin')
    await flushPromises()

    expect(fetchMock).toHaveBeenCalledWith('/api/planning', expect.anything())
    const tabs = wrapper.findAll('[role="tab"]')
    const panels = wrapper.findAll('[role="tabpanel"]')
    expect(tabs.map((tab) => tab.text())).toEqual([
      'Stundenplan',
      'Blockplan',
      'Klassenplanung'
    ])
    expect(tabs[0]?.attributes('aria-selected')).toBe('true')
    expect(panels.map((panel) => panel.isVisible())).toEqual([
      true,
      false,
      false
    ])
    expect(panels[0]?.text()).toContain('Montag')
    expect(panels[0]?.text()).toContain('07:30')
    expect(panels[0]?.text()).toContain('R01')

    await tabs[1]?.trigger('click')
    expect(panels.map((panel) => panel.isVisible())).toEqual([
      false,
      true,
      false
    ])
    expect(panels[1]?.text()).toContain('30.06.2027')
    expect(panels[1]?.text()).toContain('KL-A')

    await tabs[2]?.trigger('click')
    expect(panels.map((panel) => panel.isVisible())).toEqual([
      false,
      false,
      true
    ])
    expect(panels[2]?.text()).toContain('Block zuordnen')
    expect(fetchMock).toHaveBeenCalledTimes(1)
  })

  it('zeigt die Werktage des gewählten Blockplans über den Jahreswechsel', async () => {
    fetchMock.mockResolvedValue(
      Response.json({
        ...overview,
        blockPlans: [
          {
            id: 1,
            name: 'Winterplan',
            startsOn: '2026-11-02',
            endsOn: '2027-02-26',
            deleteAfter: '2027-08-26',
            blocks: [
              {
                id: 1,
                startsOn: '2026-12-28',
                endsOn: '2027-01-08',
                classIds: [1]
              }
            ]
          },
          {
            id: 2,
            name: 'Langer Blockplan',
            startsOn: '2026-07-01',
            endsOn: '2027-09-30',
            deleteAfter: '2028-03-30',
            blocks: [
              {
                id: 2,
                startsOn: '2026-10-05',
                endsOn: '2026-10-09',
                classIds: []
              },
              {
                id: 3,
                startsOn: '2027-06-07',
                endsOn: '2027-06-11',
                classIds: []
              }
            ]
          }
        ]
      })
    )
    const wrapper = mountAs('admin', document.body)
    try {
      await flushPromises()
      await wrapper.get('[role="tab"][id$="_tab_blockplan"]').trigger('click')
      const panel = wrapper.get('[role="tabpanel"][id$="_tabpanel_blockplan"]')
      const day = (date: string) => panel.get(`[data-date="${date}"]`)
      const dates = panel.findAll('[data-date]')

      expect(dates[0]?.attributes('data-date')).toBe('2026-10-01')
      expect(dates.at(-1)?.attributes('data-date')).toBe('2027-03-31')
      expect(day('2026-10-01').classes()).toContain('ausserhalb')
      expect(day('2026-12-25').classes()).toContain('betrieb')
      expect(day('2026-12-28').classes()).toContain('unterricht')
      expect(panel.find('[data-date="2027-01-02"]').exists()).toBe(false)
      expect(day('2027-01-08').classes()).toContain('unterricht')
      expect(day('2027-01-11').classes()).toContain('betrieb')
      expect(panel.get('table').text()).toContain('KL-A')
      expect(panel.text()).toContain('10 Unterrichtstage · 75 Betriebstage')

      await day('2027-01-08').trigger('mouseenter')
      await vi.waitFor(() =>
        expect(document.querySelector('[role="tooltip"]')?.textContent).toBe(
          '28.12.2026 – 08.01.2027'
        )
      )

      await panel.get('select').setValue('2')
      expect(document.querySelector('[role="tooltip"]')).toBeNull()
      expect(day('2026-10-05').classes()).toContain('unterricht')
      expect(day('2027-06-11').classes()).toContain('unterricht')
      const longPlanDates = panel.findAll('[data-date]')
      expect(longPlanDates[0]?.attributes('data-date')).toBe('2026-06-01')
      expect(longPlanDates.at(-1)?.attributes('data-date')).toBe('2027-10-29')
      const visibleMonths = new Set(
        longPlanDates.map((cell) => cell.attributes('data-date')?.slice(0, 7))
      )
      expect([...visibleMonths]).toEqual([
        '2026-06',
        '2026-07',
        '2026-08',
        '2026-09',
        '2026-10',
        '2026-11',
        '2026-12',
        '2027-01',
        '2027-02',
        '2027-03',
        '2027-04',
        '2027-05',
        '2027-06',
        '2027-07',
        '2027-08',
        '2027-09',
        '2027-10'
      ])
      expect(day('2027-03-15').classes()).toContain('betrieb')
      expect(panel.text()).toContain('10 Unterrichtstage · 317 Betriebstage')
    } finally {
      wrapper.unmount()
    }
  })

  it('behält den Kalenderzeitraum nach dem Speichern des ersten Unterrichtsblocks', async () => {
    const plan = {
      id: 1,
      name: 'Schuljahr',
      startsOn: '2026-07-01',
      endsOn: '2027-06-30',
      deleteAfter: '2027-12-30',
      blocks: []
    }
    const block = { startsOn: '2027-01-11', endsOn: '2027-01-15' }
    fetchMock
      .mockResolvedValueOnce(Response.json({ ...overview, blockPlans: [plan] }))
      .mockResolvedValueOnce(new Response(null, { status: 201 }))
      .mockResolvedValueOnce(
        Response.json({
          ...overview,
          blockPlans: [{ ...plan, blocks: [{ ...block, id: 1, classIds: [] }] }]
        })
      )
    const wrapper = mountAs('admin')
    await flushPromises()
    await wrapper.get('[role="tab"][id$="_tab_blockplan"]').trigger('click')
    const panel = wrapper.get('[role="tabpanel"][id$="_tabpanel_blockplan"]')
    const visibleDates = () =>
      panel.findAll('[data-date]').map((cell) => cell.attributes('data-date'))
    const before = visibleDates()
    expect(before[0]).toBe('2026-06-01')
    expect(before.at(-1)).toBe('2027-07-30')

    const form = panel
      .findAll('form')
      .find((form) => form.text().includes('Unterrichtsblock hinzufügen'))!
    expect(form.get('button[type="submit"]').text()).toBe(
      'Unterrichtsblock speichern'
    )
    await form.get('input[aria-label="Beginn"]').setValue('11.01.2027')
    await form.get('input[aria-label="Ende"]').setValue('15.01.2027')
    await form.trigger('submit')
    await flushPromises()

    expect(fetchMock).toHaveBeenCalledWith(
      '/api/planning/block-plans/1/blocks',
      expect.objectContaining({ method: 'POST', body: JSON.stringify(block) })
    )
    expect(visibleDates()).toEqual(before)
    expect(panel.get('[data-date="2027-01-11"]').classes()).toContain(
      'unterricht'
    )
    expect(panel.get('[data-date="2027-06-30"]').classes()).toContain('betrieb')
  })

  it('korrigiert den aktuellen Blockplan nach Bestätigung auf einen überlappenden Plan', async () => {
    vi.spyOn(window, 'confirm').mockReturnValue(true)
    fetchMock
      .mockResolvedValueOnce(Response.json(overview))
      .mockResolvedValueOnce(new Response(null, { status: 204 }))
      .mockResolvedValueOnce(
        Response.json({
          ...overview,
          classes: overview.classes.map((schoolClass) => ({
            ...schoolClass,
            blockPlanId: 2
          }))
        })
      )
    const wrapper = mountAs('admin')
    await flushPromises()
    await wrapper
      .get('[role="tab"][id$="_tab_klassenplanung"]')
      .trigger('click')
    const panel = wrapper.get(
      '[role="tabpanel"][id$="_tabpanel_klassenplanung"]'
    )
    const correction = panel
      .findAll('form')
      .find((form) => form.text().includes('Richtiger Blockplan'))!
    await correction.get('select').setValue('2')
    await correction.trigger('submit')
    await flushPromises()

    expect(fetchMock).toHaveBeenCalledWith(
      '/api/planning/classes/1/block-plan-correction',
      expect.objectContaining({
        method: 'POST',
        body: JSON.stringify({ expectedBlockPlanId: 1, nextBlockPlanId: 2 })
      })
    )
    expect(panel.get('dl').text()).toContain('Fremder Blockplan')
  })

  it('lässt freie Blöcke zu und sperrt Überschneidungen desselben Stundenplans', async () => {
    const [ownPlan, otherPlan] = overview.blockPlans
    const planning: PlanningOverview = {
      ...overview,
      classes: [
        ...overview.classes,
        { id: 2, classCode: 'KL-B', blockPlanId: 2, timetableId: 1 }
      ],
      blockPlans: [
        {
          ...ownPlan!,
          blocks: [
            ...ownPlan!.blocks,
            {
              id: 4,
              startsOn: '2026-09-28',
              endsOn: '2026-10-05',
              classIds: []
            }
          ]
        },
        {
          ...otherPlan!,
          blocks: [{ ...otherPlan!.blocks[0]!, classIds: [2] }]
        }
      ]
    }
    fetchMock
      .mockResolvedValueOnce(Response.json(planning))
      .mockResolvedValueOnce(new Response(null, { status: 204 }))
      .mockResolvedValueOnce(Response.json(planning))
    const wrapper = mountAs('admin')
    await flushPromises()

    await wrapper.findAll('[role="tab"]')[2]!.trigger('click')
    const form = wrapper
      .findAll('form')
      .find((form) => form.text().includes('Block zuordnen'))!
    const select = form.get('select')
    const options = select.findAll('option')
    expect(
      options.map((option) => [option.element.value, option.element.disabled])
    ).toEqual([
      ['2', false],
      ['4', true]
    ])
    expect(options[1]?.text()).toContain('Stundenplan belegt')
    await select.setValue('2')
    await form.trigger('submit')
    await flushPromises()
    expect(fetchMock).toHaveBeenNthCalledWith(
      2,
      '/api/planning/classes/1/blocks',
      expect.objectContaining({ method: 'POST', body: '{"blockId":2}' })
    )
  })

  it('wählt nach dem Neuladen eine vorhandene Klasse, wenn die gewählte fehlt', async () => {
    const secondClass = {
      id: 2,
      classCode: 'KL-B',
      blockPlanId: 1,
      timetableId: 1
    }
    fetchMock
      .mockResolvedValueOnce(
        Response.json({
          ...overview,
          classes: [...overview.classes, secondClass]
        })
      )
      .mockResolvedValueOnce(
        Response.json({ ...overview, classes: [secondClass] })
      )
    const wrapper = mountAs('admin')
    await flushPromises()
    await wrapper.findAll('[role="tab"]')[2]!.trigger('click')
    const panel = wrapper.findAll('[role="tabpanel"]')[2]!
    expect(panel.get<HTMLSelectElement>('select').element.value).toBe('1')

    // Etwa nach dem Löschen der Klasse über Klassenlotse
    window.dispatchEvent(new Event('management:changed'))
    await flushPromises()

    expect(panel.get<HTMLSelectElement>('select').element.value).toBe('2')
    expect(panel.text()).toContain('Block zuordnen')
    expect(panel.text()).not.toContain('Noch keine Klassen vorhanden.')
  })

  it('fokussiert den Konflikt beim Speichern und springt nach oben', async () => {
    const scrollTo = vi.spyOn(window, 'scrollTo').mockImplementation(() => {})
    fetchMock
      .mockResolvedValueOnce(Response.json(overview))
      .mockResolvedValueOnce(
        Response.json({ code: 'OVERLAPPING_TIMETABLE_SLOT' }, { status: 409 })
      )
    const wrapper = mountAs('admin', document.body)
    await flushPromises()

    const form = wrapper
      .findAll('form')
      .find((candidate) =>
        candidate.text().includes('Unterrichtszeit hinzufügen')
      )!
    await form.find('select').setValue('DIENSTAG')
    await form.find('input[aria-label="Beginn"]').setValue('08:00')
    await form.find('input[aria-label="Ende"]').setValue('08:45')
    await form.findAll('select')[2].setValue('1')
    await form.trigger('submit')
    await flushPromises()

    expect(fetchMock).toHaveBeenLastCalledWith(
      '/api/planning/timetables/1/slots',
      expect.objectContaining({
        method: 'POST',
        body: JSON.stringify({
          weekday: 'DIENSTAG',
          startsAt: '08:00',
          endsAt: '08:45',
          roomId: 1,
          subject: null,
          teacherId: null
        })
      })
    )
    const alert = wrapper.get('[role="alert"]')
    expect(alert.text()).toBe(
      'Die Unterrichtszeit überschneidet sich mit einer vorhandenen Unterrichtszeit dieses Stundenplans.'
    )
    expect(scrollTo).toHaveBeenCalledWith({ top: 0, behavior: 'instant' })
    expect(document.activeElement).toBe(alert.element)
    expect(
      form.get<HTMLInputElement>('input[aria-label="Beginn"]').element.value
    ).toBe('08:00')
  })

  it.each([200, 500])(
    'ignoriert eine überholte Planungsantwort mit HTTP %i',
    async (status) => {
      let finishOldRequest!: (response: Response) => void
      const oldRequest = new Promise<Response>((resolve) => {
        finishOldRequest = resolve
      })
      const latest = {
        ...overview,
        timetables: [{ ...overview.timetables[0]!, name: 'Aktueller Plan' }]
      }
      const scrollTo = vi.spyOn(window, 'scrollTo').mockImplementation(() => {})
      fetchMock
        .mockReturnValueOnce(oldRequest)
        .mockResolvedValueOnce(Response.json(latest))

      const wrapper = mountAs('admin', document.body)
      window.dispatchEvent(new Event('management:changed'))
      await flushPromises()
      expect(fetchMock.mock.calls[0]?.[1].signal.aborted).toBe(true)
      expect(wrapper.text()).toContain('Aktueller Plan')

      finishOldRequest(Response.json(overview, { status: status }))
      await flushPromises()
      expect(wrapper.text()).toContain('Aktueller Plan')
      expect(wrapper.find('[role="alert"]').exists()).toBe(false)
      expect(scrollTo).not.toHaveBeenCalled()
    }
  )

  it('füllt die Slotbearbeitung vor und zeigt den ersten geänderten Termin', async () => {
    fetchMock
      .mockResolvedValueOnce(Response.json(overview))
      .mockResolvedValueOnce(Response.json({ effectiveOn: '2026-09-22' }))
      .mockResolvedValueOnce(Response.json(overview))
    const wrapper = mountAs('admin')
    await flushPromises()

    await wrapper
      .get('button[aria-label="Unterrichtszeit Montag 07:30 bearbeiten"]')
      .trigger('click')
    const form = wrapper
      .findAll('form')
      .find((candidate) =>
        candidate.text().includes('Unterrichtszeit bearbeiten')
      )!
    const [weekday, , room] = form.findAll('select')
    const startsAt = form.get<HTMLInputElement>('input[aria-label="Beginn"]')
    const endsAt = form.get<HTMLInputElement>('input[aria-label="Ende"]')
    expect([
      weekday.element.value,
      startsAt.element.value,
      endsAt.element.value,
      room.element.value
    ]).toEqual(['MONTAG', '07:30', '09:00', '1'])
    await weekday.setValue('DIENSTAG')
    await startsAt.setValue('08:00')
    await endsAt.setValue('09:30')
    await room.setValue('2')
    await form.trigger('submit')
    await flushPromises()

    expect(fetchMock).toHaveBeenNthCalledWith(
      2,
      '/api/planning/timetables/1/slots/1',
      expect.objectContaining({
        method: 'PUT',
        body: JSON.stringify({
          weekday: 'DIENSTAG',
          startsAt: '08:00',
          endsAt: '09:30',
          roomId: 2,
          subject: null,
          teacherId: null
        })
      })
    )
    expect(notice.value).toBe('Unterrichtszeit geändert ab 22.09.2026.')
  })

  it('löscht zukünftige Termine erst nach Bestätigung', async () => {
    fetchMock
      .mockResolvedValueOnce(Response.json(overview))
      .mockResolvedValueOnce(Response.json({ effectiveOn: '2026-09-21' }))
      .mockResolvedValueOnce(Response.json(overview))
    const confirm = vi
      .spyOn(window, 'confirm')
      .mockReturnValueOnce(false)
      .mockReturnValueOnce(true)
    const wrapper = mountAs('admin')
    await flushPromises()

    const button = wrapper.get(
      'button[aria-label="Unterrichtszeit Montag 07:30 löschen"]'
    )
    await button.trigger('click')
    expect(fetchMock).toHaveBeenCalledTimes(1)
    await button.trigger('click')
    await flushPromises()

    expect(confirm).toHaveBeenCalledTimes(2)
    expect(fetchMock).toHaveBeenNthCalledWith(
      2,
      '/api/planning/timetables/1/slots/1',
      expect.objectContaining({ method: 'DELETE' })
    )
    expect(notice.value).toBe('Unterrichtszeit entfällt ab 21.09.2026.')
  })

  it('sendet bei Doppelklick nur eine Anfrage und meldet ein gescheitertes Neuladen als gespeichert', async () => {
    let overviewCalls = 0
    fetchMock.mockImplementation(async (_url: string, init?: RequestInit) => {
      if (init?.method === 'POST')
        return Response.json({ id: 9 }, { status: 201 })
      overviewCalls += 1
      return overviewCalls === 1
        ? Response.json(overview)
        : new Response(null, { status: 500 })
    })
    const wrapper = mountAs('admin')
    await flushPromises()
    const form = wrapper
      .findAll('form')
      .find((candidate) => candidate.text().includes('Neuer Stundenplan'))!
    await form.find('input').setValue('Plan B')

    void form.trigger('submit')
    void form.trigger('submit')
    await flushPromises()

    const posts = fetchMock.mock.calls.filter(
      ([, init]) => init?.method === 'POST'
    )
    expect(posts).toHaveLength(1)
    expect(wrapper.get('[role="alert"] p').text()).toBe(
      'Gespeichert. Die Planung konnte nicht geladen werden.'
    )
  })
})
