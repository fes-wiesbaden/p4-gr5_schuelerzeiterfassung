<script setup lang="ts">
import { RouterLink } from 'vue-router'
import { administrationNavItems, mainNavItems } from '@/layouts/navigation'
import { useAuthStore } from '@/stores/auth'

const auth = useAuthStore()
</script>

<template>
  <section class="dashboard">
    <h1>Dashboard</h1>
    <nav aria-label="Anwendungsbereiche">
      <template
        v-for="(items, index) in auth.isAdmin
          ? [mainNavItems, administrationNavItems]
          : [mainNavItems]"
        :key="index"
      >
        <h2 v-if="index === 1">Verwaltung</h2>
        <ul class="dashboard__links">
          <li v-for="item in items" :key="item.routeName">
            <RouterLink :to="{ name: item.routeName }">
              <i
                class="pi dashboard__icon"
                :class="item.icon"
                aria-hidden="true"
              />
              <span>{{ item.label }}</span>
              <i
                class="pi pi-arrow-right dashboard__arrow"
                aria-hidden="true"
              />
            </RouterLink>
          </li>
        </ul>
      </template>
    </nav>
  </section>
</template>

<style scoped>
.dashboard h1 {
  margin: 0 0 24px;
}

.dashboard h2 {
  margin: 32px 0 12px;
  font-size: 1.05rem;
}

.dashboard__links {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 12px;
  margin: 0;
  padding: 0;
  list-style: none;
}

.dashboard__links a {
  display: flex;
  align-items: center;
  gap: 12px;
  min-height: 76px;
  height: 100%;
  padding: 12px 16px;
  border: 1px solid var(--line);
  border-radius: var(--radius);
  background: var(--surface);
  color: var(--ink);
  font-weight: 650;
  text-decoration: none;
}

.dashboard__links a:hover {
  border-color: var(--accent);
  background: var(--accent-soft);
}

.dashboard__icon {
  display: grid;
  flex: none;
  width: 36px;
  height: 36px;
  place-items: center;
  border-radius: 8px;
  background: var(--accent-soft);
  color: var(--accent-ink);
}

.dashboard__arrow {
  margin-inline-start: auto;
  color: var(--muted);
  font-size: 0.8rem;
}

@media (max-width: 860px) {
  .dashboard__links {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}

@media (max-width: 520px) {
  .dashboard__links {
    grid-template-columns: minmax(0, 1fr);
  }
}
</style>
