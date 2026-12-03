<script setup lang="ts">
import InputText from 'primevue/inputtext'

import MasterDataList from '@/components/MasterDataList.vue'

type Row = { id: number; roomNumber: string; terminalId: number | null }

function terminal(row: Row) {
  return row.terminalId?.toString() ?? 'Nicht zugeordnet'
}

const columns = [
  {
    field: 'terminalId' as const,
    title: 'Terminal',
    format: terminal,
    sortValue: (row: Row) => row.terminalId ?? 0
  }
]

function label(row: Row) {
  return row.roomNumber
}
</script>

<template>
  <MasterDataList
    url="/api/rooms"
    editable
    can-create
    title="Räume"
    entry-name="Raum"
    column-title="Raumnummer"
    search-placeholder="Raum oder Terminal suchen"
    :search-text="terminal"
    :label="label"
    :columns="columns"
  >
    <template #form="{ row }">
      <label>
        Raumnummer
        <InputText
          name="roomNumber"
          type="text"
          :default-value="row?.roomNumber"
          maxlength="30"
          required
        />
      </label>
      <label>
        Terminalnummer
        <InputText
          name="terminalId"
          type="text"
          inputmode="numeric"
          pattern="[0-9]{0,10}"
          maxlength="10"
          :default-value="row?.terminalId?.toString() ?? ''"
          aria-describedby="terminal-assignment-help"
        />
        <small id="terminal-assignment-help">
          Leer lassen, um die Zuordnung zu entfernen. Eine bereits vergebene
          Terminalnummer wird in diesen Raum verschoben.
        </small>
      </label>
    </template>
  </MasterDataList>
</template>
