<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { ref } from 'vue'
import { post } from '../../core/api'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'
import { orNull, reading, useRefresh, type Line } from './kit'
import MeterFields from './MeterFields.vue'

const props = defineProps<{ id: string; line: Line; signed: boolean; canCharge: boolean }>()
const emit = defineEmits<{ close: [] }>()
const refresh = useRefresh()
const form = useForm()
const key = crypto.randomUUID()
const { data: units } = useQuery({
  queryKey: ['rental', 'units', props.line.item],
  queryFn: async () => (await post<{ rows: { id: string; values: { name: string } }[] }>('/api/records/rental.unit/find', { filters: [{ field: 'itemId', operator: 'is', value: props.line.item }, { field: 'state', operator: 'is', value: 'READY' }] })).rows.filter((u) => u.id !== props.line.unit),
})
const unit = ref('')
const reason = ref('')
const old = ref('READY')
const amount = ref('')
const came = ref({ meter: '', fuel: '' })
const left = ref({ meter: '', fuel: '' })
async function save() {
  if (!(await form.submit(() => post(`/api/rental/contracts/${props.id}/swap`, { key, hire: props.line.id, unit: unit.value || null, reason: orNull(reason.value), oldState: old.value, amount: orNull(amount.value), ...(props.line.meter && props.line.out ? { came: reading(props.line.id, came.value), left: reading(props.line.id, left.value) } : {}) })))) return
  toast('Swapped')
  await refresh()
  emit('close')
}
</script>

<template>
  <ModalDialog :title="`Swap ${line.text}`" @close="emit('close')">
    <form class="space-y-4" novalidate @submit.prevent="save">
      <FormField v-slot="x" label="New unit" required :error="form.fields.value.unit"><select :id="x.id" v-model="unit" class="input"><option value="">Choose</option><option v-for="u in units" :key="u.id" :value="u.id">{{ u.values.name }}</option></select></FormField>
      <p v-if="units && !units.length" class="text-sm text-quiet">No other unit of this item is ready.</p>
      <FormField v-slot="x" label="Why" required :error="form.fields.value.reason"><textarea :id="x.id" v-model="reason" class="input min-h-16" maxlength="2000" /></FormField>
      <FormField v-slot="x" label="The old unit is now" :error="form.fields.value.oldState"><select :id="x.id" v-model="old" class="input"><option value="READY">Ready for others</option><option value="REPAIR">On repair</option><option value="HOLD">On hold</option></select></FormField>
      <template v-if="line.meter && line.out">
        <fieldset><legend class="mb-2 text-sm font-semibold">The old unit shows</legend><MeterFields v-model="came" :meter="line.meter" before /></fieldset>
        <fieldset><legend class="mb-2 text-sm font-semibold">The new unit shows</legend><MeterFields v-model="left" :meter="line.meter" /></fieldset>
        <p v-if="form.fields.value.readings" role="alert" class="text-sm text-bad">{{ form.fields.value.readings }}</p>
      </template>
      <TextField v-if="signed && canCharge" v-model="amount" label="Charge for it, if any" inputmode="decimal" :error="form.fields.value.amount" />
      <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
      <UButton type="submit" :loading="form.busy.value">Swap</UButton>
    </form>
  </ModalDialog>
</template>
