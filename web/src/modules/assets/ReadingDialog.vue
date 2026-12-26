<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { ref } from 'vue'
import { get, post } from '../../core/api'
import { formatDate, formatNumber, today } from '../../core/format'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'
import { orNull, useRefresh, type MeterView } from './kit'

const props = defineProps<{ meter: MeterView }>()
const emit = defineEmits<{ close: [] }>()
interface Reading { id: string; date: string; value: string; total: string; reset: string | null; reason: string | null; person: string | null }
const { data: before } = useQuery({ queryKey: ['side', 'assets.meter', props.meter.id, 'readings'], queryFn: () => get<Reading[]>(`/api/assets/meters/${props.meter.id}/readings`) })
const refresh = useRefresh()
const form = useForm()
const value = ref('')
const date = ref(today())
const reset = ref('')
const reason = ref('')
async function save() {
  let orders: string[] = []
  const ok = await form.submit(async () => { orders = (await post<{ orders: string[] }>(`/api/assets/meters/${props.meter.id}/readings`, { value: orNull(value.value), date: orNull(date.value), reset: orNull(reset.value), reason: reset.value ? orNull(reason.value) : null })).orders })
  if (!ok) return
  toast(orders.length ? `Saved. Maintenance is due now: ${orders.join(', ')}` : 'Saved')
  await refresh()
  emit('close')
}
</script>

<template>
  <ModalDialog :title="`Read ${meter.name}`" @close="emit('close')">
    <form class="space-y-4" novalidate @submit.prevent="save">
      <div class="grid gap-4 sm:grid-cols-2">
        <TextField v-model="value" :label="`It shows, in ${meter.unit}`" inputmode="decimal" :error="form.fields.value.value" :help="meter.reading ? `Last time ${formatNumber(meter.reading)}` : undefined" autofocus />
        <TextField v-model="date" label="Date" type="date" :max="today()" :error="form.fields.value.date" />
      </div>
      <FormField v-if="meter.reading" v-slot="x" label="Is it lower than before?" :error="form.fields.value.reset"><select :id="x.id" v-model="reset" class="input"><option value="">No, a normal reading</option><option value="RESTARTED">Yes, the meter was replaced or began again</option><option value="MISTAKE">Yes, the reading before was wrong</option></select></FormField>
      <TextField v-if="reset" v-model="reason" label="Why" required :error="form.fields.value.reason" />
      <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
      <UButton type="submit" :loading="form.busy.value">Save reading</UButton>
    </form>
    <div v-if="before?.length" class="mt-5 border-t border-line pt-4 text-sm">
      <h3 class="font-medium">Earlier readings</h3>
      <ul class="mt-2 max-h-48 space-y-1.5 overflow-y-auto"><li v-for="r in before" :key="r.id" class="flex justify-between gap-3"><span class="min-w-0"><span class="text-quiet">{{ formatDate(r.date) }}</span><span v-if="r.reset" class="block break-words">{{ r.reset === 'MISTAKE' ? 'Corrected' : 'Began again' }}: {{ r.reason }}</span></span><span class="shrink-0 tabular-nums">{{ formatNumber(r.value) }} {{ meter.unit }}</span></li></ul>
    </div>
  </ModalDialog>
</template>
