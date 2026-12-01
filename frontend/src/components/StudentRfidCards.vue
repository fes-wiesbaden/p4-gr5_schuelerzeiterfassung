<script setup lang="ts">
import { onMounted, ref } from 'vue'
import Button from 'primevue/button'
import InputText from 'primevue/inputtext'

import { changeData, errorText, loadData } from '@/api/client'
import PageError from '@/components/PageError.vue'
import { confirmAction } from '@/confirm'
import { showNotice } from '@/notice'

const props = defineProps<{ studentId: number }>()
const uid = ref('')
const saving = ref(false)
const error = ref('')
// Zugeordnete Kartenkennung; null heißt keine Karte, undefined noch nicht geladen
const currentUid = ref<string | null>()

// Die Übersicht aller Zuordnungen liefert auch die Karte dieses Schülers
async function loadCard() {
  try {
    const assignments = await loadData<
      { studentId: number; rfidUid: string }[]
    >('/api/students/rfid-uids')
    currentUid.value =
      assignments.find((entry) => entry.studentId === props.studentId)
        ?.rfidUid ?? null
  } catch (failure) {
    currentUid.value = undefined
    error.value = errorText(
      failure,
      'Die zugeordnete Karte konnte nicht geladen werden. Prüfe die Verbindung.'
    )
  }
}

onMounted(loadCard)

async function updateCard(remove: boolean) {
  if (saving.value) return
  if (
    remove &&
    !(await confirmAction({
      title: 'Karte entfernen?',
      message:
        'Danach erfasst das Terminal mit dieser Karte keine Anwesenheit mehr.',
      confirmLabel: 'Entfernen',
      danger: true
    }))
  )
    return
  saving.value = true
  error.value = ''
  const url = `/api/students/${props.studentId}/rfid-uid`
  try {
    await changeData(
      url,
      remove ? 'DELETE' : 'PUT',
      remove ? undefined : { uid: uid.value }
    )
    uid.value = ''
    showNotice(remove ? 'Karte entfernt.' : 'Karte gespeichert.')
    await loadCard()
  } catch (failure) {
    error.value = errorText(
      failure,
      'Die Karte konnte nicht geändert werden. Prüfe die Verbindung.'
    )
  } finally {
    saving.value = false
  }
}
</script>

<template>
  <section>
    <h2>RFID-Karte</h2>
    <p v-if="currentUid" class="card-current">
      Zugeordnete Karte: <code>{{ currentUid }}</code>
    </p>
    <p v-else-if="currentUid === null" class="card-current">
      Noch keine Karte zugeordnet.
    </p>
    <form
      class="card-form"
      autocomplete="off"
      @submit.prevent="updateCard(false)"
    >
      <label for="card-uid">
        {{ currentUid ? 'Neue Kartenkennung' : 'Kartenkennung' }}
      </label>
      <InputText
        id="card-uid"
        v-model="uid"
        type="text"
        autocomplete="off"
        spellcheck="false"
        aria-describedby="card-format"
        required
        :disabled="saving"
      />
      <small id="card-format">
        8, 14 oder 20 Hexzeichen (A–F, 0–9). Eine bereits zugeordnete Karte wird
        ersetzt.
      </small>
      <div class="card-actions">
        <Button
          type="submit"
          :label="currentUid ? 'Karte ändern' : 'Karte zuordnen'"
          :disabled="saving || !uid"
        />
        <Button
          v-if="currentUid"
          type="button"
          label="Karte entfernen"
          severity="secondary"
          :disabled="saving"
          @click="updateCard(true)"
        />
      </div>
      <PageError :message="error" />
    </form>
  </section>
</template>

<style scoped>
.card-form {
  display: grid;
  gap: 0.5rem;
  max-width: 26rem;
}

.card-current {
  margin: 0 0 0.75rem;
}

.card-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 0.5rem;
}
</style>
