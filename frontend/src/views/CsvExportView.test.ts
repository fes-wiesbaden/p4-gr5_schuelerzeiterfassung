import { flushPromises, mount } from '@vue/test-utils'
import PrimeVue from 'primevue/config'
import { expect, it, vi } from 'vitest'
import CsvExportView from './CsvExportView.vue'

// Beantwortet Klassen und Schüler; der Export antwortet mit `exported`
function stubFetch(exported: () => Response) {
  const fetchMock = vi.fn<
    (url: string, init?: RequestInit) => Promise<Response>
  >(async (url) => {
    if (url === '/api/classes')
      return Response.json([
        { id: 1, classCode: '26A' },
        { id: 2, classCode: '26B' }
      ])
    if (url === '/api/students')
      return Response.json([
        { id: 11, classId: 1, firstName: 'Ada', lastName: 'Muster' },
        { id: 21, classId: 2, firstName: 'Max', lastName: 'Muster' }
      ])
    return exported()
  })
  vi.stubGlobal('fetch', fetchMock)
  return fetchMock
}

async function mountView() {
  const wrapper = mount(CsvExportView, { global: { plugins: [PrimeVue] } })
  await flushPromises()
  return wrapper
}

it('lädt eine Klasse, einen Schüler und eine klassenübergreifende Gruppe herunter', async () => {
  const fetchMock = stubFetch(() => new Response('Klasse;Name'))
  // jsdom kennt keine Blob-Adressen. Ein Ersatz für das ganze URL-Objekt würde
  // auch das Lesen der Cookies für den CSRF-Schutz zerstören
  URL.createObjectURL = vi.fn(() => 'blob:csv')
  URL.revokeObjectURL = vi.fn()
  const download = vi
    .spyOn(HTMLAnchorElement.prototype, 'click')
    .mockImplementation(function (this: HTMLAnchorElement) {
      expect(this.download).toBe('anwesenheit.csv')
    })

  const wrapper = await mountView()
  await wrapper.get('form').trigger('submit')
  await flushPromises()

  await wrapper.get('select').setValue('student')
  await flushPromises()
  await wrapper.findAll('select')[1]!.setValue('11')
  await wrapper.get('form').trigger('submit')
  await flushPromises()

  await wrapper.get('select').setValue('group')
  for (const checkbox of wrapper.findAll('input[type="checkbox"]')) {
    await checkbox.setValue(true)
  }
  await wrapper.get('form').trigger('submit')
  await flushPromises()

  const exports = fetchMock.mock.calls
    .filter(([url]) => url === '/api/attendance/export')
    .map(([, init]) => JSON.parse(String(init?.body)))
  expect(exports).toEqual([
    { classes: { 1: [] } },
    { classes: { 1: [11] } },
    { classes: { 1: [11], 2: [21] } }
  ])
  // Die Schülerliste wird nur einmal geladen
  expect(
    fetchMock.mock.calls.filter(([url]) => url === '/api/students')
  ).toHaveLength(1)
  expect(download).toHaveBeenCalledTimes(3)
})

it.each([
  ['class', 'Für die ausgewählte Klasse'],
  ['student', 'Für den ausgewählten Schüler'],
  ['group', 'Für mindestens einen Schüler der Gruppe']
] as const)(
  'erklärt fehlende Blockplandaten für die Auswahl %s',
  async (mode, subject) => {
    stubFetch(() =>
      Response.json({ code: 'NO_EXPORT_BLOCK_DATA' }, { status: 400 })
    )
    const wrapper = await mountView()
    await wrapper.get('select').setValue(mode)
    await flushPromises()
    if (mode === 'student') await wrapper.findAll('select')[1]!.setValue('11')
    if (mode === 'group')
      await wrapper.get('input[type="checkbox"]').setValue(true)
    await wrapper.get('form').trigger('submit')
    await flushPromises()
    expect(wrapper.get('[role="alert"]').text()).toContain(
      `${subject} sind die Blockplandaten nicht mehr verfügbar.`
    )
  }
)
