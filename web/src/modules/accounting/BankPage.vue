<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { get, post, Problem } from '../../core/api'
import { formatDate, formatMoney } from '../../core/format'
import LinkInput from '../../core/records/LinkInput.vue'
import type { Rec } from '../../core/records/types'
import FileButton from '../../core/ui/FileButton.vue'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import PageHeader from '../../core/ui/PageHeader.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { attempt, toast } from '../../core/ui/toast'
import BankFeed from './BankFeed.vue'

interface Suggestion { type: string; id: string; number: string; about: string; date: string }
interface Before { accountId: string; account: string; taxGroupId: string | null; tax: string | null; times: number }
interface Line { id: string; date: string; description: string; reference: string | null; amount: string; suggestions: Suggestion[]; before: Before[] }
interface View { currency: string | null; books: string; statement: string; lines: Line[]; waiting: number; entries: { id: string; date: string; number: string; description: string; amount: string }[]; done: Line[] }
interface StatementPreview { currency: string; transactions: number; from: string; to: string; inflow: string; outflow: string }
const route = useRoute()
const router = useRouter()
const client = useQueryClient()
const accounts = useQuery({ queryKey: ['list', 'banks'], queryFn: () => post<{ rows: Rec[] }>('/api/records/accounting.account/find', { filters: [{ field: 'kind', operator: 'is', value: 'BANK' }], size: 100 }) })
const account = computed({ get: () => (route.query.account as string | undefined) ?? '', set: (id) => void router.replace({ query: { account: id } }) })
watch(() => accounts.data.value?.rows, (rows) => { if (rows?.length && !account.value) account.value = (rows.find((r) => r.values.role === 'BANK') ?? rows[0]!).id }, { immediate: true })
const { data, error } = useQuery({ queryKey: computed(() => ['list', 'bank', account.value]), queryFn: () => get<View>(`/api/accounting/bank/${account.value}`), enabled: computed(() => !!account.value) })

const money = (amount: string) => formatMoney(amount, data.value?.currency ?? undefined)

const busy = ref(false)
const preview = ref<{ account: string; file: File; summary: StatementPreview } | null>(null)
watch(account, () => { preview.value = null })
async function doing(work: () => Promise<unknown>, done?: string) {
  busy.value = true
  if (await attempt(work, done)) await client.invalidateQueries({ queryKey: ['list'] })
  busy.value = false
}
async function upload(event: Event) {
  const input = event.target as HTMLInputElement
  const file = input.files?.[0]
  input.value = ''
  if (!file) return
  const target = account.value
  const body = new FormData()
  body.append('file', file)
  busy.value = true
  try {
    const summary = await post<StatementPreview>(`/api/accounting/bank/${target}/preview`, body)
    if (account.value === target) preview.value = { account: target, file, summary }
  } catch (error) {
    toast(error instanceof Problem ? error.fields.file || error.message : 'Could not review the statement.', true)
  } finally {
    busy.value = false
  }
}
async function importStatement() {
  const reviewed = preview.value
  if (!reviewed || busy.value || reviewed.account !== account.value) return
  const body = new FormData()
  body.append('file', reviewed.file)
  await doing(async () => {
    const { added, known } = await post<{ added: number; known: number }>(`/api/accounting/bank/${reviewed.account}/import`, body)
    preview.value = null
    toast(`Added ${added} lines${known ? `. ${known} were already here` : ''}`)
  })
}
const match = (line: Line, s: Suggestion) => doing(() => post(`/api/accounting/bank/lines/${line.id}/match`, { type: s.type, id: s.id }), 'Matched')
const explain = (s: Suggestion) => (s.type === 'accounting.entry' ? `${s.number}, ${s.about}` : `${s.type === 'accounting.invoice' ? 'Payment of' : 'Pay'} ${s.number}, ${s.about}`)

const again = (line: Line, b: Before) => doing(() => post(`/api/accounting/bank/lines/${line.id}/record`, { accountId: b.accountId, description: line.description, taxGroupId: b.taxGroupId }), 'Recorded and matched')
const like = (b: Before) => `${b.account}${b.tax ? `, with ${b.tax}` : ''}, like ${b.times === 1 ? 'last time' : `${b.times} times before`}`

const recording = ref<Line | null>(null)
const form = useForm()
const text = ref('')
const other = ref<string | null>(null)
const tax = ref<string | null>(null)
function open(line: Line) { recording.value = line; text.value = line.description; other.value = tax.value = null; form.fields.value = {}; form.problem.value = '' }
async function save() {
  if (!(await form.submit(() => post(`/api/accounting/bank/lines/${recording.value!.id}/record`, { accountId: other.value, description: text.value, taxGroupId: tax.value })))) return
  recording.value = null
  toast('Recorded and matched')
  await client.invalidateQueries({ queryKey: ['list'] })
}
</script>

<template>
  <PageHeader title="Bank matching" note="Bring in a bank statement and match each line to your books.">
    <FileButton v-if="account" label="Import a statement" main accept=".csv,.xlsx,.xml,.sta,.mt940,.940,.txt,.ofx,.qfx" :busy @change="upload" />
  </PageHeader>
  <UEmpty v-if="accounts.data.value?.rows.length === 0" icon="i-lucide-landmark" title="No bank accounts yet" description="Set up accounting first, or add an account of the kind Cash and bank." class="max-w-3xl" />
  <template v-else>
    <FormField v-slot="x" class="mb-6 max-w-xs" label="Account"><select :id="x.id" v-model="account" class="input"><option v-for="a in accounts.data.value?.rows" :key="a.id" :value="a.id">{{ a.values.name }}</option></select></FormField>
    <p v-if="error" role="alert" class="text-bad">{{ error.message }}</p>
    <template v-if="data">
      <BankFeed :account />
      <dl class="panel mb-6 grid divide-line text-sm max-sm:divide-y sm:grid-cols-2 sm:divide-x">
        <div class="p-4"><dt class="text-quiet">Balance in your books</dt><dd class="mt-1 text-xl font-semibold tabular-nums">{{ money(data.books) }}</dd></div>
        <div class="p-4"><dt class="text-quiet">The bank should say</dt><dd class="mt-1 text-xl font-semibold tabular-nums">{{ money(data.statement) }}</dd><dd class="mt-1 text-quiet">If your statement shows something else, a line is missing.</dd></div>
      </dl>
      <section class="mb-8" aria-label="To match">
        <h2 class="mb-3 font-semibold">To match<span v-if="data.waiting" class="font-normal text-quiet"> ({{ data.waiting }})</span></h2>
        <p v-if="!data.lines.length" class="panel p-5 text-sm text-quiet">Every line is matched. Import the file your bank gives you: CAMT.053, MT940 or OFX. A table works too, with the columns Date, Description and Amount, or Money in and Money out.</p>
        <ul v-else class="panel divide-y divide-line text-sm">
          <li v-for="l in data.lines" :key="l.id" class="grid gap-3 p-4 lg:grid-cols-[minmax(0,1fr)_minmax(0,1.4fr)]" :aria-label="l.description">
            <div class="flex items-baseline justify-between gap-4"><span class="min-w-0 break-words"><span class="font-medium">{{ l.description }}</span><span class="block text-quiet">{{ formatDate(l.date) }}{{ l.reference ? `, ${l.reference}` : '' }}</span></span><span class="shrink-0 font-medium tabular-nums">{{ money(l.amount) }}</span></div>
            <div class="flex flex-wrap items-start gap-2">
              <UButton v-for="s in l.suggestions" :key="s.id" :disabled="busy" icon="i-lucide-check" class="max-w-full" :ui="{ label: 'truncate' }" @click="match(l, s)">{{ explain(s) }}</UButton>
              <UButton v-for="b in l.before" :key="b.accountId" color="neutral" variant="outline" :disabled="busy" icon="i-lucide-history" class="max-w-full" :ui="{ label: 'truncate' }" @click="again(l, b)">{{ like(b) }}</UButton>
              <UButton color="neutral" variant="outline" :disabled="busy" @click="open(l)">Something else</UButton>
              <UButton color="neutral" variant="ghost" :disabled="busy" @click="doing(() => post(`/api/accounting/bank/lines/${l.id}/leave-out`), 'Left out')">Leave out</UButton>
            </div>
          </li>
        </ul>
      </section>
      <section v-if="data.entries.length" class="mb-8" aria-label="In your books only">
        <h2 class="mb-3 font-semibold">In your books, but not on the statement yet</h2>
        <div class="panel overflow-x-auto"><table class="table"><thead><tr><th>Date</th><th>Entry</th><th>Description</th><th class="text-right">Amount</th></tr></thead>
          <tbody><tr v-for="e in data.entries" :key="e.id"><td class="whitespace-nowrap">{{ formatDate(e.date) }}</td><td class="whitespace-nowrap"><RouterLink :to="`/r/accounting.entry/${e.id}`" class="link">{{ e.number }}</RouterLink></td><td>{{ e.description }}</td><td class="text-right tabular-nums">{{ money(e.amount) }}</td></tr></tbody></table></div>
      </section>
      <section v-if="data.done.length" aria-label="Matched lately">
        <h2 class="mb-3 font-semibold">Matched lately</h2>
        <ul class="panel divide-y divide-line text-sm"><li v-for="l in data.done" :key="l.id" class="flex flex-wrap items-baseline justify-between gap-3 px-4 py-3"><span class="min-w-0">{{ l.description }} <span class="text-quiet">{{ formatDate(l.date) }}</span></span><span class="tabular-nums">{{ money(l.amount) }} <button type="button" class="link ml-2" :disabled="busy" :aria-label="`Undo ${l.description}`" @click="doing(() => post(`/api/accounting/bank/lines/${l.id}/unmatch`), 'Match undone')">Undo</button></span></li></ul>
      </section>
    </template>
  </template>
  <ModalDialog v-if="preview" title="Review bank statement" @close="preview = null">
    <p class="break-all text-sm font-medium">{{ preview.file.name }}</p>
    <dl class="my-4 grid grid-cols-2 gap-3 text-sm">
      <div><dt class="text-quiet">Transactions in file</dt><dd>{{ preview.summary.transactions }}</dd></div>
      <div><dt class="text-quiet">Dates</dt><dd>{{ formatDate(preview.summary.from) }} – {{ formatDate(preview.summary.to) }}</dd></div>
      <div><dt class="text-quiet">Money in</dt><dd>{{ formatMoney(preview.summary.inflow, preview.summary.currency) }}</dd></div>
      <div><dt class="text-quiet">Money out</dt><dd>{{ formatMoney(preview.summary.outflow, preview.summary.currency) }}</dd></div>
    </dl>
    <p class="mb-4 text-sm text-quiet">These totals cover the file. The import will skip transactions already on this account.</p>
    <UButton :loading="busy" @click="importStatement">Confirm import</UButton>
  </ModalDialog>
  <ModalDialog v-if="recording" :title="`Record ${money(recording.amount)}`" @close="recording = null">
    <form class="space-y-4" novalidate @submit.prevent="save">
      <TextField v-model="text" label="Description" :error="form.fields.value.description" />
      <FormField v-slot="x" label="What it was for" required :error="form.fields.value.accountId"><LinkInput :id="x.id" v-model="other" link-to="accounting.account" :invalid="x.invalid" :describedby="x.describedby" /></FormField>
      <FormField v-slot="x" label="Tax inside it" :error="form.fields.value.taxGroupId"><LinkInput :id="x.id" v-model="tax" link-to="catalogue.tax_group" placeholder="None" /></FormField>
      <p v-if="form.problem.value" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
      <UButton type="submit" :loading="form.busy.value">Record and match</UButton>
    </form>
  </ModalDialog>
</template>
