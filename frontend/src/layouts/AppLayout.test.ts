import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { createPinia, setActivePinia } from 'pinia'
import PrimeVue from 'primevue/config'

import AppLayout from './AppLayout.vue'
import router from '@/router'
import { useAuthStore } from '@/stores/auth'

describe('AppLayout Navigation', () => {
  beforeEach(async () => {
    setActivePinia(createPinia())

    // Simuliert eine bereits geprüfte Anmeldung, damit der Test die Navigation
    // ohne Backend-Anfrage oder Weiterleitung zur Anmeldeseite aufbauen kann
    const auth = useAuthStore()
    auth.user = { name: 'A. Muster', role: 'admin' }
    auth.sessionChecked = true

    await router.push('/')
    await router.isReady()
  })

  it.each([
    ['admin', true],
    ['lehrkraft', false]
  ] as const)(
    'zeigt %s auf Fachseiten die Hauptnavigation passend zur Rolle',
    async (role, administration) => {
      useAuthStore().user = { name: 'Test', role }
      await router.push('/live-anwesenheit')
      const wrapper = mount(AppLayout, {
        global: { plugins: [router, PrimeVue], stubs: ['RouterView'] }
      })

      expect(wrapper.text()).toContain('Live-Anwesenheit')
      expect(wrapper.get('a[href="/schueler"]').text()).toBe('Schüler')
      expect(wrapper.find('.app-nav__section-label').exists()).toBe(
        administration
      )
      expect(wrapper.find('a[href="/personal"]').exists()).toBe(administration)
      expect(wrapper.get('a[href="/auswertungen"]').text()).toBe('CSV-Export')
      expect(wrapper.get('a[href="/logs"]').text()).toBe('Logs')
    }
  )

  it.each([
    ['admin', true],
    ['lehrkraft', false]
  ] as const)(
    'zeigt %s am Hauptpfad das Dashboard ohne Seitenleiste',
    (role, administration) => {
      useAuthStore().user = { name: 'Test', role }
      const wrapper = mount(AppLayout, {
        global: { plugins: [router, PrimeVue], stubs: ['AttendanceAssistant'] }
      })

      expect(wrapper.get('h1').text()).toBe('Dashboard')
      expect(wrapper.find('#app-sidebar').exists()).toBe(false)
      expect(wrapper.find('[aria-controls="app-sidebar"]').exists()).toBe(false)
      const links = wrapper.get('nav[aria-label="Anwendungsbereiche"]')
      expect(links.get('a[href="/live-anwesenheit"]').text()).toBe(
        'Live-Anwesenheit'
      )
      expect(links.get('a[href="/klassen"]').text()).toBe('Klassen')
      expect(links.get('a[href="/schueler"]').text()).toBe('Schüler')
      expect(links.find('a[href="/raeume"]').exists()).toBe(administration)
      expect(links.find('a[href="/personal"]').exists()).toBe(administration)
    }
  )

  it('markiert auf einer Unterseite den zugehörigen Bereich', async () => {
    await router.push('/schueler/5')
    const wrapper = mount(AppLayout, {
      global: { plugins: [router, PrimeVue], stubs: ['RouterView'] }
    })

    const link = wrapper.get('a[href="/schueler"]')
    expect(link.attributes('aria-current')).toBe('location')
    expect(link.classes()).toContain('app-nav__link--active')
    expect(
      wrapper.get('a[href="/live-anwesenheit"]').attributes('aria-current')
    ).toBeUndefined()
  })

  it('leitet Lehrkräfte von Verwaltungsseiten auf „Kein Zugriff“ um', async () => {
    const teacher = { name: 'Test', role: 'lehrkraft' as const }
    useAuthStore().user = teacher
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(Response.json(teacher)))
    await router.push('/planung/entwurf')
    expect(router.currentRoute.value.name).toBe('kein-zugriff')
  })

  it.each([403, 500, 'offline'])(
    'zeigt einen Logout-Fehler (%s) und erlaubt einen neuen Versuch',
    async (status) => {
      const fetchMock = vi.fn()
      if (status === 'offline') {
        fetchMock.mockRejectedValueOnce(new Error('offline'))
      } else {
        fetchMock.mockResolvedValueOnce(
          new Response(null, { status: status as number })
        )
      }
      fetchMock.mockResolvedValueOnce(new Response(null, { status: 204 }))
      fetchMock.mockResolvedValueOnce(new Response(null, { status: 401 }))
      vi.stubGlobal('fetch', fetchMock)
      // Die Seiteninhalte laden eigene Daten und würden die vorbereiteten
      // Logout-Antworten verbrauchen
      const wrapper = mount(AppLayout, {
        global: { plugins: [router, PrimeVue], stubs: { RouterView: true } }
      })
      const logout = wrapper
        .findAll('button')
        .find((button) => button.text() === 'Abmelden')!

      await logout.trigger('click')
      await flushPromises()

      expect(wrapper.get('[role="alert"]').text()).toContain('Abmeldung')
      expect(useAuthStore().isLoggedIn).toBe(true)
      expect(useAuthStore().busy).toBe(false)
      expect(useAuthStore().sessionChecked).toBe(true)
      expect(router.currentRoute.value.name).not.toBe('login')
      await logout.trigger('click')
      await flushPromises()
      expect(useAuthStore().isLoggedIn).toBe(false)
      expect(router.currentRoute.value.name).toBe('login')
      expect(fetchMock.mock.calls.map(([url]) => url)).toEqual([
        '/api/logout',
        '/api/logout',
        '/api/me'
      ])
    }
  )
})
