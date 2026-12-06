<script setup lang="ts">
import {
  computed,
  nextTick,
  onMounted,
  onUnmounted,
  reactive,
  ref,
  watch
} from 'vue'
import { useRoute } from 'vue-router'
import Button from 'primevue/button'
import InputText from 'primevue/inputtext'
import Tab from 'primevue/tab'
import TabList from 'primevue/tablist'
import TabPanel from 'primevue/tabpanel'
import TabPanels from 'primevue/tabpanels'
import Tabs from 'primevue/tabs'

import { errorText } from '@/api/client'
import {
  WEEKDAYS,
  accountsResetText,
  addBlock,
  addSlot,
  assignBlock,
  changeBlockPlan,
  correctBlockPlan,
  createBlockPlan,
  createTimetable,
  deleteSlot,
  loadOverview,
  resetAccounts,
  updateSlot,
  type PlanningOverview,
  type Slot,
  type Weekday
} from '@/api/planning'
import BlockPlanHeatmap from '@/components/BlockPlanHeatmap.vue'
import ClassTimetableWeek from '@/components/ClassTimetableWeek.vue'
import GermanDateInput from '@/components/GermanDateInput.vue'
import GermanTimeInput from '@/components/GermanTimeInput.vue'
import PageError from '@/components/PageError.vue'
import TimetableGrid from '@/components/TimetableGrid.vue'
import { confirmAction } from '@/confirm'
import { formatDate, formatTime, todayInBerlin } from '@/dateTime'
import { showNotice } from '@/notice'
import { useAuthStore } from '@/stores/auth'

const auth = useAuthStore()
const route = useRoute()
const activeTab = ref('stundenplan')

const overview = ref<PlanningOverview | null>(null)
const loadError = ref('')
const actionError = ref('')
const errorMessage = computed(() => loadError.value || actionError.value)
const errorRevision = ref(0)
const busy = ref(false)
let overviewRequest: AbortController | undefined

const selectedTimetableId = ref<number | null>(null)
const selectedBlockPlanId = ref<number | null>(null)
const selectedClassId = ref<number | null>(null)
const editingSlotId = ref<number | null>(null)
const slotWeekday = ref<HTMLSelectElement | null>(null)

const timetableForm = reactive({ name: '' })
const slotForm = reactive({
  weekday: 'MONTAG' as Weekday,
  startsAt: '',
  endsAt: '',
  roomId: null as number | null,
  subject: '',
  teacherId: null as number | null
})
const blockPlanForm = reactive({ name: '', startsOn: '', endsOn: '' })
const blockForm = reactive({ startsOn: '', endsOn: '' })
const assignmentForm = reactive({ blockId: null as number | null })
const planChangeForm = reactive({ nextBlockPlanId: null as number | null })
const correctionPlanId = ref<number | null>(null)

const selectedTimetable = computed(() =>
  overview.value?.timetables.find((t) => t.id === selectedTimetableId.value)
)
const templateDays = computed(() =>
  WEEKDAYS.map((day) => ({
    lessons: (selectedTimetable.value?.slots ?? [])
      .filter((slot) => slot.weekday === day.value)
      .map((slot) => ({ ...slot, slot }))
  }))
)
const selectedBlockPlan = computed(() =>
  overview.value?.blockPlans.find((p) => p.id === selectedBlockPlanId.value)
)
const selectedClass = computed(() =>
  overview.value?.classes.find((c) => c.id === selectedClassId.value)
)
const classPlan = computed(() =>
  overview.value?.blockPlans.find(
    (p) => p.id === selectedClass.value?.blockPlanId
  )
)
const classTimetable = computed(() =>
  overview.value?.timetables.find(
    (t) => t.id === selectedClass.value?.timetableId
  )
)
// Nur Blöcke des aktuellen Blockplans, denen die Klasse noch nicht zugeordnet ist
const blockOptions = computed(() => {
  const schoolClass = selectedClass.value
  const planning = overview.value
  if (!schoolClass || !planning || !classPlan.value) return []

  const otherClassPlans = new Map(
    planning.classes
      .filter(
        (other) =>
          other.id !== schoolClass.id &&
          other.timetableId === schoolClass.timetableId
      )
      .map((other) => [other.id, other.blockPlanId])
  )
  const occupiedBlocks = planning.blockPlans.flatMap((plan) =>
    plan.blocks.filter((block) =>
      block.classIds.some((id) => otherClassPlans.get(id) === plan.id)
    )
  )

  return classPlan.value.blocks
    .filter((block) => !block.classIds.includes(schoolClass.id))
    .map((block) => ({
      ...block,
      timetableConflict: occupiedBlocks.some(
        (other) =>
          other.startsOn <= block.endsOn && other.endsOn >= block.startsOn
      )
    }))
})
const selectedBlock = computed(() =>
  blockOptions.value.find(
    (block) => block.id === assignmentForm.blockId && !block.timetableConflict
  )
)
// Folgepläne müssen nach dem Ende des aktuellen Blockplans beginnen
const nextPlanCandidates = computed(
  () =>
    overview.value?.blockPlans.filter(
      (plan) => classPlan.value && plan.startsOn > classPlan.value.endsOn
    ) ?? []
)
const correctionPlans = computed(() => {
  const today = todayInBerlin()
  return (
    overview.value?.blockPlans.filter(
      (plan) => plan.id !== classPlan.value?.id && plan.endsOn >= today
    ) ?? []
  )
})

function classCodes(classIds: number[]): string {
  const codes = classIds
    .map((id) => overview.value?.classes.find((c) => c.id === id)?.classCode)
    .filter((code): code is string => Boolean(code))
  return codes.length ? codes.join(', ') : '—'
}

function weekdayLabel(weekday: Weekday): string {
  return WEEKDAYS.find((day) => day.value === weekday)?.label ?? weekday
}

// Behält die Auswahl, solange es den Eintrag noch gibt, sonst den ersten
function keepSelection(id: number | null, items: { id: number }[]) {
  return items.some((item) => item.id === id) ? id : (items[0]?.id ?? null)
}

async function refresh() {
  overviewRequest?.abort()
  const request = new AbortController()
  overviewRequest = request
  try {
    const result = await loadOverview(request.signal)
    if (request.signal.aborted) return
    overview.value = result
    loadError.value = ''
    selectedTimetableId.value = keepSelection(
      selectedTimetableId.value,
      result.timetables
    )
    selectedBlockPlanId.value = keepSelection(
      selectedBlockPlanId.value,
      result.blockPlans
    )
    selectedClassId.value = keepSelection(selectedClassId.value, result.classes)
  } catch {
    if (request.signal.aborted) return
    loadError.value = 'Die Planung konnte nicht geladen werden.'
    errorRevision.value += 1
  }
}

// Führt eine Änderung aus, lädt danach die Übersicht neu und zeigt das Ergebnis an
async function run(action: () => Promise<string>): Promise<boolean> {
  // Sperre gegen Doppelklick: Die Schaltfläche ist erst nach dem Neuzeichnen gesperrt
  if (busy.value) return false
  busy.value = true
  actionError.value = ''
  try {
    showNotice(await action())
    await refresh()
    // Gespeichert ist bereits; nur die Übersicht konnte nicht neu laden
    if (loadError.value) loadError.value = `Gespeichert. ${loadError.value}`
    window.dispatchEvent(new Event('planning:changed'))
    return true
  } catch (failure) {
    actionError.value = errorText(
      failure,
      'Die Änderung ist fehlgeschlagen. Prüfe die Verbindung.'
    )
    errorRevision.value += 1
    return false
  } finally {
    busy.value = false
  }
}

async function submitTimetable() {
  const name = timetableForm.name
  if (
    await run(async () => {
      selectedTimetableId.value = await createTimetable(name)
      return `Stundenplan „${name.trim()}“ angelegt.`
    })
  ) {
    timetableForm.name = ''
  }
}

async function submitSlot() {
  const timetableId = selectedTimetableId.value
  const roomId = slotForm.roomId
  if (timetableId === null || roomId === null) {
    return
  }
  // Das Backend meldet diesen Fall nur zusammen mit einem fehlenden Raum
  if (slotForm.startsAt >= slotForm.endsAt) {
    actionError.value = 'Das Ende muss nach dem Beginn liegen.'
    errorRevision.value += 1
    return
  }
  if (
    await run(async () => {
      const slot = {
        weekday: slotForm.weekday,
        startsAt: slotForm.startsAt,
        endsAt: slotForm.endsAt,
        roomId,
        subject: slotForm.subject.trim() || null,
        teacherId: slotForm.teacherId
      }
      if (editingSlotId.value !== null) {
        const effectiveOn = await updateSlot(
          timetableId,
          editingSlotId.value,
          slot
        )
        return `Unterrichtszeit geändert ab ${formatDate(effectiveOn)}.`
      }
      await addSlot(timetableId, slot)
      return 'Unterrichtszeit hinzugefügt.'
    })
  ) {
    resetSlotForm()
  }
}

async function editSlot(slot: Slot) {
  editingSlotId.value = slot.id
  Object.assign(slotForm, {
    weekday: slot.weekday,
    startsAt: formatTime(slot.startsAt),
    endsAt: formatTime(slot.endsAt),
    roomId: slot.roomId,
    subject: slot.subject ?? '',
    teacherId: slot.teacherId ?? null
  })
  await nextTick()
  slotWeekday.value?.focus()
}

function resetSlotForm() {
  editingSlotId.value = null
  slotForm.startsAt = ''
  slotForm.endsAt = ''
  slotForm.subject = ''
  slotForm.teacherId = null
}

async function removeSlot(slot: Slot) {
  const timetableId = selectedTimetableId.value
  if (
    timetableId === null ||
    !(await confirmAction({
      title: 'Unterrichtszeit löschen?',
      message: `Die Unterrichtszeit am ${weekdayLabel(slot.weekday)} um ${formatTime(slot.startsAt)} Uhr wird für alle zukünftigen Termine gelöscht.`,
      confirmLabel: 'Löschen',
      danger: true
    }))
  ) {
    return
  }
  const removed = await run(async () => {
    const effectiveOn = await deleteSlot(timetableId, slot.id)
    return `Unterrichtszeit entfällt ab ${formatDate(effectiveOn)}.`
  })
  if (removed && editingSlotId.value === slot.id) {
    resetSlotForm()
  }
}

async function submitBlockPlan() {
  const plan = { ...blockPlanForm }
  if (
    await run(async () => {
      selectedBlockPlanId.value = await createBlockPlan(plan)
      return `Blockplan „${plan.name.trim()}“ angelegt.`
    })
  ) {
    blockPlanForm.name = ''
    blockPlanForm.startsOn = ''
    blockPlanForm.endsOn = ''
  }
}

async function submitBlock() {
  const planId = selectedBlockPlanId.value
  if (planId === null) {
    return
  }
  if (
    await run(async () => {
      await addBlock(planId, { ...blockForm })
      return 'Unterrichtsblock hinzugefügt.'
    })
  ) {
    blockForm.startsOn = ''
    blockForm.endsOn = ''
  }
}

async function submitAssignment() {
  const schoolClass = selectedClass.value
  const block = selectedBlock.value
  if (!schoolClass || !block) {
    return
  }
  if (
    await run(async () => {
      await assignBlock(schoolClass.id, block.id)
      return `Klasse ${schoolClass.classCode} dem Block zugeordnet.`
    })
  ) {
    assignmentForm.blockId = null
  }
}

async function submitReset() {
  const schoolClass = selectedClass.value
  if (
    !schoolClass ||
    !(await confirmAction({
      title: 'Fehlzeitenkonten zurücksetzen?',
      message: `Die Fehlzeitenkonten aller Schüler der Klasse ${schoolClass.classCode} werden auf null gesetzt. Das lässt sich nicht rückgängig machen.`,
      confirmLabel: 'Zurücksetzen',
      danger: true
    }))
  ) {
    return
  }
  await run(async () => {
    return accountsResetText(
      await resetAccounts(schoolClass.id, schoolClass.blockPlanId)
    )
  })
}

async function submitPlanCorrection() {
  const schoolClass = selectedClass.value
  const target = correctionPlans.value.find(
    (plan) => plan.id === correctionPlanId.value
  )
  if (
    !schoolClass ||
    !target ||
    !(await confirmAction({
      title: 'Blockplan korrigieren?',
      message: `Für ${schoolClass.classCode} wird „${target.name}“ ausgewählt. Bisherige Unterrichtsblock-Zuordnungen der Klasse werden entfernt.`,
      confirmLabel: 'Blockplan korrigieren'
    }))
  ) {
    return
  }
  if (
    await run(async () => {
      await correctBlockPlan(schoolClass.id, schoolClass.blockPlanId, target.id)
      return `Blockplan der Klasse ${schoolClass.classCode} korrigiert.`
    })
  ) {
    correctionPlanId.value = null
  }
}

async function submitPlanChange() {
  const schoolClass = selectedClass.value
  const nextPlanId = planChangeForm.nextBlockPlanId
  if (
    !schoolClass ||
    nextPlanId === null ||
    !(await confirmAction({
      title: 'Blockplan wechseln?',
      message: `Für ${schoolClass.classCode} werden alle Fehlzeitenkonten abschließend zurückgesetzt und der Folgeplan aktiviert. Das lässt sich nicht rückgängig machen.`,
      confirmLabel: 'Plan wechseln',
      danger: true
    }))
  ) {
    return
  }
  if (
    await run(async () => {
      await changeBlockPlan(schoolClass.id, schoolClass.blockPlanId, nextPlanId)
      return `Blockplan der Klasse ${schoolClass.classCode} gewechselt.`
    })
  ) {
    planChangeForm.nextBlockPlanId = null
  }
}

watch([() => route.query.klasse, () => route.query.datum], () => {
  activeTab.value = 'stundenplan'
})

watch(selectedTimetableId, resetSlotForm)

// Eine Fehlermeldung gehört zum Reiter, in dem sie entstand
watch(activeTab, () => {
  actionError.value = ''
})

watch(selectedClassId, () => {
  assignmentForm.blockId = null
  planChangeForm.nextBlockPlanId = null
  correctionPlanId.value = null
})

onMounted(() => {
  if (auth.isAdmin) {
    void refresh()
    window.addEventListener('management:changed', refresh)
  }
})
onUnmounted(() => {
  overviewRequest?.abort()
  window.removeEventListener('management:changed', refresh)
})
</script>

<template>
  <section class="planning">
    <h1>Stunden- und Blockplan</h1>

    <Tabs
      v-if="auth.isAdmin"
      v-model:value="activeTab"
      class="page-tabs"
      scrollable
      :show-navigators="false"
    >
      <TabList :pt="{ tabList: { 'aria-label': 'Planungsbereiche' } }">
        <Tab value="stundenplan">Stundenplan</Tab>
        <Tab value="blockplan">Blockplan</Tab>
        <Tab value="klassenplanung">Klassenplanung</Tab>
      </TabList>

      <PageError
        v-if="errorMessage"
        :key="errorRevision"
        :message="errorMessage"
      >
        <Button
          v-if="loadError"
          type="button"
          label="Erneut versuchen"
          outlined
          @click="refresh"
        />
      </PageError>
      <p v-else-if="!overview" class="planning__hint" role="status">
        Planung wird geladen …
      </p>

      <TabPanels>
        <TabPanel value="stundenplan" class="planning__panel">
          <ClassTimetableWeek :active="activeTab === 'stundenplan'" />

          <!-- Stundenpläne mit festen Slots -->
          <article v-if="overview && !loadError" class="planning__card">
            <header class="planning__card-header">
              <h2>Stundenpläne bearbeiten</h2>
              <label class="planning__inline">
                <span>Stundenplan</span>
                <select
                  v-model="selectedTimetableId"
                  :disabled="busy || !overview.timetables.length"
                >
                  <option
                    v-for="timetable in overview.timetables"
                    :key="timetable.id"
                    :value="timetable.id"
                  >
                    {{ timetable.name }}
                  </option>
                </select>
              </label>
            </header>

            <p class="planning__hint">
              Das Wochenraster gilt in allen Unterrichtsblöcken der zugeordneten
              Klassen. Ausfälle trägst du oben im Wochenstundenplan der Klasse
              ein.
            </p>
            <TimetableGrid
              :days="templateDays"
              :periods="selectedTimetable?.periods"
              :caption="selectedTimetable?.name ?? 'Stundenplan'"
              :busy="busy"
              @edit="editSlot"
              @remove="removeSlot"
            />

            <div class="planning__forms">
              <form class="planning__form" @submit.prevent="submitSlot">
                <h3>
                  {{
                    editingSlotId === null
                      ? 'Unterrichtszeit hinzufügen'
                      : 'Unterrichtszeit bearbeiten'
                  }}
                </h3>
                <p v-if="editingSlotId !== null" class="planning__hint">
                  Änderungen gelten ab einem Termin, der noch nicht begonnen
                  hat.
                </p>
                <label>
                  <span>Wochentag</span>
                  <select ref="slotWeekday" v-model="slotForm.weekday" required>
                    <option
                      v-for="day in WEEKDAYS"
                      :key="day.value"
                      :value="day.value"
                    >
                      {{ day.label }}
                    </option>
                  </select>
                </label>
                <div class="planning__pair">
                  <label>
                    <span>Beginn</span>
                    <GermanTimeInput
                      v-model="slotForm.startsAt"
                      label="Beginn"
                      required
                    />
                  </label>
                  <label>
                    <span>Ende</span>
                    <GermanTimeInput
                      v-model="slotForm.endsAt"
                      label="Ende"
                      required
                    />
                  </label>
                </div>
                <label>
                  <span>Fach oder Lernfeld (optional)</span>
                  <InputText
                    v-model="slotForm.subject"
                    maxlength="80"
                    placeholder="z. B. LF 8 oder Deutsch"
                  />
                </label>
                <label>
                  <span>Lehrkraft (optional)</span>
                  <select v-model="slotForm.teacherId">
                    <option :value="null">Keine Angabe</option>
                    <option
                      v-for="teacher in overview.teachers ?? []"
                      :key="teacher.id"
                      :value="teacher.id"
                    >
                      {{ teacher.name }}
                    </option>
                  </select>
                </label>
                <label>
                  <span>Raum</span>
                  <select v-model="slotForm.roomId" required>
                    <option
                      v-for="room in overview.rooms"
                      :key="room.id"
                      :value="room.id"
                    >
                      {{ room.roomNumber }}
                    </option>
                  </select>
                </label>
                <Button
                  type="submit"
                  label="Unterrichtszeit speichern"
                  :disabled="busy || selectedTimetableId === null"
                />
                <Button
                  v-if="editingSlotId !== null"
                  type="button"
                  label="Abbrechen"
                  severity="secondary"
                  :disabled="busy"
                  @click="resetSlotForm"
                />
              </form>

              <form class="planning__form" @submit.prevent="submitTimetable">
                <h3>Neuer Stundenplan</h3>
                <label>
                  <span>Name</span>
                  <InputText
                    v-model="timetableForm.name"
                    maxlength="150"
                    required
                  />
                </label>
                <Button
                  type="submit"
                  label="Stundenplan anlegen"
                  severity="secondary"
                  :disabled="busy"
                />
              </form>
            </div>
          </article>
        </TabPanel>

        <TabPanel value="blockplan" class="planning__panel">
          <!-- Blockpläne mit Blöcken und zugeordneten Klassen -->
          <article v-if="overview && !loadError" class="planning__card">
            <header class="planning__card-header">
              <h2>Blockpläne</h2>
              <label class="planning__inline">
                <span>Blockplan</span>
                <select
                  v-model="selectedBlockPlanId"
                  :disabled="!overview.blockPlans.length"
                >
                  <option
                    v-for="plan in overview.blockPlans"
                    :key="plan.id"
                    :value="plan.id"
                  >
                    {{ plan.name }}
                  </option>
                </select>
              </label>
            </header>

            <dl v-if="selectedBlockPlan" class="planning__facts">
              <div>
                <dt>Zeitraum</dt>
                <dd>
                  {{ formatDate(selectedBlockPlan.startsOn) }} –
                  {{ formatDate(selectedBlockPlan.endsOn) }}
                </dd>
              </div>
              <div>
                <dt>Löschung der Anwesenheitsdaten ab</dt>
                <dd>{{ formatDate(selectedBlockPlan.deleteAfter) }}</dd>
              </div>
            </dl>

            <BlockPlanHeatmap
              v-if="selectedBlockPlan"
              :key="selectedBlockPlan.id"
              :plan="selectedBlockPlan"
            />

            <div class="planning__table-scroll">
              <table class="planning__table">
                <caption class="visually-hidden">
                  Blöcke des gewählten Blockplans
                </caption>
                <thead>
                  <tr>
                    <th scope="col">Beginn</th>
                    <th scope="col">Ende</th>
                    <th scope="col">Klassen</th>
                  </tr>
                </thead>
                <tbody>
                  <tr
                    v-for="block in selectedBlockPlan?.blocks ?? []"
                    :key="block.id"
                  >
                    <td>{{ formatDate(block.startsOn) }}</td>
                    <td>{{ formatDate(block.endsOn) }}</td>
                    <td>{{ classCodes(block.classIds) }}</td>
                  </tr>
                  <tr v-if="!selectedBlockPlan?.blocks.length">
                    <td colspan="3" class="planning__empty">
                      Noch keine Blöcke vorhanden.
                    </td>
                  </tr>
                </tbody>
              </table>
            </div>

            <div class="planning__forms">
              <form class="planning__form" @submit.prevent="submitBlock">
                <h3>Unterrichtsblock hinzufügen</h3>
                <div class="planning__pair">
                  <label>
                    <span>Beginn</span>
                    <GermanDateInput
                      v-model="blockForm.startsOn"
                      label="Beginn"
                      required
                    />
                  </label>
                  <label>
                    <span>Ende</span>
                    <GermanDateInput
                      v-model="blockForm.endsOn"
                      label="Ende"
                      required
                    />
                  </label>
                </div>
                <Button
                  type="submit"
                  label="Unterrichtsblock speichern"
                  :disabled="busy || selectedBlockPlanId === null"
                />
              </form>

              <form class="planning__form" @submit.prevent="submitBlockPlan">
                <h3>Neuer Blockplan</h3>
                <label>
                  <span>Name</span>
                  <InputText
                    v-model="blockPlanForm.name"
                    maxlength="150"
                    required
                  />
                </label>
                <div class="planning__pair">
                  <label>
                    <span>Beginn</span>
                    <GermanDateInput
                      v-model="blockPlanForm.startsOn"
                      label="Beginn"
                      required
                    />
                  </label>
                  <label>
                    <span>Ende</span>
                    <GermanDateInput
                      v-model="blockPlanForm.endsOn"
                      label="Ende"
                      required
                    />
                  </label>
                </div>
                <Button
                  type="submit"
                  label="Blockplan anlegen"
                  severity="secondary"
                  :disabled="busy"
                />
              </form>
            </div>
          </article>
        </TabPanel>

        <TabPanel value="klassenplanung" class="planning__panel">
          <!-- Zuordnung einer Klasse zu Blöcken, Kontenreset und Planwechsel -->
          <article v-if="overview && !loadError" class="planning__card">
            <header class="planning__card-header">
              <h2>Klassenplanung</h2>
              <label class="planning__inline">
                <span>Klasse</span>
                <select
                  v-model="selectedClassId"
                  :disabled="!overview.classes.length"
                >
                  <option
                    v-for="schoolClass in overview.classes"
                    :key="schoolClass.id"
                    :value="schoolClass.id"
                  >
                    {{ schoolClass.classCode }}
                  </option>
                </select>
              </label>
            </header>

            <template v-if="selectedClass && classPlan">
              <dl class="planning__facts">
                <div>
                  <dt>Aktueller Blockplan</dt>
                  <dd>
                    {{ classPlan.name }} ({{ formatDate(classPlan.startsOn) }} –
                    {{ formatDate(classPlan.endsOn) }})
                  </dd>
                </div>
                <div>
                  <dt>Stundenplan</dt>
                  <dd>{{ classTimetable?.name ?? '—' }}</dd>
                </div>
              </dl>

              <div class="planning__forms">
                <form class="planning__form" @submit.prevent="submitAssignment">
                  <h3>Block zuordnen</h3>
                  <label>
                    <span>Block des aktuellen Blockplans</span>
                    <select
                      v-model="assignmentForm.blockId"
                      required
                      :disabled="!blockOptions.length"
                    >
                      <option
                        v-for="block in blockOptions"
                        :key="block.id"
                        :value="block.id"
                        :disabled="block.timetableConflict"
                      >
                        {{ formatDate(block.startsOn) }} –
                        {{ formatDate(block.endsOn) }}
                        {{
                          block.timetableConflict ? '· Stundenplan belegt' : ''
                        }}
                      </option>
                    </select>
                  </label>
                  <p v-if="!blockOptions.length" class="planning__note">
                    {{
                      classPlan.blocks.length
                        ? 'Die Klasse ist bereits allen Blöcken dieses Blockplans zugeordnet.'
                        : 'Dieser Blockplan hat noch keine Blöcke. Lege sie im Reiter „Blockplan“ an.'
                    }}
                  </p>
                  <Button
                    type="submit"
                    label="Zuordnen"
                    :disabled="busy || !selectedBlock"
                  />
                </form>

                <form
                  class="planning__form"
                  @submit.prevent="submitPlanCorrection"
                >
                  <h3>Blockplan korrigieren</h3>
                  <p class="planning__note">
                    Nur für Klassen ohne erfasste Anwesenheiten oder Fehlzeiten.
                  </p>
                  <label>
                    <span>Richtiger Blockplan</span>
                    <select
                      v-model="correctionPlanId"
                      required
                      :disabled="!correctionPlans.length"
                    >
                      <option
                        v-for="plan in correctionPlans"
                        :key="plan.id"
                        :value="plan.id"
                      >
                        {{ plan.name }} ({{ formatDate(plan.startsOn) }} –
                        {{ formatDate(plan.endsOn) }})
                      </option>
                    </select>
                  </label>
                  <p v-if="!correctionPlans.length" class="planning__note">
                    Es gibt keinen anderen Blockplan zur Auswahl.
                  </p>
                  <Button
                    type="submit"
                    label="Blockplan korrigieren"
                    :disabled="busy || correctionPlanId === null"
                  />
                </form>

                <form class="planning__form" @submit.prevent="submitPlanChange">
                  <h3>Blockplan wechseln</h3>
                  <p class="planning__note">
                    Erst nach Ende aller Blöcke möglich. Die Fehlzeitenkonten
                    werden dabei abschließend zurückgesetzt; Klasse und Schüler
                    bleiben erhalten.
                  </p>
                  <label>
                    <span>Folgeplan</span>
                    <select
                      v-model="planChangeForm.nextBlockPlanId"
                      required
                      :disabled="!nextPlanCandidates.length"
                    >
                      <option
                        v-for="plan in nextPlanCandidates"
                        :key="plan.id"
                        :value="plan.id"
                      >
                        {{ plan.name }} (ab {{ formatDate(plan.startsOn) }})
                      </option>
                    </select>
                  </label>
                  <p v-if="!nextPlanCandidates.length" class="planning__note">
                    Es gibt noch keinen Blockplan, der nach dem
                    {{ formatDate(classPlan.endsOn) }} beginnt. Lege ihn im
                    Reiter „Blockplan“ an.
                  </p>
                  <div class="planning__actions">
                    <Button
                      type="submit"
                      label="Plan wechseln"
                      :disabled="
                        busy || planChangeForm.nextBlockPlanId === null
                      "
                    />
                    <Button
                      type="button"
                      label="Nur Fehlzeitenkonten zurücksetzen"
                      severity="secondary"
                      :disabled="busy"
                      @click="submitReset"
                    />
                  </div>
                </form>
              </div>
            </template>
            <p v-else class="planning__empty">Noch keine Klassen vorhanden.</p>
          </article>
        </TabPanel>
      </TabPanels>
    </Tabs>
    <ClassTimetableWeek v-else />
  </section>
</template>

<style scoped>
.planning {
  display: flex;
  flex-direction: column;
  gap: 20px;
}

.planning h1 {
  margin: 0;
}

.planning__panel {
  display: grid;
  gap: 20px;
  min-width: 0;
}

.planning__card {
  display: flex;
  flex-direction: column;
  gap: 16px;
  /* Als Rasterelement wäre die Karte sonst mindestens so breit wie ihr
     breitester Inhalt, etwa die Blocktabelle oder ein langer Planname */
  min-width: 0;
  padding: 20px;
  background: var(--surface);
  border: 1px solid var(--line);
  border-radius: var(--radius);
}

.planning__card-header {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}

.planning__card h2 {
  margin: 0;
  font-size: 1.05rem;
  color: var(--ink);
}

.planning__form h3 {
  margin: 0;
  font-size: 0.95rem;
  color: var(--ink);
}

.planning__forms {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(min(100%, 260px), 1fr));
  gap: 16px;
}

.planning__form {
  display: flex;
  flex-direction: column;
  gap: 12px;
  padding: 16px;
  background: var(--paper);
  border-radius: 8px;
}

.planning__form label,
.planning__inline {
  display: flex;
  flex-direction: column;
  gap: 6px;
  font-size: 0.85rem;
  font-weight: 600;
  color: var(--ink);
}

.planning__inline {
  flex-direction: row;
  align-items: center;
  gap: 8px;
}

/* Das Auswahlfeld ist so breit wie der längste Planname; auf schmalen
   Bildschirmen darf es schmaler werden und den Namen abschneiden */
.planning__inline,
.planning__inline select {
  min-width: 0;
}

.planning__pair {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 12px;
}

.planning select {
  font-weight: 400;
}

.planning__form :deep(input) {
  width: 100%;
}

.planning__actions {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

.planning__facts {
  display: flex;
  flex-wrap: wrap;
  gap: 8px 32px;
  margin: 0;
}

.planning__facts dt {
  font-size: 0.8rem;
  color: var(--muted);
}

.planning__facts dd {
  margin: 2px 0 0;
  font-weight: 600;
}

.planning__table-scroll {
  overflow-x: auto;
}

.planning__table {
  width: 100%;
  border-collapse: collapse;
  font-size: 0.9rem;
}

.planning__table th,
.planning__table td {
  padding: 10px 12px;
  border-bottom: 1px solid var(--line);
  text-align: left;
  white-space: nowrap;
}

.planning__table th {
  color: var(--muted);
  font-size: 0.8rem;
  font-weight: 600;
  text-transform: uppercase;
  letter-spacing: 0.03em;
}

.planning__empty,
.planning__hint,
.planning__note {
  margin: 0;
  color: var(--muted);
  font-size: 0.9rem;
}

.planning__note {
  font-size: 0.8rem;
}

@media (max-width: 480px) {
  .planning__card {
    padding: 16px;
  }

  .planning__pair {
    grid-template-columns: 1fr;
  }
}
</style>
