import { flushPromises, mount } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import PrimeVue from 'primevue/config'
import { afterEach, beforeEach, expect, it, vi } from 'vitest'

import router from '@/router'
import LoginView from './LoginView.vue'

beforeEach(() => {
  setActivePinia(createPinia())
})

afterEach(() => {
  document.cookie = 'XSRF-TOKEN=; Max-Age=0'
})

it.each([
  [undefined, '/'],
  ['/klassen?seite=2', '/klassen?seite=2'],
  ['/unbekannt', '/unbekannt'],
  ['/personal', '/kein-zugriff'],
  // Fremde Adressen führen nicht aus der Anwendung heraus
  ['//beispiel.invalid/pfad', '/'],
  ['https://beispiel.invalid/', '/']
])(
  'holt das CSRF-Cookie nach und leitet von %s zu %s weiter',
  async (weiter, target) => {
    const fetchMock = vi
      .fn()
      .mockRejectedValueOnce(new Error('offline'))
      .mockImplementationOnce(() => {
        document.cookie = 'XSRF-TOKEN=csrf-test'
        return new Response(null, { status: 401 })
      })
      .mockResolvedValueOnce(
        Response.json({ name: 'L. Kraft', role: 'lehrkraft' })
      )
    vi.stubGlobal('fetch', fetchMock)

    await router.push({ name: 'login', query: { weiter } })
    const wrapper = mount(LoginView, {
      global: { plugins: [router, PrimeVue] }
    })
    await wrapper.get('#login-username').setValue('lehrkraft')
    await wrapper.get('#login-password').setValue('testpasswort')
    await wrapper.get('form').trigger('submit')
    await flushPromises()

    await vi.waitFor(() =>
      expect(router.currentRoute.value.fullPath).toBe(target)
    )
    expect(fetchMock.mock.calls.map(([url]) => url)).toEqual([
      '/api/me',
      '/api/me',
      '/api/login'
    ])
    expect(fetchMock.mock.calls[2][1].headers['X-XSRF-TOKEN']).toBe('csrf-test')
  }
)
