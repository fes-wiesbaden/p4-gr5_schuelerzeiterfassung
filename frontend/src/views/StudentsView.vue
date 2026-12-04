<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'

import { loadClasses, type SchoolClass } from '@/api/attendance'
import { loadData } from '@/api/client'
import { formatAbsenceTotals, personLabel, type Student } from '@/api/students'
import MasterDataList from '@/components/MasterDataList.vue'
import PageError from '@/components/PageError.vue'
import StudentFormFields from '@/components/StudentFormFields.vue'
import StudentRfidAssignments from '@/components/StudentRfidAssignments.vue'
import { useAuthStore } from '@/stores/auth'

const props = defineProps<{ classId?: number }>()
const auth = useAuthStore()
const route = useRoute()
const router = useRouter()
const classes = ref<SchoolClass[]>([])
const staffId = ref<number>()
const error = ref('')
const loading = ref(true)
const selection = computed({
  get: () =>
    classes.value.find(
      (entry) =>
        String(entry.id) === (props.classId?.toString() ?? route.query.klasse)
    ),
  set: (entry: SchoolClass | undefined) => {
    void router.replace({
      name: 'schueler',
      query: entry ? { klasse: entry.id } : {}
    })
  }
})
const rosterUrl = computed(() =>
  selection.value
    ? `/api/classes/${selection.value.id}/students`
    : '/api/students'
)
const managedClasses = computed(() =>
  classes.value.filter(
    (entry) => auth.isAdmin || entry.classTeacherId === staffId.value
  )
)
const canCreate = computed(() =>
  selection.value
    ? managedClasses.value.some((entry) => entry.id === selection.value?.id)
    : managedClasses.value.length > 0
)
const createClassId = ref<number>()
const createUrl = computed(() => {
  const classId = selection.value?.id ?? createClassId.value
  return managedClasses.value.some((entry) => entry.id === classId)
    ? `/api/classes/${classId}/students`
    : null
})
const classPage = computed(() => props.classId !== undefined)
const title = computed(() =>
  classPage.value && selection.value ? selection.value.classCode : 'Schüler'
)
const columns = computed(() => [
  ...(!classPage.value
    ? [
        {
          field: 'classId' as const,
          title: 'Klasse',
          format: (row: Student) => classCode(row) || '—'
        }
      ]
    : []),
  {
    field: 'unexcusedDays' as const,
    title: 'Unentschuldigt',
    format: (row: Student) =>
      formatAbsenceTotals(row.unexcusedDays, row.unexcusedHours),
    sortValue: (row: Student) =>
      absenceOrder(row.unexcusedDays, row.unexcusedPartialMinutes)
  },
  {
    field: 'excusedDays' as const,
    title: 'Entschuldigt',
    format: (row: Student) =>
      formatAbsenceTotals(row.excusedDays, row.excusedHours),
    sortValue: (row: Student) =>
      absenceOrder(row.excusedDays, row.excusedPartialMinutes)
  }
])
// Sortiert wie angezeigt: erst ganze Fehltage, dann die Minuten der Fehlstunden
function absenceOrder(days: number, partialMinutes: number) {
  return days * 1_000_000 + partialMinutes
}
function classCode(row: Student) {
  return (
    classes.value.find((entry) => entry.id === row.classId)?.classCode ?? ''
  )
}
// Lehrkräfte legen Schüler nur in Klassen an, die sie selbst leiten
const createHint = computed(() => {
  // Auf der Fehlerseite einer fremden oder unbekannten Klasse kein Hinweis
  if (auth.isAdmin || loading.value || (classPage.value && !selection.value))
    return ''
  const own = managedClasses.value.map((entry) => entry.classCode)
  if (!own.length)
    return 'Neue Schüler legt die Klassenleitung oder die Verwaltung an.'
  if (own.length === classes.value.length) return ''
  return own.length === 1
    ? `Neue Schüler kannst du in deiner eigenen Klasse anlegen (${own[0]}).`
    : `Neue Schüler kannst du in deinen eigenen Klassen anlegen (${own.join(', ')}).`
})
const profileContext = computed(() =>
  classPage.value
    ? { von: 'klasse' }
    : selection.value
      ? { klasse: selection.value.id }
      : {}
)

onMounted(async () => {
  try {
    const [available, currentStaffId] = await Promise.all([
      loadClasses(),
      loadData<number>('/api/staff-id')
    ])
    classes.value = available
    staffId.value = currentStaffId
  } catch {
    error.value = 'Klassen konnten nicht geladen werden.'
  } finally {
    loading.value = false
  }
})
</script>

<template>
  <RouterLink v-if="classPage" class="back-link" :to="{ name: 'klassen' }">
    <i class="pi pi-arrow-left" aria-hidden="true" /> Zur Klassenliste
  </RouterLink>
  <h1 v-if="loading || error || (classPage && !selection)">{{ title }}</h1>
  <PageError v-if="error" :message="error" />
  <p v-else-if="loading" role="status">Klassen werden geladen …</p>
  <PageError
    v-else-if="classPage && !selection"
    message="Klasse nicht gefunden oder kein Zugriff."
  />
  <MasterDataList
    v-else
    :url="rosterUrl"
    :editable="false"
    :can-create="canCreate"
    :create-url="createUrl"
    :title="title"
    column-title="Name"
    entry-name="Schüler"
    search-placeholder="Name oder Klasse suchen"
    :search-text="classCode"
    :columns="columns"
    :label="personLabel"
    @saved="createClassId = undefined"
  >
    <template #filter="{ saving }">
      <div v-if="!classPage" class="class-filter">
        <label for="student-list-class">Klasse</label>
        <select id="student-list-class" v-model="selection" :disabled="saving">
          <option :value="undefined">Alle Klassen</option>
          <option v-for="entry in classes" :key="entry.id" :value="entry">
            {{ entry.classCode }}
          </option>
        </select>
      </div>
    </template>
    <template #name="{ row }">
      <RouterLink
        :to="{
          name: 'schueler-detail',
          params: { studentId: row.id },
          query: profileContext
        }"
      >
        {{ personLabel(row) }}
      </RouterLink>
    </template>
    <template #form>
      <label v-if="!selection">
        Klasse
        <select v-model="createClassId" required>
          <option :value="undefined" disabled>Klasse auswählen</option>
          <option
            v-for="entry in managedClasses"
            :key="entry.id"
            :value="entry.id"
          >
            {{ entry.classCode }}
          </option>
        </select>
      </label>
      <StudentFormFields />
    </template>
    <template v-if="!classPage" #after-results>
      <details class="cards">
        <summary>RFID-Karten anzeigen</summary>
        <StudentRfidAssignments />
      </details>
    </template>
  </MasterDataList>
  <p v-if="createHint && !error" class="create-hint">{{ createHint }}</p>
</template>

<style scoped>
a:not(.back-link) {
  color: var(--accent);
}

.back-link {
  margin-bottom: 1rem;
}

.create-hint {
  margin: 0.9rem 0 0;
  color: var(--muted);
  font-size: 0.9rem;
}

.cards {
  max-width: 68rem;
  margin-top: 1.5rem;
}

.cards summary {
  width: fit-content;
  min-height: 44px;
  padding: 0.6rem 0;
  color: var(--accent-ink);
  font-weight: 600;
  cursor: pointer;
}
</style>
