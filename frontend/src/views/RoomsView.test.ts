import { flushPromises, mount } from '@vue/test-utils'
import PrimeVue from 'primevue/config'
import { expect, it, vi } from 'vitest'
import RoomsView from './RoomsView.vue'

it('sendet die Terminalnummer beim Anlegen und eine leere Nummer beim Entfernen', async () => {
  const room = { id: 7, roomNumber: 'R01', terminalId: 9001 }
  const fetchMock = vi
    .fn()
    .mockResolvedValueOnce(Response.json([]))
    .mockResolvedValueOnce(new Response(null, { status: 201 }))
    .mockResolvedValueOnce(Response.json([room]))
    .mockResolvedValueOnce(new Response(null, { status: 204 }))
    .mockResolvedValueOnce(Response.json([{ ...room, terminalId: null }]))
  vi.stubGlobal('fetch', fetchMock)
  const wrapper = mount(RoomsView, { global: { plugins: [PrimeVue] } })
  await flushPromises()

  await wrapper.get('button.primary').trigger('click')
  await wrapper.get('input[name="roomNumber"]').setValue(room.roomNumber)
  await wrapper.get('input[name="terminalId"]').setValue('9001')
  await wrapper.get('form').trigger('submit')
  await flushPromises()
  expect(fetchMock).toHaveBeenNthCalledWith(
    2,
    '/api/rooms',
    expect.objectContaining({
      method: 'POST',
      body: '{"roomNumber":"R01","terminalId":"9001"}'
    })
  )

  await wrapper.get('button[aria-label="Bearbeiten: R01"]').trigger('click')
  const terminal = wrapper.get<HTMLInputElement>('input[name="terminalId"]')
  expect(terminal.element.value).toBe('9001')
  await terminal.setValue('')
  await wrapper.get('form').trigger('submit')
  await flushPromises()
  expect(fetchMock).toHaveBeenNthCalledWith(
    4,
    '/api/rooms/7',
    expect.objectContaining({
      method: 'PUT',
      body: '{"roomNumber":"R01","terminalId":""}'
    })
  )
})
