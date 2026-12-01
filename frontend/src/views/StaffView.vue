<script setup lang="ts">
import InputText from 'primevue/inputtext'

import { personLabel } from '@/api/students'
import MasterDataList from '@/components/MasterDataList.vue'

type Row = { id: number; firstName: string; lastName: string; username: string }

function label(row: Row) {
  return `${personLabel(row)} (${row.username})`
}
</script>

<template>
  <MasterDataList
    url="/api/teachers"
    editable
    can-create
    title="Lehrkräfte"
    entry-name="Lehrkraft"
    column-title="Name"
    search-placeholder="Name oder Benutzername suchen"
    :label="label"
  >
    <template #form="{ row }">
      <label>
        Vorname (optional)
        <InputText
          name="firstName"
          type="text"
          :default-value="row?.firstName"
          maxlength="100"
        />
      </label>
      <label>
        Nachname
        <InputText
          name="lastName"
          type="text"
          :default-value="row?.lastName"
          maxlength="100"
          required
        />
      </label>
      <label v-if="!row">
        Benutzername
        <InputText
          name="username"
          type="text"
          maxlength="120"
          pattern="\S+"
          title="Der Benutzername darf keine Leerzeichen enthalten."
          required
        />
      </label>
      <label v-if="!row">
        Passwort (mindestens 8 Zeichen)
        <InputText
          name="password"
          type="password"
          autocomplete="new-password"
          minlength="8"
          maxlength="72"
          required
        />
      </label>
      <label v-else>
        Neues Passwort (mindestens 8 Zeichen, leer lassen = unverändert)
        <InputText
          name="password"
          type="password"
          autocomplete="new-password"
          minlength="8"
          maxlength="72"
        />
      </label>
    </template>
  </MasterDataList>
</template>
