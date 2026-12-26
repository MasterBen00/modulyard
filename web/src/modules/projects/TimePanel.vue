<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { useRouter } from 'vue-router'
import { post } from '../../core/api'
import { formatNumber } from '../../core/format'
import type { Rec, RecordType } from '../../core/records/types'
import { can, me } from '../../core/session'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'
import { readHours } from './days'

const props = defineProps<{ type: RecordType; record: Rec }>()
const client = useQueryClient()
const router = useRouter()
const form = useForm()
const approved = computed(() => props.record.values.state === 'APPROVED')
const may = computed(() => approved.value && can('projects.time.create') && (props.record.values.userId === me.value?.userId || can('projects.time.approve')))
const later = useQuery({ queryKey: computed(() => ['list', 'corrections', props.record.id]), enabled: computed(() => approved.value || props.record.values.state === 'CORRECTED'),
  queryFn: () => post<{ rows: Rec[] }>('/api/records/projects.time/find', { filters: [{ field: 'correctsId', operator: 'is', value: props.record.id }], size: 5 }) })
const open = ref(false)
const values = ref({ date: '', hours: '', note: '', notBillable: false })
function start() {
  const v = props.record.values
  values.value = { date: v.date as string, hours: formatNumber(v.hours as string), note: (v.note as string) ?? '', notBillable: !!v.notBillable }
  open.value = true
}
async function correct() {
  let id = ''
  if (!(await form.submit(async () => { id = (await post<{ id: string }>(`/api/projects/time/${props.record.id}/correct`, { ...values.value, hours: readHours(values.value.hours) ?? values.value.hours })).id }))) return
  open.value = false
  toast('Sent for approval')
  await client.invalidateQueries()
  await router.push(`/r/projects.time/${id}`)
}
</script>

<template>
  <section v-if="later.data.value?.rows.length || may" class="panel p-4 text-sm" aria-label="Correction">
    <h2 class="font-semibold">Correction</h2>
    <template v-if="later.data.value?.rows.length"><p v-for="r in later.data.value.rows" :key="r.id" class="mt-2"><RouterLink :to="`/r/projects.time/${r.id}`" class="link">{{ formatNumber(r.values.hours as string) }} hours instead</RouterLink> <span class="text-quiet">{{ r.values.state === 'APPROVED' || r.values.state === 'CORRECTED' ? 'took its place' : 'when it is approved' }}</span></p></template>
    <template v-else><p class="mt-1 text-quiet">Is something wrong? The entry stays, and a corrected one takes its place after approval.</p><UButton class="mt-3" color="neutral" variant="outline" @click="start">Correct this entry</UButton></template>
  </section>
  <ModalDialog v-if="open" title="Correct this entry" @close="open = false">
    <form class="space-y-4" novalidate @submit.prevent="correct">
      <FormField v-slot="x" label="Hours" :error="form.fields.value.hours" help="Use 0 when nothing was worked."><input :id="x.id" v-model="values.hours" class="input text-right tabular-nums" inputmode="decimal" :aria-invalid="x.invalid" :aria-describedby="x.describedby" /></FormField>
      <FormField v-slot="x" label="Date" :error="form.fields.value.date"><input :id="x.id" v-model="values.date" type="date" class="input" :aria-invalid="x.invalid" :aria-describedby="x.describedby" /></FormField>
      <FormField v-slot="x" label="What was done"><textarea :id="x.id" v-model="values.note" class="input min-h-20" /></FormField>
      <label class="flex items-center gap-2.5 text-sm font-medium"><input v-model="values.notBillable" type="checkbox" />Not billable</label>
      <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
      <UButton type="submit" :disabled="form.busy.value">Send for approval</UButton>
    </form>
  </ModalDialog>
</template>
