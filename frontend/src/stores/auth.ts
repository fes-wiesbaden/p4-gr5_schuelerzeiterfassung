import { computed, ref } from 'vue'
import { defineStore } from 'pinia'

import { getJson, postJson } from '@/api/client'
import { setTimetableDraftSession } from '@/api/timetableImport'

export type Role = 'admin' | 'lehrkraft'

export interface AuthUser {
  name: string
  role: Role
  draftSession?: string
}

export const staffSessionChangedKey = 'attendance-staff-session-changed'

function announceSessionChange() {
  try {
    window.localStorage.setItem(staffSessionChangedKey, crypto.randomUUID())
  } catch {
    // Die sitzungsgebundene Wiederherstellung funktioniert auch ohne Tab-Signal.
  }
}

// Abgelehnte Anmeldungen erhalten denselben Text, damit kein Rückschluss auf
// vorhandene Benutzernamen möglich ist. Verbindungsfehler haben einen eigenen Hinweis
const LOGIN_FAILED =
  'Benutzername oder Passwort stimmen nicht. Bitte prüfe beide Eingaben.'
// HTTP 403 heißt: Das CSRF-Token fehlte. Die Antwort setzt ein neues Token,
// deshalb gelingt der nächste Versuch. Die Zugangsdaten wurden nicht geprüft
const LOGIN_TOKEN_EXPIRED =
  'Die Sicherheitsprüfung der Anmeldung ist abgelaufen. Bitte melde dich erneut an.'
const SERVER_UNREACHABLE =
  'Server nicht erreichbar. Bitte später erneut versuchen.'

export const useAuthStore = defineStore('auth', () => {
  const user = ref<AuthUser | null>(null)
  const errorMessage = ref('')
  const busy = ref(false)

  // false bedeutet: Der Anmeldestatus muss vor dem nächsten Seitenwechsel geladen werden
  const sessionChecked = ref(false)

  const isLoggedIn = computed(() => user.value !== null)
  const isAdmin = computed(() => user.value?.role === 'admin')

  async function login(username: string, password: string): Promise<boolean> {
    busy.value = true
    errorMessage.value = ''

    try {
      if (!sessionChecked.value) {
        await loadCurrentUser()
        if (!sessionChecked.value) {
          errorMessage.value = SERVER_UNREACHABLE
          return false
        }
      }
      const response = await postJson('/api/login', { username, password })

      if (!response.ok) {
        errorMessage.value =
          response.status === 403 ? LOGIN_TOKEN_EXPIRED : LOGIN_FAILED
        return false
      }

      const authenticatedUser = (await response.json()) as AuthUser
      clearSession()
      setUser(authenticatedUser)
      announceSessionChange()
      return true
    } catch {
      errorMessage.value = SERVER_UNREACHABLE
      return false
    } finally {
      busy.value = false
    }
  }

  function setUser(authenticatedUser: AuthUser | null) {
    setTimetableDraftSession(
      authenticatedUser?.role === 'admin'
        ? authenticatedUser.draftSession
        : undefined
    )
    user.value = authenticatedUser
  }

  function clearSession() {
    setUser(null)
    sessionChecked.value = true
    errorMessage.value = ''
  }

  async function logout(): Promise<boolean> {
    busy.value = true
    errorMessage.value = ''
    try {
      const response = await postJson('/api/logout', {})
      if (!response.ok && response.status !== 401) {
        errorMessage.value = 'Abmeldung fehlgeschlagen. Bitte erneut versuchen.'
        return false
      }
      clearSession()
      // Nach der Abmeldung muss /api/me erneut aufgerufen werden, damit vor
      // der nächsten Anmeldung wieder ein CSRF-Token-Cookie vorhanden ist
      sessionChecked.value = false
      announceSessionChange()
      return true
    } catch {
      errorMessage.value =
        'Abmeldung nicht bestätigt: Server nicht erreichbar. Bitte erneut versuchen.'
      return false
    } finally {
      busy.value = false
    }
  }

  // Lädt Anzeigenamen und Rolle aus einer noch gültigen Cookiesitzung.
  // So wird der nach einem Neuladen leere Store wieder mit dem Backend abgeglichen
  async function loadCurrentUser(signal?: AbortSignal) {
    try {
      const response = await getJson('/api/me', signal)
      const currentUser = response.ok
        ? ((await response.json()) as AuthUser)
        : null
      if (signal?.aborted) return
      setUser(currentUser)
      sessionChecked.value = response.ok || response.status === 401
    } catch {
      if (signal?.aborted) return
      // Ohne Verbindung bleibt ein gespeicherter Stundenplan-Entwurf erhalten;
      // setUser(null) würde ihn verwerfen
      user.value = null
      sessionChecked.value = false
    }
  }

  return {
    user,
    errorMessage,
    busy,
    sessionChecked,
    isLoggedIn,
    isAdmin,
    clearSession,
    login,
    logout,
    loadCurrentUser
  }
})
