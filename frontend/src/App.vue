<script setup lang="ts">
import { RouterLink, RouterView } from 'vue-router'

import ConfirmDialog from '@/components/ConfirmDialog.vue'
import { todayInBerlin } from '@/dateTime'

const year = todayInBerlin().slice(0, 4)
</script>

<template>
  <div class="site-shell">
    <RouterView />
    <footer class="site-footer">
      <span>© {{ year }}</span>
      <nav aria-label="Rechtliche Hinweise">
        <RouterLink :to="{ name: 'impressum' }">Impressum</RouterLink>
        <RouterLink :to="{ name: 'datenschutz' }">Datenschutz</RouterLink>
      </nav>
    </footer>
  </div>
  <ConfirmDialog />
</template>

<style scoped>
.site-shell {
  display: grid;
  grid-template: 1fr auto / minmax(0, 1fr);
  min-height: 100svh;
}

.site-footer {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: center;
  gap: 0 20px;
  padding: 4px 16px max(4px, env(safe-area-inset-bottom));
  border-top: 1px solid var(--line);
  background: var(--surface);
  color: var(--muted);
  font-size: 0.875rem;
}

.site-footer nav {
  display: flex;
  flex-wrap: wrap;
  justify-content: center;
  column-gap: 20px;
}

.site-footer a {
  display: inline-flex;
  align-items: center;
  min-height: 44px;
  color: var(--accent-ink);
}

@media (max-width: 480px) {
  .site-footer {
    justify-content: flex-start;
    padding-inline-end: 80px;
  }
}
</style>
