<script setup lang="ts">
import { computed, nextTick, provide, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import Button from 'primevue/button'

import AttendanceAssistant from '@/components/AttendanceAssistant.vue'
import PageError, { pageErrorTarget } from '@/components/PageError.vue'
import { clearNotice, notice } from '@/notice'
import { useAuthStore } from '@/stores/auth'
import { administrationNavItems, mainNavItems } from './navigation'

const auth = useAuthStore()
const router = useRouter()
const route = useRoute()
const showSidebar = computed(() => route.name !== 'dashboard')

const sidebarOpen = ref(false)
const menuButton = ref<HTMLButtonElement>()
const pageContent = ref<HTMLElement>()
const pageErrors = ref<HTMLElement>()
provide(pageErrorTarget, pageErrors)

const roleLabel = computed(() => {
  switch (auth.user?.role) {
    case 'admin':
      return 'Verwaltung'
    case 'lehrkraft':
      return 'Lehrkraft'
    default:
      return ''
  }
})

watch(
  () => route.path,
  async () => {
    // Eine Erfolgsmeldung gehört zur Seite, auf der sie entstand
    clearNotice()
    sidebarOpen.value = false
    await nextTick()
    if (!pageErrors.value?.contains(document.activeElement)) {
      pageContent.value?.focus()
    }
  }
)

// Markiert den Navigationspunkt der aktuellen Seite. Unterseiten wie ein
// Schülerprofil markieren ihren Bereich als „location“
function currentSection(routeName: string) {
  if (route.name === routeName) return 'page'
  if (routeName === 'schueler' && route.name === 'schueler-detail')
    return 'location'
  if (routeName === 'klassen' && route.name === 'klasse-schueler')
    return 'location'
}

function revealFocus(event: FocusEvent) {
  const target = event.target
  if (!(target instanceof HTMLElement) || !target.matches(':focus-visible'))
    return
  const launcher = document.getElementById('klassenlotse-oeffnen')
  if (!launcher) return
  const focus = target.getBoundingClientRect()
  const bubble = launcher.getBoundingClientRect()
  if (
    focus.left < bubble.right &&
    focus.right > bubble.left &&
    focus.top < bubble.bottom &&
    focus.bottom > bubble.top
  ) {
    target.scrollIntoView({ block: 'center', inline: 'nearest' })
  }
}

async function handleLogout() {
  if (await auth.logout()) {
    await router.replace({ name: 'login' })
  }
}

function handleSidebarKeydown(event: KeyboardEvent) {
  if (event.key === 'Escape') {
    sidebarOpen.value = false
    menuButton.value?.focus()
  }
}
</script>

<template>
  <div class="app-shell">
    <a
      class="app-skip-link"
      href="#app-main"
      @click.prevent="pageContent?.focus()"
    >
      Zum Hauptinhalt
    </a>
    <header class="app-header">
      <div class="app-header__start">
        <button
          v-if="showSidebar"
          ref="menuButton"
          type="button"
          class="app-header__menu-toggle"
          :aria-label="
            sidebarOpen ? 'Navigation schließen' : 'Navigation öffnen'
          "
          :aria-expanded="sidebarOpen"
          aria-controls="app-sidebar"
          @click="sidebarOpen = !sidebarOpen"
        >
          <i class="pi pi-bars" aria-hidden="true" />
        </button>
        <RouterLink class="app-header__title" :to="{ name: 'dashboard' }">
          <i class="brand-mark pi pi-id-card" aria-hidden="true" />
          <span>Anwesenheitserfassung</span>
        </RouterLink>
      </div>
      <div class="app-header__user">
        <span class="app-header__user-info">
          {{ auth.user?.name }}
          <span class="app-header__user-role">· {{ roleLabel }}</span>
        </span>
        <Button
          label="Abmelden"
          size="small"
          outlined
          :loading="auth.busy"
          @click="handleLogout"
        />
      </div>
    </header>

    <div class="app-body" :class="{ 'app-body--dashboard': !showSidebar }">
      <aside
        v-if="showSidebar"
        id="app-sidebar"
        class="app-sidebar"
        :class="{ 'app-sidebar--open': sidebarOpen }"
        @keydown="handleSidebarKeydown"
      >
        <nav aria-label="Hauptnavigation">
          <template
            v-for="(items, index) in auth.isAdmin
              ? [mainNavItems, administrationNavItems]
              : [mainNavItems]"
            :key="index"
          >
            <p v-if="index === 1" class="app-nav__section-label">Verwaltung</p>
            <ul class="app-nav">
              <li v-for="item in items" :key="item.routeName">
                <RouterLink
                  :to="{ name: item.routeName }"
                  class="app-nav__link"
                  :class="{
                    'app-nav__link--active': currentSection(item.routeName)
                  }"
                  :aria-current="currentSection(item.routeName)"
                >
                  <i class="pi" :class="item.icon" aria-hidden="true" />
                  <span>{{ item.label }}</span>
                </RouterLink>
              </li>
            </ul>
          </template>
        </nav>
      </aside>

      <main
        id="app-main"
        ref="pageContent"
        class="app-content"
        tabindex="-1"
        @focusin="revealFocus"
      >
        <div class="app-content__inner">
          <div ref="pageErrors" class="app-content__errors" />
          <PageError :message="auth.errorMessage" />
          <p v-if="notice" class="app-notice" role="status">
            <i class="pi pi-check-circle" aria-hidden="true" />
            <span>{{ notice }}</span>
            <button
              type="button"
              aria-label="Meldung schließen"
              @click="clearNotice"
            >
              <i class="pi pi-times" aria-hidden="true" />
            </button>
          </p>
          <RouterView />
        </div>
      </main>
    </div>
    <AttendanceAssistant />
  </div>
</template>

<style scoped>
/* Überlagert den Seiteninhalt, damit die Meldung nichts verschiebt */
.app-notice {
  position: fixed;
  z-index: 20;
  top: 16px;
  left: 50%;
  display: flex;
  align-items: center;
  gap: 10px;
  width: max-content;
  max-width: calc(100vw - 32px);
  margin: 0;
  transform: translateX(-50%);
  padding: 10px 12px 10px 14px;
  border: 1px solid var(--success-line);
  border-radius: 10px;
  background: var(--success-soft);
  color: var(--success);
  font-weight: 600;
  box-shadow: 0 6px 18px rgb(38 29 52 / 0.08);
}

.app-notice button {
  display: grid;
  place-items: center;
  width: 32px;
  height: 32px;
  border: 0;
  border-radius: 8px;
  background: transparent;
  color: inherit;
  cursor: pointer;
}

.app-notice button:hover {
  background: #cfeeda;
}

.app-shell {
  display: grid;
  grid-template-rows: auto 1fr;
}

.app-skip-link {
  position: fixed;
  z-index: 20;
  inset-block-start: 10px;
  inset-inline-start: 12px;
  min-height: 44px;
  padding: 11px 16px;
  border-radius: 8px;
  background: var(--surface);
  color: var(--accent-ink);
  font-weight: 650;
}

.app-skip-link:not(:focus) {
  clip-path: inset(50%);
}

.app-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  min-height: 66px;
  padding: 10px clamp(16px, 3vw, 32px);
  background: var(--surface);
  border-bottom: 1px solid var(--line);
}

.app-header__start,
.app-header__user {
  display: flex;
  align-items: center;
  gap: 14px;
  min-width: 0;
}

.app-header__menu-toggle {
  display: none;
  flex: none;
  align-items: center;
  justify-content: center;
  width: 44px;
  height: 44px;
  border: 1px solid var(--control-border);
  border-radius: 10px;
  background: var(--surface);
  color: var(--ink);
  cursor: pointer;
}

.app-header__title {
  display: inline-flex;
  align-items: center;
  gap: 10px;
  color: var(--ink);
  font-weight: 650;
  text-decoration: none;
  overflow-wrap: anywhere;
}

.app-header__user-info {
  color: var(--ink);
  font-size: 0.875rem;
  overflow-wrap: anywhere;
}

.app-header__user-role {
  color: var(--muted);
}

.app-header__user :deep(button) {
  flex: none;
  min-height: 40px;
}

.app-body {
  display: grid;
  grid-template-columns: 228px minmax(0, 1fr);
  min-height: 0;
}

.app-body--dashboard {
  grid-template-columns: minmax(0, 1fr);
}

.app-sidebar {
  padding: 24px 12px;
  border-inline-end: 1px solid var(--line);
  background: var(--surface);
}

.app-nav {
  display: grid;
  gap: 4px;
  margin: 0;
  padding: 0;
  list-style: none;
}

.app-nav__link {
  display: flex;
  align-items: center;
  gap: 9px;
  min-height: 44px;
  padding: 10px 12px;
  border-radius: 10px;
  color: var(--muted);
  text-decoration: none;
  font-size: 0.875rem;
}

.app-nav__link:hover {
  background: var(--paper);
  color: var(--ink);
}

.app-nav__link:focus-visible,
.app-header__menu-toggle:focus-visible {
  outline-offset: -2px;
}

.app-nav__link--active,
.app-nav__link--active:hover {
  background: var(--accent-soft);
  color: var(--accent-ink);
  font-weight: 650;
}

.app-nav__section-label {
  margin: 24px 12px 7px;
  color: var(--muted);
  font-size: 0.75rem;
  font-weight: 650;
}

/* Der Hauptbereich erhält den Fokus nach einem Seitenwechsel nur, damit
   Screenreader dort weiterlesen; ein Rahmen um die ganze Seite hilft nicht */
.app-content:focus {
  outline: none;
}

.app-content {
  min-width: 0;
  padding: clamp(24px, 5vw, 66px) clamp(16px, 4vw, 56px);
  padding-bottom: max(5rem, env(safe-area-inset-bottom));
}

.app-content__inner {
  max-width: 1160px;
  margin-inline: auto;
}

.app-content__errors:not(:empty) {
  display: grid;
  gap: 8px;
  margin-block-end: 16px;
}

@media (max-width: 960px) {
  .app-header__menu-toggle {
    display: inline-flex;
  }

  .app-body {
    grid-template-columns: minmax(0, 1fr);
    align-content: start;
  }

  .app-sidebar {
    display: none;
    border-inline-end: 0;
    border-bottom: 1px solid var(--line);
    padding: 12px 16px;
  }

  .app-sidebar--open {
    display: block;
  }

  .app-nav {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}

@media (max-width: 600px) {
  .app-header {
    flex-wrap: wrap;
    gap: 9px;
  }

  .app-header__start,
  .app-header__user {
    width: 100%;
  }

  .app-header__user {
    justify-content: space-between;
  }
}

@media (max-width: 380px) {
  .app-nav {
    grid-template-columns: minmax(0, 1fr);
  }
}
</style>
