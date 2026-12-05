<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import Button from 'primevue/button'
import Checkbox from 'primevue/checkbox'

import { loadClasses, type SchoolClass } from '@/api/attendance'
import { errorText, expectOk, loadData, postJson } from '@/api/client'
import { personLabel, type Student } from '@/api/students'
import PageError from '@/components/PageError.vue'

type Mode = 'class' | 'student' | 'group'

const noExportDataMessage: Record<Mode, string> = {
  class:
    'Für die ausgewählte Klasse sind die Blockplandaten nicht mehr verfügbar.',
  student:
    'Für den ausgewählten Schüler sind die Blockplandaten nicht mehr verfügbar.',
  group:
    'Für mindestens einen Schüler der Gruppe sind die Blockplandaten nicht mehr verfügbar.'
}

const classes = ref<SchoolClass[]>([])
const students = ref<Record<number, Student[]>>({})
const mode = ref<Mode>('class')
const classId = ref<number>()
const studentId = ref<number>()
const group = ref<number[]>([])
const loading = ref(true)
const downloading = ref(false)
const rosterLoaded = ref(false)
const error = ref('')

onMounted(async () => {
  try {
    classes.value = await loadClasses()
    classId.value = classes.value[0]?.id
  } catch {
    error.value = 'Klassen konnten nicht geladen werden.'
  } finally {
    loading.value = false
  }
})

async function changeMode() {
  error.value = ''
  if (mode.value === 'class' || rosterLoaded.value) return
  loading.value = true
  try {
    const roster = await loadData<Student[]>('/api/students')
    const grouped: Record<number, Student[]> = {}
    for (const student of roster) {
      ;(grouped[student.classId] ??= []).push(student)
    }
    students.value = grouped
    rosterLoaded.value = true
  } catch {
    error.value = 'Schüler konnten nicht geladen werden.'
  } finally {
    loading.value = false
  }
}

const selection = computed<Record<number, number[]>>(() => {
  if (mode.value === 'class') {
    return classId.value === undefined ? {} : { [classId.value]: [] }
  }
  const ids = mode.value === 'student' ? [studentId.value] : group.value
  const selected = new Set(ids)
  const result: Record<number, number[]> = {}
  for (const { id } of classes.value) {
    const matches = students.value[id]?.filter((student) =>
      selected.has(student.id)
    )
    if (matches?.length) result[id] = matches.map((student) => student.id)
  }
  return result
})

async function download() {
  if (
    downloading.value ||
    loading.value ||
    !Object.keys(selection.value).length
  )
    return
  error.value = ''
  downloading.value = true
  try {
    const response = await expectOk(
      await postJson('/api/attendance/export', { classes: selection.value }),
      { NO_EXPORT_BLOCK_DATA: noExportDataMessage[mode.value] }
    )
    const url = URL.createObjectURL(await response.blob())
    const link = document.createElement('a')
    link.href = url
    link.download = 'anwesenheit.csv'
    link.click()
    window.setTimeout(() => URL.revokeObjectURL(url), 1000)
  } catch (failure) {
    error.value = errorText(
      failure,
      'CSV konnte nicht exportiert werden. Prüfe die Verbindung.'
    )
  } finally {
    downloading.value = false
  }
}
</script>

<template>
  <section>
    <h1>CSV-Export</h1>
    <p>
      Die CSV enthält die aktuellen Minutenkonten und den zugeordneten Blockplan
      jeder ausgewählten Klasse. Die Tagesanwesenheiten bis heute sind nach
      Unterrichtsblöcken gruppiert.
    </p>
    <PageError :message="error" />
    <p v-if="loading" role="status">Daten werden geladen …</p>
    <p v-else-if="!classes.length && !error">Keine Klasse verfügbar.</p>

    <form v-if="classes.length" @submit.prevent="download">
      <fieldset class="export-form" :disabled="loading || downloading">
        <legend>Was soll exportiert werden?</legend>
        <label>
          Exportumfang
          <select v-model="mode" @change="changeMode">
            <option value="class">Ganze Klasse</option>
            <option value="student">Einzelner Schüler</option>
            <option value="group">Schülergruppe</option>
          </select>
        </label>

        <label v-if="mode === 'class'">
          Klasse
          <select v-model="classId">
            <option v-for="item in classes" :key="item.id" :value="item.id">
              {{ item.classCode }}
            </option>
          </select>
        </label>

        <label v-else-if="mode === 'student' && rosterLoaded">
          Schüler
          <select v-model="studentId">
            <option :value="undefined" disabled>Schüler auswählen</option>
            <optgroup
              v-for="item in classes"
              :key="item.id"
              :label="item.classCode"
            >
              <option
                v-for="student in students[item.id]"
                :key="student.id"
                :value="student.id"
              >
                {{ personLabel(student) }}
              </option>
            </optgroup>
          </select>
        </label>

        <template v-else-if="mode === 'group' && rosterLoaded">
          <fieldset v-for="item in classes" :key="item.id" class="export-group">
            <legend>{{ item.classCode }}</legend>
            <p v-if="!students[item.id]?.length">
              Keine Schüler in dieser Klasse.
            </p>
            <label v-for="student in students[item.id]" :key="student.id">
              <Checkbox v-model="group" :value="student.id" />
              {{ personLabel(student) }}
            </label>
          </fieldset>
        </template>

        <Button
          type="submit"
          :label="downloading ? 'CSV wird erstellt …' : 'CSV herunterladen'"
          icon="pi pi-download"
          :loading="downloading"
          :disabled="!Object.keys(selection).length"
        />
      </fieldset>
    </form>
  </section>
</template>

<style scoped>
.export-form,
.export-group {
  display: grid;
  gap: 0.75rem;
}

.export-form {
  max-width: 36rem;
  justify-items: start;
  margin: 0;
  padding: 18px 22px;
  border: 1px solid var(--line);
  border-radius: var(--radius);
  background: var(--surface);
}

.export-form > legend {
  font-weight: 650;
}

.export-group {
  margin: 0;
  padding: 0;
  border: 0;
}

.export-group legend {
  margin-bottom: 0.25rem;
  color: var(--accent-ink);
  font-weight: 600;
}

.export-form select {
  display: block;
}
</style>
