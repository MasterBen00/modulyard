<script setup lang="ts">
import { ref } from 'vue'
import { useRouter } from 'vue-router'
import { get, post, put } from '../../core/api'
import { formatMoney, today } from '../../core/format'
import type { Rec, RecordType } from '../../core/records/types'
import { can, company } from '../../core/session'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { attempt, toast } from '../../core/ui/toast'
import { contractKinds, plus, useRefresh, wageKinds } from './hr'

const props = defineProps<{ type: RecordType; record: Rec }>()
const router = useRouter()
const refresh = useRefresh()
const form = useForm()
const base = `/api/hr/contracts/${props.record.id}`
interface Wage { amount: string | null; currency: string | null }
const wage = ref<Wage | null>(null)
const show = () => attempt(async () => { wage.value = await get<Wage>(`${base}/wage`) })
const editing = ref(false)
const amount = ref('')
async function edit() {
  if (!wage.value && !(await show())) return
  amount.value = wage.value?.amount ?? ''
  form.problem.value = ''
  form.fields.value = {}
  editing.value = true
}
async function save() {
  if (!(await form.submit(() => put(`${base}/wage`, { amount: amount.value || null })))) return
  toast('Saved')
  editing.value = false
  await show()
  await refresh()
}
const next = ref<{ startsOn: string; kind: string; wageKind: string; amount: string; note: string } | null>(null)
function terms() {
  form.problem.value = ''
  form.fields.value = {}
  const from = props.record.values.startsOn as string
  next.value = { startsOn: from >= today() ? plus(from, 1) : today(), kind: props.record.values.kind as string, wageKind: props.record.values.wageKind as string, amount: '', note: '' }
}
async function renew() {
  let made: { id: string } | undefined
  if (!(await form.submit(async () => { made = await post(`${base}/new-terms`, { ...next.value, amount: next.value!.amount || null, note: next.value!.note || null }) }))) return
  toast('The new contract is ready')
  next.value = null
  await refresh()
  await router.push(`/r/hr.contract/${made!.id}`)
}
</script>

<template>
  <section v-if="can('hr.salary.view')" class="panel p-5 text-sm" aria-label="Wage">
    <div class="flex items-center justify-between gap-2">
      <h2 class="flex items-center gap-2 font-semibold"><UIcon name="i-lucide-lock" class="size-4 text-quiet" />Wage</h2>
      <span class="flex gap-1"><UButton v-if="!wage" size="sm" color="neutral" variant="outline" @click="show">Show</UButton><UButton v-if="can('hr.salary.edit') && !record.archived" size="sm" color="neutral" variant="outline" @click="edit">Change</UButton></span>
    </div>
    <p v-if="wage" class="mt-3 text-base font-semibold tabular-nums">{{ wage.amount ? `${formatMoney(wage.amount, wage.currency!)} ${wageKinds[record.values.wageKind as string]}` : 'Not filled in' }}</p>
    <p class="mt-2 text-quiet">Each look is written down, and the employee can see it.</p>
  </section>
  <section v-if="type.canEdit && type.canCreate && !record.archived" class="panel p-5 text-sm" aria-label="New terms">
    <h2 class="font-semibold">A raise or other terms</h2>
    <p class="mt-1 mb-3 text-quiet">This contract ends the day before, and a new one follows. Older pay stays easy to explain.</p>
    <UButton color="neutral" variant="outline" icon="i-lucide-file-plus-2" @click="terms">New terms</UButton>
  </section>
  <ModalDialog v-if="editing" title="Wage" @close="editing = false">
    <form class="space-y-4" novalidate autocomplete="off" @submit.prevent="save">
      <TextField v-model="amount" :label="`${company?.currencyCode} ${wageKinds[record.values.wageKind as string]}, before anything is taken off`" inputmode="decimal" :error="form.fields.value.amount" />
      <p class="text-sm text-quiet">Use this to fill in or correct the wage. For a raise, use "New terms".</p>
      <p v-if="form.problem.value && !form.fields.value.amount" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
      <UButton type="submit" :loading="form.busy.value">Save</UButton>
    </form>
  </ModalDialog>
  <ModalDialog v-if="next" title="New terms" @close="next = null">
    <form class="space-y-4" novalidate autocomplete="off" @submit.prevent="renew">
      <TextField v-model="next.startsOn" label="From" type="date" :error="form.fields.value.startsOn" />
      <FormField v-slot="x" label="Kind"><select :id="x.id" v-model="next.kind" class="input"><option v-for="(title, k) in contractKinds" :key="k" :value="k">{{ title }}</option></select></FormField>
      <FormField v-slot="x" label="Wage is agreed for"><select :id="x.id" v-model="next.wageKind" class="input"><option v-for="(title, k) in wageKinds" :key="k" :value="k">{{ title.charAt(0).toUpperCase() + title.slice(1) }}</option></select></FormField>
      <TextField v-if="can('hr.salary.edit')" v-model="next.amount" :label="`New wage, ${company?.currencyCode}`" inputmode="decimal" :error="form.fields.value.amount" />
      <TextField v-model="next.note" label="Note" />
      <p v-if="form.problem.value" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
      <UButton type="submit" :loading="form.busy.value">Make the new contract</UButton>
    </form>
  </ModalDialog>
</template>
