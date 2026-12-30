<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { get, post } from '../../core/api'
import { formatDate, formatMoney, formatNumber } from '../../core/format'
import { can } from '../../core/session'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'

const props = defineProps<{ project: string }>()
const emit = defineEmits<{ close: [] }>()
interface Ready { billing: string; hasClient: boolean; hours: { title: string; hours: string; rate: string; amount: string }[]; noRate: string; price: string | null; billed: string; left: string | null; milestones: { id: string; name: string; amount: string; done: boolean; dueOn: string | null }[]; amount: string; costs: { id: string; date: string; title: string; from: string; cost: string; price: string }[] }
const client = useQueryClient()
const router = useRouter()
const form = useForm()
const until = ref('')
const by = ref('PERSON')
const amount = ref('')
const chosen = ref<string[]>([])
const costs = ref<string[]>([])
const { data, error } = useQuery({ queryKey: computed(() => ['list', 'bill', props.project, until.value]), queryFn: () => get<Ready>(`/api/projects/${props.project}/bill${until.value ? `?until=${until.value}` : ''}`), placeholderData: (old) => old })
watch(data, (d) => { chosen.value = d?.milestones.filter((m) => m.done).map((m) => m.id) ?? []; if (!amount.value) amount.value = d?.left ?? '' }, { immediate: true })
const problem = computed(() => {
  const d = data.value
  if (!d) return null
  if (!d.hasClient) return 'Choose the client of this project first.'
  if (d.billing === 'NONE' && !d.costs.length) return 'This project is not billed. Choose another way of billing first.'
  if (['PREPAID', 'MEASURED'].includes(d.billing) && !d.costs.length) return 'No costs are left to bill. Hours and quantities of this project are billed on their own page.'
  if (d.billing === 'FIXED' && d.price === null && !d.costs.length) return 'Enter the fixed price of this project first.'
  return null
})
/** Nothing for the work itself is ready, or it is billed in another way. */
const noWork = computed(() => !!data.value && (!['TIME', 'FIXED', 'MILESTONE'].includes(data.value.billing) || (data.value.billing === 'MILESTONE' ? !chosen.value.length : data.value.billing === 'FIXED' ? !Number(amount.value) : !data.value.hours.length)))
const nothing = computed(() => noWork.value && !costs.value.length)
const costSum = computed(() => (data.value?.costs ?? []).filter((c) => costs.value.includes(c.id)).reduce((sum, c) => sum + Number(c.price), 0))
async function bill() {
  let invoice = ''
  if (!(await form.submit(async () => { invoice = (await post<{ id: string }>(`/api/projects/${props.project}/bill`, { until: until.value || null, by: by.value, amount: data.value?.billing === 'FIXED' ? amount.value || null : null, milestones: chosen.value, costs: costs.value, onlyCosts: noWork.value })).id }))) return void client.invalidateQueries({ queryKey: ['list', 'bill'] })
  await client.invalidateQueries()
  toast('Draft invoice made')
  emit('close')
  if (can('accounting.invoice.view')) await router.push(`/r/accounting.invoice/${invoice}`)
}
</script>

<template>
  <ModalDialog title="Make an invoice" @close="emit('close')">
    <p v-if="error" role="alert" class="text-sm text-bad">{{ error.message }}</p>
    <USkeleton v-else-if="!data" class="h-40" aria-label="Loading" />
    <p v-else-if="problem" class="text-sm">{{ problem }}</p>
    <form v-else class="space-y-4 text-sm" novalidate @submit.prevent="bill">
      <template v-if="data.billing === 'TIME'">
        <div class="grid gap-4 sm:grid-cols-2">
          <FormField v-slot="x" label="Hours until"><input :id="x.id" v-model="until" type="date" class="input" /></FormField>
          <FormField v-slot="x" label="One line for each"><select :id="x.id" v-model="by" class="input"><option value="PERSON">Person</option><option value="TASK">Task</option><option value="ENTRY">Time entry</option></select></FormField>
        </div>
        <ul v-if="data.hours.length" class="divide-y divide-line border-y border-line">
          <li v-for="(h, i) in data.hours" :key="i" class="flex justify-between gap-3 py-2"><span class="min-w-0 break-words">{{ h.title }} <span class="block text-quiet">{{ formatNumber(h.hours) }} hours at {{ formatMoney(h.rate) }}</span></span><span class="tabular-nums">{{ formatMoney(h.amount) }}</span></li>
        </ul>
        <p v-else class="text-quiet">No approved hours are left to bill.</p>
        <p v-if="Number(data.noRate)" class="text-bad">{{ formatNumber(data.noRate) }} approved hours have no price and are left out. Add a rate, then correct those entries.</p>
      </template>
      <template v-else-if="data.billing === 'FIXED'">
        <p class="text-quiet">{{ formatMoney(data.billed) }} of {{ formatMoney(data.price) }} is on invoices already.</p>
        <FormField v-slot="x" label="Bill now, before tax" :error="form.fields.value.amount"><input :id="x.id" v-model="amount" class="input text-right tabular-nums" inputmode="decimal" :aria-invalid="x.invalid" :aria-describedby="x.describedby" /></FormField>
      </template>
      <template v-else-if="data.billing === 'MILESTONE'">
        <ul v-if="data.milestones.length" class="divide-y divide-line border-y border-line">
          <li v-for="m in data.milestones" :key="m.id"><label class="flex items-start gap-3 py-2" :class="!m.done && 'text-quiet'"><input v-model="chosen" type="checkbox" :value="m.id" :disabled="!m.done" /><span class="min-w-0 flex-1 break-words">{{ m.name }}<span class="block text-quiet">{{ m.done ? 'Done' : m.dueOn ? `Not done yet, due ${formatDate(m.dueOn)}` : 'Not done yet' }}</span></span><span class="tabular-nums">{{ formatMoney(m.amount) }}</span></label></li>
        </ul>
        <p v-else class="text-quiet">No milestone with an amount is left to bill. Mark a task as a milestone and fill in "Bill when done".</p>
      </template>
      <fieldset v-if="data.costs.length">
        <legend class="mb-1.5 font-medium">Costs the client pays</legend>
        <ul class="max-h-72 divide-y divide-line overflow-y-auto border-y border-line">
          <li v-for="c in data.costs" :key="c.id"><label class="flex items-start gap-3 py-2"><input v-model="costs" type="checkbox" :value="c.id" class="mt-0.5" /><span class="min-w-0 flex-1 break-words">{{ c.title }}<span class="block text-quiet">{{ formatDate(c.date) }}, {{ c.from }}<template v-if="Number(c.cost) !== Number(c.price)">, cost us {{ formatMoney(c.cost) }}</template></span></span><span class="tabular-nums">{{ formatMoney(c.price) }}</span></label></li>
        </ul>
        <p v-if="costs.length" class="mt-2 flex justify-between"><span>Costs together, before tax</span><span class="tabular-nums">{{ formatMoney(costSum) }}</span></p>
      </fieldset>
      <p v-if="data.billing === 'TIME' && data.hours.length" class="flex justify-between font-semibold"><span>Work together, before tax</span><span class="tabular-nums">{{ formatMoney(data.amount) }}</span></p>
      <p v-if="form.problem.value && !form.fields.value.amount" role="alert" class="text-bad">{{ form.problem.value }}</p>
      <UButton type="submit" :disabled="nothing || form.busy.value" :loading="form.busy.value">Make a draft invoice</UButton>
    </form>
  </ModalDialog>
</template>
