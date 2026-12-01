import { createPinia, setActivePinia } from 'pinia'
import { nextTick } from 'vue'
import { afterEach, beforeEach, expect, it, vi } from 'vitest'

import { setTimetableDraftSession, timetableDraft } from '@/api/timetableImport'
import { staffSessionChangedKey, useAuthStore } from './auth'

const storageKey = 'stundenplan-entwurf'
const signal = vi.fn()
const signedIn = {
  name: 'Verwaltung',
  role: 'admin',
  draftSession: 'sitzung-a'
}
const newSession = { ...signedIn, draftSession: 'sitzung-b' }
const draft = {
  name: 'Plan',
  slots: [],
  notes: [],
  rooms: [],
  teachers: [],
  classCode: null,
  classId: null,
  classes: [],
  blockPlans: []
}

beforeEach(() => {
  setActivePinia(createPinia())
  signal.mockClear()
  vi.stubGlobal('localStorage', { setItem: signal })
})

afterEach(() => {
  setTimetableDraftSession()
})

it.each(['Abmelden', 'Sitzungsablauf'])(
  'verwirft bei %s einen offenen Stundenplan-Entwurf',
  async (action) => {
    vi.stubGlobal(
      'fetch',
      vi
        .fn()
        .mockResolvedValueOnce(Response.json(signedIn))
        .mockResolvedValueOnce(new Response(null, { status: 204 }))
    )
    const auth = useAuthStore()
    await auth.loadCurrentUser()
    timetableDraft.value = draft
    await nextTick()
    expect(sessionStorage.getItem(storageKey)).not.toBeNull()

    if (action === 'Abmelden') expect(await auth.logout()).toBe(true)
    else auth.clearSession()

    expect(timetableDraft.value).toBeUndefined()
    expect(sessionStorage.getItem(storageKey)).toBeNull()
  }
)

it.each([signedIn, newSession])(
  'stellt einen gespeicherten Entwurf nur für seine Sitzung wieder her ($draftSession)',
  async (currentUser) => {
    sessionStorage.setItem(
      storageKey,
      JSON.stringify({ session: signedIn.draftSession, draft })
    )
    vi.stubGlobal(
      'fetch',
      vi.fn().mockResolvedValue(Response.json(currentUser))
    )
    expect(timetableDraft.value).toBeUndefined()
    await useAuthStore().loadCurrentUser()

    if (currentUser.draftSession === signedIn.draftSession) {
      expect(timetableDraft.value).toEqual(draft)
      expect(sessionStorage.getItem(storageKey)).not.toBeNull()
    } else {
      expect(timetableDraft.value).toBeUndefined()
      expect(sessionStorage.getItem(storageKey)).toBeNull()
    }
  }
)

it('unterscheidet ein abgelaufenes CSRF-Token von falschen Zugangsdaten', async () => {
  vi.stubGlobal(
    'fetch',
    vi
      .fn()
      .mockResolvedValueOnce(new Response(null, { status: 401 }))
      .mockResolvedValueOnce(new Response(null, { status: 403 }))
      .mockResolvedValueOnce(
        Response.json({ code: 'LOGIN_FAILED' }, { status: 401 })
      )
  )
  const auth = useAuthStore()

  expect(await auth.login('dummy', 'dummy')).toBe(false)
  expect(auth.errorMessage).toContain('Sicherheitsprüfung')
  expect(await auth.login('dummy', 'dummy')).toBe(false)
  expect(auth.errorMessage).toContain('Benutzername oder Passwort')
})

it('verwirft bei erfolgreicher Neuanmeldung den alten Entwurf und signalisiert den Tab-Wechsel', async () => {
  vi.stubGlobal(
    'fetch',
    vi
      .fn()
      .mockResolvedValueOnce(Response.json(signedIn))
      .mockResolvedValueOnce(Response.json(newSession))
  )
  const auth = useAuthStore()
  await auth.loadCurrentUser()
  timetableDraft.value = draft
  await nextTick()
  expect(sessionStorage.getItem(storageKey)).not.toBeNull()

  expect(await auth.login('dummy', 'dummy')).toBe(true)
  expect(auth.user?.draftSession).toBe(newSession.draftSession)
  expect(timetableDraft.value).toBeUndefined()
  expect(sessionStorage.getItem(storageKey)).toBeNull()
  expect(signal).toHaveBeenCalledWith(
    staffSessionChangedKey,
    expect.any(String)
  )
})
