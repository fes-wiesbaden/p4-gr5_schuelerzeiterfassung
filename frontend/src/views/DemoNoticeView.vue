<script setup lang="ts">
import { ref, watch } from 'vue'
import { RouterLink } from 'vue-router'

const props = defineProps<{ privacy?: boolean }>()
const pageContent = ref<HTMLElement>()

watch([pageContent, () => props.privacy], ([page]) => page?.focus(), {
  flush: 'post'
})
</script>

<template>
  <main
    ref="pageContent"
    class="demo-notice"
    tabindex="-1"
    aria-labelledby="demo-notice-title"
  >
    <RouterLink :to="{ name: 'dashboard' }">Zur Anwendung</RouterLink>
    <h1 id="demo-notice-title">{{ privacy ? 'Datenschutz' : 'Impressum' }}</h1>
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

.demo-notice:focus {
  outline: none;
}

.demo-notice a {
  color: var(--accent-ink);
}

.demo-notice p {
  color: var(--muted);
}
</style>
