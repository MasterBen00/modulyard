<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { get, post, put } from '../../core/api'
import { formatMoney, today } from '../../core/format'
import LinkInput from '../../core/records/LinkInput.vue'
import { can, company } from '../../core/session'
import FormField from '../../core/ui/FormField.vue'
import PageHeader from '../../core/ui/PageHeader.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'
import { useRefresh, type Detail } from './hr'
import ReceiptList from './ReceiptList.vue'

interface Line { id?: string; date: string; kindId: string; kindIdLabel?: string; description: string; amount: string; projectId?: string | null; projectIdLabel?: string }
const fresh = (): Line => ({ date: today(), kindId: '', description: '', amount: '' })
const route = useRoute()
const router = useRouter()
const refresh = useRefresh()
const form = useForm()
const id = computed(() => (route.params.id === 'new' ? '' : (route.params.id as string)))
const { data, error } = useQuery({ queryKey: computed(() => ['hr', 'request', id.value]), queryFn: () => get<Detail>(`/api/hr/requests/hr.claim/${id.value}`), enabled: computed(() => !!id.value), retry: false })
const name = ref('')
const lines = ref<Line[]>([fresh()])
let read = ''
watch(data, (d) => {
  // What is being typed stays when only a receipt was added.
  if (!d || read === id.value) return
  read = id.value
  if (!['DRAFT', 'REFUSED'].includes(d.values.state as string)) return void router.replace(`/r/hr.claim/${id.value}`)
  name.value = d.values.name as string
  lines.value = JSON.parse(JSON.stringify(d.values.lines)) as Line[]
}, { immediate: true })
const problem = (row: number, name: string) => form.fields.value[`lines.${row}.${name}`]
const total = computed(() => lines.value.reduce((sum, l) => sum + (Number(l.amount) || 0), 0))
const body = () => ({ name: name.value || null, lines: lines.value.map((l) => ({ id: l.id, date: l.date || null, kindId: l.kindId || null, description: l.description || null, amount: l.amount || null, ...(l.projectId && { projectId: l.projectId }) })) })
async function keep() {
  if (id.value) return void (await put(`/api/hr/me/claims/${id.value}`, body()))
  const made = await post<{ id: string }>('/api/hr/me/claims', body())
  read = made.id
  await router.replace(`/hr/claim/${made.id}`)
}
async function save() {
  if (await form.submit(keep)) { toast('Saved. Add the receipts, then send it.'); await refresh() }
}
async function send() {
  if (!(await form.submit(async () => { await keep(); await post(`/api/hr/claims/${id.value}/submit`) }))) return void refresh()
  toast('Sent for approval')
  await refresh()
  await router.push('/hr/me')
}
</script>

<template>
  <PageHeader :title="id ? 'Expense claim' : 'New expense claim'" :back="{ to: '/hr/me', title: 'My HR' }">
    <UButton color="neutral" variant="outline" :disabled="form.busy.value" @click="save">Save as draft</UButton>
    <UButton :loading="form.busy.value" @click="send">Send for approval</UButton>
  </PageHeader>
  <p v-if="error" role="alert" class="panel p-5 text-bad">{{ error.message }}</p>
  <div v-else class="grid grid-cols-1 items-start gap-6 xl:grid-cols-[minmax(0,1fr)_23rem]">
    <form class="panel min-w-0 space-y-5 p-5 sm:p-6" novalidate @submit.prevent="save">
      <UAlert v-if="data?.values.state === 'REFUSED'" color="warning" variant="subtle" icon="i-lucide-message-square-warning" title="This was not approved" :description="String(data.values.decisionNote ?? '')" />
      <p v-if="form.problem.value" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
      <TextField v-model="name" label="What was it for?" required maxlength="200" :error="form.fields.value.name" placeholder="Visit to a customer" />
      <fieldset class="min-w-0 space-y-3">
        <legend class="mb-2 text-sm font-medium">What did you pay?</legend>
        <p v-if="form.fields.value.lines" class="text-sm text-bad">{{ form.fields.value.lines }}</p>
        <div v-for="(l, i) in lines" :key="i" role="group" :aria-label="`Expense ${i + 1}`" class="relative grid grid-cols-1 gap-4 rounded-lg border border-line bg-raised/30 p-4 sm:grid-cols-2" :class="lines.length > 1 && 'pr-13'">
          <TextField v-model="l.date" label="Date" type="date" :max="today()" :error="problem(i, 'date')" />
          <FormField v-slot="x" label="Kind" :error="problem(i, 'kindId')"><LinkInput :id="x.id" v-model="l.kindId" link-to="hr.claim_kind" :label="l.kindIdLabel" :invalid="x.invalid" :describedby="x.describedby" @picked="l.kindIdLabel = $event?.label" /></FormField>
          <TextField v-model="l.description" label="What" maxlength="300" :error="problem(i, 'description')" />
          <TextField v-model="l.amount" :label="`Amount, ${company?.currencyCode}`" inputmode="decimal" :error="problem(i, 'amount')" />
          <FormField v-if="can('projects.project.view')" v-slot="x" label="For project" class="sm:col-span-2" help="Only when it is for one. It then counts as its cost."><LinkInput :id="x.id" :model-value="l.projectId ?? null" @update:model-value="l.projectId = $event" link-to="projects.project" :label="l.projectIdLabel" :invalid="x.invalid" :describedby="x.describedby" @picked="l.projectIdLabel = $event?.label" /></FormField>
          <UButton v-if="lines.length > 1" class="absolute top-2 right-2" color="neutral" variant="ghost" icon="i-lucide-trash-2" :aria-label="`Remove expense ${i + 1}`" @click="lines.splice(i, 1)" />
        </div>
        <UButton color="neutral" variant="outline" icon="i-lucide-plus" @click="lines.push(fresh())">Add another</UButton>
      </fieldset>
      <p class="text-right text-sm">Total <strong class="ml-2 text-base font-semibold tabular-nums">{{ formatMoney(total, company?.currencyCode) }}</strong></p>
    </form>
    <ReceiptList v-if="id && data" :claim="id" :receipts="data.receipts" change :error="form.fields.value.receipts" />
    <section v-else class="panel p-5 text-sm text-quiet" aria-label="Receipts">Save the claim as a draft first. Then you can add photos of your receipts here.</section>
  </div>
</template>
