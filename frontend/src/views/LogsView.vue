<script setup lang="ts">
import { reactive, shallowReactive } from 'vue'
import Column from 'primevue/column'
import DataTable, {
  type DataTablePageEvent,
  type DataTableSortEvent
} from 'primevue/datatable'
import Select from 'primevue/select'
import Tab from 'primevue/tab'
import TabList from 'primevue/tablist'
import TabPanel from 'primevue/tabpanel'
import TabPanels from 'primevue/tabpanels'
import Tabs from 'primevue/tabs'

import LogFilterForm from '@/components/LogFilterForm.vue'
import { berlinInstant, statusLabel, todayInBerlin } from '@/api/attendance'
import {
  EVENT_LABELS,
  formatDateTime,
  loadLogPage,
  type AuditEntry,
  type RawScanEntry
} from '@/api/logs'
import { toCalendarDate, toIsoDate } from '@/dateTime'
import { useAuthStore } from '@/stores/auth'

const auth = useAuthStore()
const PAGE_SIZE = 25
const today = todayInBerlin()
// Voreingestellt sind die letzten sieben Berliner Tage einschließlich heute
const firstDay = toCalendarDate(today)!
firstDay.setDate(firstDay.getDate() - 6)

const EVENT_OPTIONS = [
  { label: 'Alle', value: '' },
  ...Object.entries(EVENT_LABELS).map(([value, label]) => ({ label, value }))
]

// Wandelt einen Wert aus datetime-local (YYYY-MM-DDTHH:MM) in einen UTC-Zeitpunkt um
function utcInstant(local: string, addMinutes = 0): string {
  const [date, time] = local.split('T')
  // Manche Browser liefern HH:MM:SS, berlinInstant erwartet HH:MM
  const at = new Date(berlinInstant(date, time.slice(0, 5)))
  return new Date(at.getTime() + addMinutes * 60_000).toISOString()
}

// Filter, Sortierung und aktuelle Seite eines Reiters. Gefiltert, sortiert und
// geblättert wird im Backend, die Tabelle zeigt nur die geladene Seite.
// Blättern und Sortieren verwenden die zuletzt abgeschickten Filter, nicht
// halb ausgefüllte Eingabefelder
function logTable<T>(kind: 'raw-scans' | 'audits', defaultSort: string) {
  const input = reactive({
    from: `${toIsoDate(firstDay)}T00:00`,
    to: `${today}T23:59`,
    search: '',
    eventType: ''
  })
  let applied = { ...input }
  const state = shallowReactive({
    sortField: defaultSort,
    sortOrder: -1 as 1 | -1,
    first: 0,
    rows: [] as T[],
    total: 0,
    loading: false,
    error: '',
    // Bleibt beim Blättern stehen, bis ein gültiger Zeitraum abgeschickt wird
    rangeError: ''
  })
  // Nur die Antwort der neuesten Anfrage wird angezeigt
  let latest = 0

  async function load(): Promise<void> {
    const request = ++latest
    state.loading = true
    state.error = ''
    try {
      const page = await loadLogPage<T>(kind, {
        from: utcInstant(applied.from),
        // Bis gilt einschließlich der angegebenen Minute
        to: utcInstant(applied.to, 1),
        search: applied.search.trim(),
        eventType: applied.eventType,
        sort: state.sortField,
        direction: state.sortOrder === 1 ? 'asc' : 'desc',
        page: state.first / PAGE_SIZE,
        size: PAGE_SIZE
      })
      if (request !== latest) return
      state.total = page.total
      // Durch die automatische Löschung kann die angeforderte Seite entfallen.
      if (state.first > 0 && state.first >= page.total) {
        state.first =
          Math.max(0, Math.ceil(page.total / PAGE_SIZE) - 1) * PAGE_SIZE
        if (page.total > 0) return await load()
      }
      state.rows = page.items
    } catch {
      if (request === latest) {
        state.error = 'Einträge konnten nicht geladen werden.'
      }
    } finally {
      if (request === latest) state.loading = false
    }
  }

  function filter() {
    if (
      !input.from ||
      !input.to ||
      input.from.slice(0, 16) > input.to.slice(0, 16)
    ) {
      state.rangeError = 'Bitte einen gültigen Zeitraum wählen.'
      return
    }
    state.rangeError = ''
    applied = { ...input }
    state.first = 0
    load()
  }

  function onPage(event: DataTablePageEvent) {
    if (event.first === state.first || event.first >= state.total) return
    state.first = event.first
    state.rows = []
    load()
  }

  function onSort(event: DataTableSortEvent) {
    state.sortField = String(event.sortField ?? defaultSort)
    state.sortOrder = event.sortOrder === 1 ? 1 : -1
    state.first = 0
    load()
  }

  return { input, state, load, filter, onPage, onSort }
}

const scans = logTable<RawScanEntry>('raw-scans', 'scannedAt')
const audits = logTable<AuditEntry>('audits', 'occurredAt')
scans.load()

// Die Audit-Logs werden erst beim ersten Öffnen ihres Reiters geladen
let auditsOpened = false
function openTab(value: string | number) {
  if (value === 'audits' && !auditsOpened) {
    auditsOpened = true
    audits.load()
  }
}

// Zeitraum- und Ladefehler können gleichzeitig vorliegen
function messages(state: { rangeError: string; error: string }): string {
  return [state.rangeError, state.error].filter(Boolean).join(' ')
}

function statusText(status: string | null): string {
  return status ? statusLabel(status) : '–'
}

function minutes(entry: AuditEntry): string {
  const parts = []
  if (entry.unexcusedMinutesDelta) {
    parts.push(`unentschuldigt ${signed(entry.unexcusedMinutesDelta)}`)
  }
  if (entry.excusedMinutesDelta) {
    parts.push(`entschuldigt ${signed(entry.excusedMinutesDelta)}`)
  }
  return parts.join(', ') || '–'
}

function signed(value: number): string {
  return value > 0 ? `+${value}` : String(value)
}
</script>

<template>
  <section class="logs">
    <h1>Logs</h1>

    <Tabs class="logs__tabs" value="raw-scans" @update:value="openTab">
      <TabList>
        <Tab value="raw-scans">RawScans</Tab>
        <Tab v-if="auth.isAdmin" value="audits">Audit-Logs</Tab>
      </TabList>
      <TabPanels class="logs__panels">
        <TabPanel value="raw-scans">
          <article class="logs__card">
            <LogFilterForm
              v-model:from="scans.input.from"
              v-model:to="scans.input.to"
              v-model:search="scans.input.search"
              placeholder="Schüler oder Klasse"
              @submit="scans.filter"
            />
            <p
              v-if="scans.state.rangeError || scans.state.error"
              class="logs__error"
              role="alert"
            >
              {{ messages(scans.state) }}
            </p>
            <DataTable
              :value="scans.state.rows"
              data-key="scanId"
              lazy
              paginator
              :always-show-paginator="false"
              :rows="PAGE_SIZE"
              :first="scans.state.first"
              :total-records="scans.state.total"
              :loading="scans.state.loading"
              :sort-field="scans.state.sortField"
              :sort-order="scans.state.sortOrder"
              @page="scans.onPage"
              @sort="scans.onSort"
            >
              <template #empty>Keine Scans im gewählten Zeitraum.</template>
              <Column field="scannedAt" header="Zeitpunkt" sortable>
                <template #body="{ data }">
                  {{ formatDateTime(data.scannedAt) }}
                </template>
              </Column>
              <Column
                field="student"
                header="Schüler (aktuelle Karte)"
                sortable
              >
                <template #body="{ data }">
                  {{ data.student ?? 'Unbekannte Karte' }}
                </template>
              </Column>
              <Column field="classCode" header="Klasse" sortable>
                <template #body="{ data }">
                  {{ data.classCode ?? '–' }}
                </template>
              </Column>
            </DataTable>
          </article>
        </TabPanel>

        <TabPanel v-if="auth.isAdmin" value="audits">
          <article class="logs__card">
            <LogFilterForm
              v-model:from="audits.input.from"
              v-model:to="audits.input.to"
              v-model:search="audits.input.search"
              placeholder="Schüler, Klasse, Lehrkraft, Benutzername oder Raum"
              @submit="audits.filter"
            >
              <label for="log-event">
                <span>Ereignis</span>
                <Select
                  v-model="audits.input.eventType"
                  input-id="log-event"
                  :options="EVENT_OPTIONS"
                  option-label="label"
                  option-value="value"
                />
              </label>
            </LogFilterForm>
            <p
              v-if="audits.state.rangeError || audits.state.error"
              class="logs__error"
              role="alert"
            >
              {{ messages(audits.state) }}
            </p>
            <DataTable
              :value="audits.state.rows"
              data-key="id"
              lazy
              paginator
              :always-show-paginator="false"
              :rows="PAGE_SIZE"
              :first="audits.state.first"
              :total-records="audits.state.total"
              :loading="audits.state.loading"
              :sort-field="audits.state.sortField"
              :sort-order="audits.state.sortOrder"
              @page="audits.onPage"
              @sort="audits.onSort"
            >
              <template #empty>Keine Einträge im gewählten Zeitraum.</template>
              <Column field="occurredAt" header="Zeitpunkt" sortable>
                <template #body="{ data }">
                  {{ formatDateTime(data.occurredAt) }}
                </template>
              </Column>
              <Column field="eventType" header="Ereignis" sortable>
                <template #body="{ data }">
                  {{ EVENT_LABELS[data.eventType as AuditEntry['eventType']] }}
                </template>
              </Column>
              <Column field="actor" header="Ausgelöst von" sortable />
              <Column
                field="student"
                header="Schüler (aktuelle Klasse)"
                sortable
              >
                <template #body="{ data }">
                  {{ data.student }} ({{ data.classCode }})
                </template>
              </Column>
              <Column header="Status">
                <template #body="{ data }">
                  {{ statusText(data.oldStatus) }} →
                  {{ statusText(data.newStatus) }}
                </template>
              </Column>
              <Column header="Minuten">
                <template #body="{ data }">{{ minutes(data) }}</template>
              </Column>
            </DataTable>
          </article>
        </TabPanel>
      </TabPanels>
    </Tabs>
  </section>
</template>

<style scoped>
.logs {
  display: flex;
  flex-direction: column;
  gap: 20px;
}

.logs h1 {
  margin: 0;
}

.logs__tabs {
  display: grid;
  gap: 16px;
  min-width: 0;
  --p-tabs-tablist-background: transparent;
  --p-tabs-tablist-border-color: var(--line);
  --p-tabs-tab-padding: 0.75rem clamp(0.375rem, 2vw, 1.25rem);
}

.logs__tabs :deep(.p-tab) {
  min-height: 44px;
}

.logs__panels {
  min-width: 0;
  --p-tabs-tabpanel-background: transparent;
  --p-tabs-tabpanel-padding: 0;
}

.logs__card {
  display: flex;
  flex-direction: column;
  gap: 16px;
  padding: 20px;
  min-width: 0;
  background: var(--surface);
  border: 1px solid var(--line);
  border-radius: var(--radius);
}

.logs__error {
  margin: 0;
  color: var(--danger);
}
</style>
