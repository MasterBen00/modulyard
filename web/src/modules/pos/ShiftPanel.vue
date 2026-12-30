<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get, post } from '../../core/api'
import type { Rec, RecordType } from '../../core/records/types'
import { can } from '../../core/session'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'
import { typed } from './money'
import SumsList from './SumsList.vue'
import SettlementPanel from './SettlementPanel.vue'
import type { ShiftSums, Start } from './types'

const props = defineProps<{ type: RecordType; record: Rec }>()
const client = useQueryClient()
const form = useForm()
const { data } = useQuery({ queryKey: computed(() => ['shift-sums', props.record.id]), queryFn: () => get<ShiftSums>(`/api/pos/shifts/${props.record.id}/sums`), enabled: () => can('pos.sell') })
const closing = ref(false)
const start = useQuery({ queryKey: ['pos-managers'], queryFn: () => get<Start>('/api/pos/start'), enabled: closing })
const managers = computed(() => start.data.value?.cashiers.filter((c) => c.manager && c.ready) ?? [])
const values = ref({ who: '', pin: '', counted: '', note: '' })
async function close() {
  const v = values.value
  if (!(await form.submit(() => post(`/api/pos/shifts/${props.record.id}/close`, { device: null, cashierId: v.who || managers.value[0]?.id, pin: v.pin, counted: typed(v.counted), counts: [], note: v.note })))) return (v.pin = '')
  closing.value = false
  toast('The shift is closed')
  await client.invalidateQueries()
}
</script>

<template>
  <section v-if="data" class="panel p-4" aria-label="Sums of this shift">
    <h2 class="mb-3 text-sm font-semibold">Sums</h2>
    <SumsList :sums="data" />
    <template v-if="record.values.state === 'OPEN'">
      <UButton class="mt-4" color="neutral" variant="outline" @click="closing = true">Close from here</UButton>
      <p class="mt-2 text-sm text-quiet">For when the till itself is broken or lost. Sales that it still holds are added when it is back.</p>
    </template>
  </section>
  <SettlementPanel v-if="record.values.state === 'CLOSED'" :key="record.id" :id="record.id" />
  <ModalDialog v-if="closing" title="Close from here" @close="closing = false">
    <p v-if="start.data.value && !managers.length" class="text-sm text-quiet">A manager with a PIN is needed. Set one under Till settings.</p>
    <form v-else class="space-y-4" novalidate @submit.prevent="close">
      <FormField v-slot="f" label="Manager" :error="form.fields.value.cashierId"><select :id="f.id" v-model="values.who" class="input"><option v-if="managers.length" value="">{{ managers[0]!.name }}</option><option v-for="m in managers.slice(1)" :key="m.id" :value="m.id">{{ m.name }}</option></select></FormField>
      <TextField v-model="values.pin" label="PIN" type="password" inputmode="numeric" autocomplete="off" maxlength="8" :error="form.fields.value.pin" />
      <TextField v-model="values.counted" label="Cash in the drawer" inputmode="decimal" autocomplete="off" :error="form.fields.value.counted" />
      <TextField v-model="values.note" label="Note" autocomplete="off" />
      <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
      <UButton type="submit" :loading="form.busy.value" :disabled="typed(values.counted) === null || values.pin.length < 4">Close the shift</UButton>
    </form>
  </ModalDialog>
</template>
