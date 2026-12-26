<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get, post } from '../../core/api'
import { formatDate } from '../../core/format'
import type { Rec, RecordType } from '../../core/records/types'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'
import ProofPanel from './ProofPanel.vue'
import { useRefresh } from './kit'

const props = defineProps<{ type: RecordType; record: Rec }>()
interface Period { number: string | null; validFrom: string | null; validUntil: string | null; proofId: string | null; proof: string | null; person: string; at: string }
const { data } = useQuery({ queryKey: computed(() => ['side', props.type.key, props.record.id, 'periods', props.record.version]), queryFn: () => get<{ daysLeft: number | null; canRenew: boolean; periods: Period[] }>(`/api/risk/licences/${props.record.id}`) })
const refresh = useRefresh()
const form = useForm()
const open = ref(false)
const number = ref(''), from = ref(''), until = ref('')
const file = ref<File | null>(null)
function start() {
  number.value = String(props.record.values.number ?? '')
  until.value = ''
  file.value = null
  const end = props.record.values.validUntil as string | null
  from.value = end ? new Date(Date.parse(`${end}T00:00:00Z`) + 86_400_000).toISOString().slice(0, 10) : ''
  open.value = true
}
async function save() {
  const body = new FormData()
  if (file.value) body.append('file', file.value)
  if (number.value) body.append('number', number.value)
  if (from.value) body.append('validFrom', from.value)
  if (until.value) body.append('validUntil', until.value)
  if (!(await form.submit(() => post(`/api/risk/licences/${props.record.id}/renew`, body)))) return
  toast('Renewed')
  open.value = false
  await refresh()
}
const words = (n: number) => (n < 0 ? `Ended ${-n} ${n === -1 ? 'day' : 'days'} ago` : n === 0 ? 'Ends today' : `${n} ${n === 1 ? 'day' : 'days'} left`)
</script>

<template>
  <section v-if="data" class="panel space-y-3 p-4 text-sm" aria-label="Renewal">
    <h2 class="font-semibold">Renewal</h2>
    <p v-if="data.daysLeft !== null" class="text-lg font-semibold" :class="data.daysLeft < 0 ? 'text-bad' : ''">{{ words(data.daysLeft) }}</p>
    <p v-else class="text-quiet">It has no end.</p>
    <UButton v-if="data.canRenew" icon="i-lucide-refresh-cw" @click="start">Renew</UButton>
    <ul v-if="data.periods.length" class="space-y-2 border-t border-line pt-3"><li v-for="(p, i) in data.periods" :key="i">{{ p.validFrom ? formatDate(p.validFrom) : '…' }} to {{ p.validUntil ? formatDate(p.validUntil) : 'no end' }}<span class="block text-xs text-quiet">{{ [p.number, p.proofId ? p.person : null].filter(Boolean).join(', ') }}<template v-if="p.proofId"> · <a class="link" :href="`/api/risk/proof/${p.proofId}?preview=true`" target="_blank" rel="noopener">{{ p.proof }}</a></template></span></li></ul>
  </section>
  <ProofPanel :type :record />
  <ModalDialog v-if="open" title="Renew" @close="open = false">
    <form class="space-y-4" novalidate @submit.prevent="save">
      <TextField v-model="number" label="Its number" :error="form.fields.value.number" />
      <div class="grid grid-cols-1 gap-4 sm:grid-cols-2"><TextField v-model="from" label="Valid from" type="date" required :error="form.fields.value.validFrom" /><TextField v-model="until" label="Valid until" type="date" :error="form.fields.value.validUntil" help="Empty when it has no end." /></div>
      <FormField v-slot="x" label="The new paper" required :error="form.fields.value.file"><input :id="x.id" type="file" class="input" accept=".pdf,.png,.jpg,.jpeg,.webp,.docx,.xlsx" @change="file = ($event.target as HTMLInputElement).files?.[0] ?? null" /></FormField>
      <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
      <UButton type="submit" :loading="form.busy.value" :disabled="!file">Renew</UButton>
    </form>
  </ModalDialog>
</template>
