<script setup lang="ts">
import { ref, watch } from 'vue'
import InputText from 'primevue/inputtext'

import { timeHint, timePattern } from '@/dateTime'

defineProps<{ label: string; required?: boolean }>()
const value = defineModel<string>({ default: '' })
const field = ref<{ $el: HTMLInputElement }>()

// Auch ein per Programm gesetzter Wert hebt eine frühere Fehlermeldung auf
watch(value, () => field.value?.$el.setCustomValidity(''))

function showError(event: Event) {
  const input = event.target as HTMLInputElement
  input.setCustomValidity(
    input.validity.valueMissing ? 'Gib eine Uhrzeit ein.' : input.title
  )
}
</script>

<template>
  <InputText
    ref="field"
    v-model="value"
    type="text"
    class="german-time"
    :aria-label="label"
    :pattern="timePattern"
    :title="timeHint"
    placeholder="HH:MM"
    maxlength="5"
    :required="required"
    @invalid="showError"
  />
</template>
