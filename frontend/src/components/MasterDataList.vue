<script setup lang="ts" generic="T extends { id: number }">
import {
  computed,
  nextTick,
  onMounted,
  onUnmounted,
  ref,
  shallowRef,
  watch
} from 'vue'
import InputText from 'primevue/inputtext'

import { changeData, errorText, loadData } from '@/api/client'
import { searchableText, searchKey } from '@/api/students'
import PageError from '@/components/PageError.vue'
import { confirmAction } from '@/confirm'
import { showNotice } from '@/notice'

// Einträge werden unter `url` gelesen, unter `url/<id>` geändert und gelöscht
// und unter `createUrl` angelegt (ohne Angabe ebenfalls `url`)
const props = defineProps<{
  url: string
  title: string
  // Einzahl für Schaltflächen und Meldungen, z. B. „Schüler“
  entryName: string
  // Überschrift der ersten Spalte, die `label` füllt
  columnTitle: string
  label: (row: T) => string
  searchPlaceholder: string
  // Zusätzlicher Suchtext je Zeile, z. B. die Klasse
  searchText?: (row: T) => string
  columns?: {
    field: keyof T
    title: string
    format?: (row: T) => string
    // Vergleichswert für die Sortierung per Klick auf die Spaltenüberschrift
    sortValue?: (row: T) => number | string
  }[]
  // Überschrift einer Zusatzspalte, die der Slot „extra“ füllt
  extraTitle?: string
  editable: boolean
  // Getrennt von „editable“: Anlegen kann fehlende Auswahldaten brauchen
  canCreate?: boolean
  // null: Anlegen ist gerade nicht möglich, etwa ohne gewählte Klasse
  createUrl?: string | null
}>()
const emit = defineEmits<{ saved: [] }>()
const rows = shallowRef<T[]>([])
const query = ref('')
const sorting = ref<{ field: string; descending: boolean }>()
const collator = new Intl.Collator('de', { numeric: true })
const selected = shallowRef<T>()
const editing = ref(false)
const busy = ref(false)
const error = ref('')
const loaded = ref(false)
const loadingList = ref(true)
// Nur ein fehlgeschlagenes Laden lässt sich durch erneutes Laden beheben
const loadFailed = ref(false)
let loadedUrl: string | undefined
let loadVersion = 0
const list = ref<HTMLElement>()
const heading = ref<HTMLHeadingElement>()
const editor = ref<HTMLFieldSetElement>()
const createButton = ref<HTMLButtonElement>()
const retryButton = ref<HTMLButtonElement>()

const visibleRows = computed(() => {
  const words = searchKey(query.value)
    .split(/[\s,]+/)
    .filter(Boolean)
  const matches = rows.value.filter((row) => {
    const text = searchableText(
      props.label(row) + ' ' + (props.searchText?.(row) ?? '')
    )
    return words.every((word) => text.includes(word))
  })
  const active = sorting.value
  if (!active) return matches
  const column = props.columns?.find(
    (entry) => String(entry.field) === active.field
  )
  const value = (row: T) =>
    column?.sortValue ? column.sortValue(row) : props.label(row)
  const sorted = [...matches].sort((a, b) => {
    const left = value(a)
    const right = value(b)
    return typeof left === 'number' && typeof right === 'number'
      ? left - right
      : collator.compare(String(left), String(right))
  })
  return active.descending ? sorted.reverse() : sorted
})

// Erster Klick: Startrichtung, zweiter Klick: umgekehrt, dritter Klick: unsortiert
function sortBy(field: string) {
  const active = sorting.value
  if (active?.field !== field) {
    // Zahlen zuerst absteigend: die auffälligsten Werte stehen oben
    sorting.value = { field, descending: field !== 'label' }
  } else if (active.descending === (field !== 'label')) {
    sorting.value = { field, descending: !active.descending }
  } else {
    sorting.value = undefined
  }
}

function sortState(field: string) {
  const active = sorting.value
  if (active?.field !== field) return 'none'
  return active.descending ? 'descending' : 'ascending'
}

function sortIcon(field: string) {
  const state = sortState(field)
  if (state === 'none') return 'pi-sort-alt'
  return state === 'ascending' ? 'pi-sort-amount-up-alt' : 'pi-sort-amount-down'
}

function focusListAction() {
  const target = retryButton.value ?? createButton.value ?? heading.value
  target?.focus()
}

async function cancelEdit() {
  const id = selected.value?.id
  editing.value = false
  await nextTick()
  const editButton = list.value?.querySelector<HTMLButtonElement>(
    `button[data-edit-id="${id}"]`
  )
  if (editButton) editButton.focus()
  else focusListAction()
}

function isCurrentLoad(url: string, version: number) {
  return props.url === url && loadVersion === version
}

async function loadRows(restoreFocus = false) {
  const url = props.url
  const version = ++loadVersion
  const changed = url !== loadedUrl
  error.value = ''
  loadFailed.value = false
  loadingList.value = true
  try {
    const result = await loadData<T[]>(url)
    if (!isCurrentLoad(url, version)) return
    if (changed) query.value = ''
    rows.value = result
    loadedUrl = url
    loaded.value = true
  } catch {
    if (!isCurrentLoad(url, version)) return
    if (changed) {
      rows.value = []
      loaded.value = false
    }
    error.value = 'Liste konnte nicht geladen werden.'
    loadFailed.value = true
  } finally {
    if (isCurrentLoad(url, version)) {
      loadingList.value = false
      if (restoreFocus) {
        await nextTick()
        if (isCurrentLoad(url, version) && !error.value) focusListAction()
      }
    }
  }
}

watch(
  () => props.url,
  () => {
    selected.value = undefined
    editing.value = false
    void loadRows()
  },
  { immediate: true }
)

async function edit(row?: T) {
  selected.value = row
  editing.value = true
  error.value = ''
  loadFailed.value = false
  await nextTick()
  editor.value?.querySelector<HTMLInputElement>('input, select')?.focus()
}

async function save(event: Event) {
  const body = Object.fromEntries(new FormData(event.target as HTMLFormElement))
  await submit(selected.value ? 'PUT' : 'POST', body)
}

async function remove(row: T) {
  if (
    !(await confirmAction({
      title: `${props.label(row)} löschen?`,
      message: 'Der Eintrag wird dauerhaft gelöscht.',
      confirmLabel: 'Löschen',
      danger: true
    }))
  )
    return
  selected.value = row
  await submit('DELETE')
}

async function submit(method: 'POST' | 'PUT' | 'DELETE', body?: unknown) {
  if (busy.value || loadingList.value) return
  if (method === 'POST' && props.createUrl === null) return
  const source = props.url
  const version = loadVersion
  const rowId = selected.value?.id
  const url =
    method === 'POST' ? (props.createUrl ?? source) : `${source}/${rowId}`
  busy.value = true
  error.value = ''
  loadFailed.value = false
  let saved = false
  try {
    await changeData(url, method, body)
    saved = true
    if (!isCurrentLoad(source, version)) return
    emit('saved')
    editing.value = false
    showNotice(
      method === 'DELETE'
        ? `${props.entryName} gelöscht.`
        : method === 'POST'
          ? `${props.entryName} angelegt.`
          : 'Änderung gespeichert.'
    )
    if (method === 'DELETE')
      rows.value = rows.value.filter((row) => row.id !== rowId)
    try {
      const result = await loadData<T[]>(source)
      if (isCurrentLoad(source, version)) rows.value = result
    } catch {
      if (isCurrentLoad(source, version)) {
        error.value =
          'Änderung gespeichert. Die Liste konnte nicht aktualisiert werden. Lade sie erneut.'
        loadFailed.value = true
      }
    }
  } catch (failure) {
    if (isCurrentLoad(source, version)) {
      error.value = errorText(
        failure,
        'Die Änderung ist fehlgeschlagen. Prüfe die Verbindung.'
      )
    }
  } finally {
    busy.value = false
  }
  await nextTick()
  if (saved && isCurrentLoad(source, version) && !error.value) focusListAction()
}

function refreshAfterCommand() {
  if (!editing.value && !busy.value) void loadRows()
}

onMounted(() =>
  window.addEventListener('management:changed', refreshAfterCommand)
)
onUnmounted(() =>
  window.removeEventListener('management:changed', refreshAfterCommand)
)
</script>

<template>
  <section ref="list">
    <header class="list-heading">
      <h1 ref="heading" tabindex="-1">{{ title }}</h1>
      <button
        v-if="!editing && loaded && canCreate"
        ref="createButton"
        class="primary"
        :disabled="busy || loadingList"
        @click="edit()"
      >
        <i class="pi pi-plus" aria-hidden="true" />
        {{ entryName }} anlegen
      </button>
    </header>

    <PageError :message="error">
      <button
        v-if="!editing && loadFailed"
        ref="retryButton"
        :disabled="busy || loadingList"
        @click="loadRows(true)"
      >
        Erneut versuchen
      </button>
    </PageError>
    <fieldset v-if="editing" ref="editor" :disabled="busy">
      <legend>
        {{
          selected ? label(selected) + ' bearbeiten' : entryName + ' anlegen'
        }}
      </legend>
      <!-- Meldet der Browser ein Feld, gehört die alte Serverfehlermeldung nicht daneben -->
      <form @submit.prevent="save" @invalid.capture="error = ''">
        <slot name="form" :row="selected" />
        <div class="form-actions">
          <button
            class="primary"
            type="submit"
            :disabled="!selected && createUrl === null"
          >
            {{ busy ? 'Wird gespeichert …' : 'Speichern' }}
          </button>
          <button type="button" @click="cancelEdit">Abbrechen</button>
        </div>
      </form>
    </fieldset>
    <template v-else>
      <div class="toolbar">
        <slot name="filter" :saving="busy" />
        <label class="search">
          <i class="pi pi-search" aria-hidden="true" />
          <InputText
            v-model="query"
            type="search"
            :aria-label="searchPlaceholder"
            :placeholder="searchPlaceholder"
          />
        </label>
      </div>
      <p v-if="!loaded && loadingList" role="status">
        Einträge werden geladen …
      </p>
      <div v-if="loaded" class="list-results">
        <div class="list-results-content" :inert="loadingList || undefined">
          <p class="count" role="status">
            {{ visibleRows.length }}
            {{ visibleRows.length === 1 ? 'Eintrag' : 'Einträge' }}
          </p>
          <p v-if="!visibleRows.length">
            {{
              rows.length
                ? 'Keine passenden Einträge gefunden.'
                : 'Keine Einträge vorhanden.'
            }}
          </p>
          <div v-if="visibleRows.length" class="register">
            <table :aria-label="title">
              <thead>
                <tr>
                  <th scope="col" :aria-sort="sortState('label')">
                    <button type="button" class="sort" @click="sortBy('label')">
                      {{ columnTitle }}
                      <i
                        class="pi"
                        :class="sortIcon('label')"
                        aria-hidden="true"
                      />
                    </button>
                  </th>
                  <th
                    v-for="column in columns"
                    :key="String(column.field)"
                    scope="col"
                    class="number"
                    :aria-sort="
                      column.sortValue
                        ? sortState(String(column.field))
                        : undefined
                    "
                  >
                    <button
                      v-if="column.sortValue"
                      type="button"
                      class="sort"
                      @click="sortBy(String(column.field))"
                    >
                      {{ column.title }}
                      <i
                        class="pi"
                        :class="sortIcon(String(column.field))"
                        aria-hidden="true"
                      />
                    </button>
                    <template v-else>{{ column.title }}</template>
                  </th>
                  <th v-if="extraTitle" scope="col" class="actions">
                    {{ extraTitle }}
                  </th>
                  <th v-if="editable" scope="col" class="actions">Aktionen</th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="row in visibleRows" :key="row.id">
                  <th scope="row" class="entry-name">
                    <slot name="name" :row="row">{{ label(row) }}</slot>
                  </th>
                  <td
                    v-for="column in columns"
                    :key="String(column.field)"
                    class="number"
                    :data-label="column.title"
                  >
                    {{ column.format ? column.format(row) : row[column.field] }}
                  </td>
                  <td v-if="extraTitle" class="actions extra">
                    <slot name="extra" :row="row" />
                  </td>
                  <td v-if="editable" class="actions">
                    <button
                      :disabled="busy"
                      :data-edit-id="row.id"
                      :aria-label="'Bearbeiten: ' + label(row)"
                      @click="edit(row)"
                    >
                      <i class="pi pi-pencil" aria-hidden="true" />
                      <span>Bearbeiten</span>
                    </button>
                    <button
                      :disabled="busy"
                      :aria-label="'Löschen: ' + label(row)"
                      @click="remove(row)"
                    >
                      <i class="pi pi-trash" aria-hidden="true" />
                      <span>Löschen</span>
                    </button>
                  </td>
                </tr>
              </tbody>
            </table>
          </div>
        </div>
        <p v-if="loadingList" class="list-loading" role="status">
          Einträge werden geladen …
        </p>
      </div>
      <slot
        v-if="loaded && !loadingList && !loadFailed && rows.length"
        name="after-results"
      />
    </template>
  </section>
</template>

<style scoped>
section {
  max-width: 68rem;
}
.list-heading {
  min-height: 44px;
  flex-wrap: wrap;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 1rem;
  margin-bottom: 1.4rem;
}
h1 {
  margin: 0;
}
button {
  min-height: 44px;
  font: inherit;
  cursor: pointer;
  color: var(--accent);
  border: 1px solid var(--line);
  background: var(--surface);
  padding: 0.55rem 0.75rem;
  border-radius: 10px;
}
button:hover {
  background: var(--accent-soft);
}
button:disabled {
  opacity: 0.6;
  cursor: wait;
}
.primary {
  background: var(--accent);
  color: white;
  border-color: var(--accent);
  font-weight: 600;
}
.primary:hover {
  background: var(--accent-ink);
}
.primary i {
  margin-right: 0.4rem;
  font-size: 0.85em;
}
thead .sort {
  min-height: 0;
  padding: 0;
  border: 0;
  background: transparent;
  color: inherit;
  font: inherit;
  font-weight: 600;
}
thead .sort:hover {
  background: transparent;
  color: var(--accent-ink);
}
thead .sort i {
  margin-left: 0.3rem;
  font-size: 0.8em;
}
.extra :deep(a) {
  display: inline-block;
  margin-left: 0.9rem;
  color: var(--accent-ink);
  white-space: nowrap;
}
.toolbar {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 1rem;
  border-radius: var(--radius);
  padding: 1rem;
  border: 1px solid var(--line);
  background: var(--surface);
}
.search {
  min-width: 0;
  max-width: 100%;
  margin-inline-start: auto;
  display: flex;
  align-items: center;
  gap: 0.5rem;
  border: 1px solid var(--line);
  padding: 0.45rem 0.65rem;
  border-radius: 10px;
  color: var(--muted);
}
.search :deep(input) {
  border: 0;
  font: inherit;
  color: var(--ink);
  min-width: 0;
  width: 13rem;
  min-height: 32px;
  padding: 0;
  box-shadow: none;
}
.search:focus-within {
  outline: 2px solid var(--accent);
}
.search :deep(input:focus) {
  outline: none;
}
.count {
  font-size: 0.85rem;
  color: var(--muted);
  margin: 1rem 0 0.5rem;
}
tbody tr:nth-child(even) {
  background: var(--paper);
}
@media (max-width: 600px) {
  .search {
    margin-inline-start: 0;
    flex: 1 1 100%;
  }
  .search :deep(input) {
    width: 100%;
  }
}
.list-results {
  position: relative;
}
.list-loading {
  position: absolute;
  inset: 0;
  display: grid;
  place-items: center;
  margin: 0;
  background: var(--paper);
  visibility: hidden;
  animation: show-list-loading 0s 160ms forwards;
}
@keyframes show-list-loading {
  to {
    visibility: visible;
  }
}
.register {
  overflow-x: auto;
  border-radius: var(--radius);
  background: var(--surface);
  border: 1px solid var(--line);
}
table {
  border-collapse: collapse;
  width: 100%;
  font-size: 0.94rem;
}
th,
td {
  text-align: left;
  padding: 0.85rem 0.55rem;
  border-bottom: 1px solid var(--line);
  overflow-wrap: anywhere;
}
thead th {
  /* Spaltenköpfe brechen nur zwischen zwei Wörtern um */
  overflow-wrap: normal;
  background: var(--paper);
  font-size: 0.83rem;
  color: var(--muted);
}
tbody .entry-name {
  font-weight: 600;
}
.number {
  text-align: right;
  font-variant-numeric: tabular-nums;
  /* Klassenkürzel und Summen nicht mitten im Wort trennen */
  overflow-wrap: normal;
}
.actions {
  text-align: right;
  white-space: nowrap;
}
.actions button {
  border: 0;
  background: transparent;
}
.actions button:hover {
  background: var(--accent-soft);
}
.actions span {
  margin-left: 0.45rem;
}
fieldset {
  border-radius: var(--radius);
  width: 100%;
  min-width: 0;
  max-width: 38rem;
  margin: 1.4rem 0;
  border: 1px solid var(--line);
  padding: 1.25rem;
  background: var(--surface);
}
legend {
  max-width: 100%;
  overflow-wrap: anywhere;
  font-weight: 650;
}
form,
form :deep(label) {
  display: grid;
  gap: 0.4rem;
}
form {
  gap: 1rem;
  margin-bottom: 0.5rem;
}
.form-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 0.75rem;
  padding-top: 0.5rem;
}
form :deep(input),
form :deep(select) {
  width: 100%;
  min-width: 0;
  min-height: 44px;
  border-radius: 10px;
  font-size: 1rem;
}
form :deep(label) {
  min-width: 0;
}
tbody tr:last-child th,
tbody tr:last-child td {
  border-bottom: 0;
}
@media (max-width: 700px) {
  .register {
    overflow: hidden;
  }
  table,
  tbody {
    display: block;
  }
  thead {
    position: absolute;
    width: 1px;
    height: 1px;
    padding: 0;
    overflow: hidden;
    clip-path: inset(50%);
  }
  tbody tr {
    display: grid;
    padding: 1rem;
    gap: 0.7rem;
    border-bottom: 1px solid var(--line);
  }
  tbody tr:last-child {
    border-bottom: 0;
  }
  tbody .entry-name,
  tbody td {
    display: block;
    padding: 0;
    border: 0;
    text-align: left;
  }
  tbody .entry-name {
    font-size: 1.05rem;
  }
  td.number {
    display: flex;
    justify-content: space-between;
    gap: 1rem;
  }
  td.number::before {
    content: attr(data-label);
    color: var(--muted);
    font-variant-numeric: normal;
  }
  td.actions {
    display: flex;
    flex-wrap: wrap;
    gap: 0.5rem;
    padding-top: 0.25rem;
  }
  .actions button {
    background: var(--accent-soft);
    padding: 0.5rem 0.75rem;
  }
  .form-actions > button {
    flex: 1;
  }
}
</style>
