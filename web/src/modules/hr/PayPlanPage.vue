<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { useRoute } from 'vue-router'
import { get, put } from '../../core/api'
import { formatDate, formatMoney } from '../../core/format'
import { can } from '../../core/session'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import PageHeader from '../../core/ui/PageHeader.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'

interface Person { contractId: string; employeeId: string; name: string; position: string | null; now: string | null; planned: string | null; why: string | null; band: string | null; lowest: string | null; highest: string | null; own: boolean }
interface Plan { name: string; startsOn: string; state: string; budget: string | null; used: string; now: string; currency: string; people: Person[] }
const id = useRoute().params.id as string
const client = useQueryClient()
const { data, error } = useQuery({ queryKey: ['hr', 'pay-plan', id], queryFn: () => get<Plan>(`/api/hr/pay-plans/${id}`) })
const over = computed(() => !!data.value?.budget && Number(data.value.used) > Number(data.value.budget))
const percent = (p: Person) => (p.now && p.planned ? `${((Number(p.planned) / Number(p.now) - 1) * 100).toFixed(1)}%` : '')
function place(p: Person) {
  const pay = Number(p.planned ?? p.now)
  if (!p.band || !p.lowest || !p.highest || !pay) return null
  return pay < Number(p.lowest) ? { text: 'Below the band', bad: true } : pay > Number(p.highest) ? { text: 'Above the band', bad: true } : { text: 'In the band', bad: false }
}
const form = useForm()
const editing = ref<Person | null>(null)
const amount = ref('')
const why = ref('')
function open(p: Person) {
  form.problem.value = ''
  form.fields.value = {}
  amount.value = p.planned ?? p.now ?? ''
  why.value = p.why ?? ''
  editing.value = p
}
async function save(remove = false) {
  if (!(await form.submit(() => put(`/api/hr/pay-plans/${id}/contracts/${editing.value!.contractId}`, { amount: remove ? null : amount.value || null, why: why.value || null })))) return
  toast('Saved')
  editing.value = null
  await client.invalidateQueries({ queryKey: ['hr', 'pay-plan', id] })
}
</script>

<template>
  <PageHeader :title="data?.name ?? 'Pay plan'" :back="{ to: `/r/hr.pay_plan/${id}`, title: 'Pay plan' }" />
  <p v-if="error" role="alert" class="text-bad">{{ error.message }}</p>
  <USkeleton v-else-if="!data" class="h-96 rounded-xl" aria-label="Loading" />
  <p v-else-if="data.state !== 'OPEN'" class="panel p-6 text-sm">This plan was carried out. The new pay is in the contracts.</p>
  <template v-else>
    <dl class="mb-5 grid gap-3 sm:grid-cols-3">
      <div class="panel p-4"><dt class="text-sm text-quiet">Pay each month now</dt><dd class="mt-1 text-xl font-semibold tabular-nums">{{ formatMoney(data.now, data.currency) }}</dd></div>
      <div class="panel p-4"><dt class="text-sm text-quiet">Raises planned</dt><dd class="mt-1 text-xl font-semibold tabular-nums" :class="over && 'text-bad'">{{ formatMoney(data.used, data.currency) }}</dd><dd v-if="over" class="text-sm text-bad">More than the budget</dd></div>
      <div class="panel p-4"><dt class="text-sm text-quiet">Budget</dt><dd class="mt-1 text-xl font-semibold tabular-nums">{{ data.budget ? formatMoney(data.budget, data.currency) : 'No limit' }}</dd></div>
    </dl>
    <p class="mb-3 text-sm text-quiet">People with a monthly wage whose contract runs on {{ formatDate(data.startsOn) }}. That you looked at their pay is kept in the log.</p>
    <div class="panel overflow-x-auto">
      <table class="table">
        <thead><tr><th scope="col">Person</th><th scope="col">Pay band</th><th scope="col" class="text-right">Now</th><th scope="col" class="text-right">Planned</th><th scope="col" class="text-right">Raise</th><th scope="col"><span class="sr-only">Change</span></th></tr></thead>
        <tbody>
          <tr v-for="p in data.people" :key="p.contractId">
            <th scope="row" class="text-left font-medium">{{ p.name }}<span class="block text-sm font-normal text-quiet">{{ p.position }}</span></th>
            <td><template v-if="p.band">{{ p.band }}<span class="block text-sm text-quiet">{{ formatMoney(p.lowest, data.currency) }} to {{ formatMoney(p.highest, data.currency) }}</span><span v-if="place(p)" class="block text-sm" :class="place(p)!.bad ? 'text-bad' : 'text-quiet'">{{ place(p)!.text }}</span></template><span v-else class="text-quiet">None</span></td>
            <td class="text-right whitespace-nowrap tabular-nums">{{ p.now ? formatMoney(p.now, data.currency) : 'Not entered' }}</td>
            <td class="text-right whitespace-nowrap tabular-nums">{{ p.planned ? formatMoney(p.planned, data.currency) : '' }}<span v-if="p.why" class="block max-w-60 text-sm whitespace-normal text-quiet">{{ p.why }}</span></td>
            <td class="text-right whitespace-nowrap tabular-nums">{{ percent(p) }}</td>
            <td class="text-right"><span v-if="p.own" class="text-sm text-quiet">Planned by somebody else</span><UButton v-else-if="can('hr.salary.edit') && p.now" size="sm" color="neutral" variant="outline" :aria-label="`Plan the pay of ${p.name}`" @click="open(p)">Plan</UButton></td>
          </tr>
          <tr v-if="!data.people.length"><td colspan="6" class="text-quiet">Nobody has a monthly contract on that day.</td></tr>
        </tbody>
      </table>
    </div>
    <ModalDialog v-if="editing" :title="`New pay of ${editing.name}`" @close="editing = null">
      <form class="space-y-4" novalidate @submit.prevent="save()">
        <FormField v-slot="x" label="New pay each month" required :error="form.fields.value.amount"><input :id="x.id" v-model="amount" class="input" inputmode="decimal" :aria-invalid="x.invalid" :aria-describedby="x.describedby" /></FormField>
        <TextField v-model="why" label="Why" maxlength="300" :error="form.fields.value.why" />
        <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
        <div class="flex gap-2"><UButton type="submit" :loading="form.busy.value">Save</UButton><UButton v-if="editing.planned" color="neutral" variant="outline" :disabled="form.busy.value" @click="save(true)">No raise</UButton></div>
      </form>
    </ModalDialog>
  </template>
</template>
