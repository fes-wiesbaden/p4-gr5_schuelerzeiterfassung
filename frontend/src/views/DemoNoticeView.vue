<script setup lang="ts">
import { RouterLink } from 'vue-router'

defineProps<{ privacy?: boolean }>()
</script>

<template>
  <main class="demo-notice">
    <RouterLink :to="{ name: 'dashboard' }">Zur Anwendung</RouterLink>
    <h1>{{ privacy ? 'Datenschutz' : 'Impressum' }}</h1>
    <p v-if="privacy">
      Diese lokale Projektdemo verwendet Testdaten. Bitte gib keine echten
      Schülerdaten oder Kartenkennungen ein. Für die Anmeldung wird ein
      Sitzungscookie verwendet.
    </p>
    <p v-else>Die Anwesenheitserfassung ist eine lokale Projektdemo.</p>
  </main>
</template>

<style scoped>
.demo-notice {
  width: min(100%, 42rem);
  margin-inline: auto;
  padding: clamp(24px, 6vw, 64px) 20px;
  line-height: 1.6;
}

.demo-notice a {
  color: var(--accent-ink);
}

.demo-notice p {
  color: var(--muted);
}
</style>
