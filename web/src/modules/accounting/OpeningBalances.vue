<script setup lang="ts">
import { useQueryClient } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { post } from '../../core/api'
import { formatDate, formatMoney, today } from '../../core/format'
import FileButton from '../../core/ui/FileButton.vue'
import FormField from '../../core/ui/FormField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'

interface Line {
  file: string
  row: number
  account: string | null
  contact: string | null
  reference: string | null
  date: string | null
  dueOn: string | null
  debit: string
  credit: string
  replaced: boolean
  problem: string | null
}
interface Opening { lines: Line[]; debit: string; credit: string; problem: string | null }

const trial = { key: 'file', title: 'Trial balance' } as const
const mixed = { key: 'unpaid', title: 'Unpaid invoices and bills' } as const
const separate = [
  { key: 'invoices', title: 'Unpaid invoices' },
  { key: 'bills', title: 'Unpaid bills' },
] as const
type Slot = typeof trial.key | typeof mixed.key | typeof separate[number]['key']
const client = useQueryClient()
const form = useForm()
const day = ref(`${today().slice(0, 7)}-01`)
const oneFile = ref(false)
const slots = computed(() => oneFile.value ? [trial, mixed] : [trial, ...separate])
const files = ref<Partial<Record<Slot, File>>>({})
const preview = ref<Opening | null>(null)

function choose(key: Slot, event: Event) {
  const input = event.target as HTMLInputElement
  const file = input.files?.[0]
  if (file) {
    files.value[key] = file
    preview.value = null
  }
  input.value = ''
}

function clear(key: Slot) {
  delete files.value[key]
  preview.value = null
}

const send = (save: boolean) => form.submit(async () => {
  const body = new FormData()
  for (const { key } of slots.value) {
    const file = files.value[key]
    if (file) body.append(key, file)
  }
  const answer = await post<Opening>(`/api/accounting/opening?date=${day.value}&save=${save}`, body)
  if (!save) return void (preview.value = answer)
  preview.value = null
  files.value = {}
  toast('Opening balances saved')
  await client.invalidateQueries()
})
</script>

<template>
  <section class="panel mt-6 max-w-4xl p-5 sm:p-6" aria-label="Opening balances">
    <h2 class="font-semibold">Opening balances</h2>
    <p class="mt-1 text-sm text-quiet">Use .csv or .xlsx files. For the trial balance, use Account code or Account name and Debit and Credit. You can use one Amount column instead. Positive amounts are debits.</p>
    <p class="mt-1 text-sm text-quiet">For unpaid invoices and bills, use Contact, Number, Date, Due date and the Amount still unpaid in your company currency. In a shared file, add a Type column with Invoice or Bill. If you brought in goods through Stock, put their value on the Opening balances account in the trial balance.</p>
    <div class="mt-4 flex flex-wrap items-end gap-3">
      <FormField v-slot="x" label="Balances on" :error="form.fields.value.date"><input :id="x.id" v-model="day" type="date" class="input" :disabled="form.busy.value" @change="preview = null" /></FormField>
      <UButton :loading="form.busy.value" :disabled="!files.file || !day" @click="send(false)">Preview files</UButton>
    </div>
    <label class="mt-4 flex items-center gap-2 text-sm"><input v-model="oneFile" type="checkbox" :disabled="form.busy.value" @change="preview = null" /> My unpaid invoices and bills are in one file</label>
    <div class="mt-4 grid gap-3 sm:grid-cols-3">
      <div v-for="{ key, title } in slots" :key="key">
        <FileButton :label="`Choose ${title.toLowerCase()}`" accept=".csv,.xlsx" :busy="form.busy.value" @change="choose(key, $event)" />
        <div v-if="files[key]" class="mt-1 flex items-center gap-1 text-sm text-quiet">
          <span class="min-w-0 break-all">{{ files[key]?.name }}</span>
          <UButton color="neutral" variant="ghost" icon="i-lucide-x" :aria-label="`Remove ${title.toLowerCase()}`" :disabled="form.busy.value" @click="clear(key)" />
        </div>
      </div>
    </div>
    <p v-if="form.problem.value" role="alert" class="mt-3 text-sm text-bad">{{ form.fields.value.file ?? form.problem.value }}</p>
    <template v-if="preview">
      <div class="mt-4 max-h-96 overflow-auto rounded-lg border border-line">
        <table class="table">
          <thead><tr><th>File and row</th><th>Account</th><th>Document</th><th class="text-right">Debit</th><th class="text-right">Credit</th></tr></thead>
          <tbody>
            <tr v-for="l in preview.lines" :key="`${l.file}-${l.row}`" class="align-top">
              <td>{{ l.file }}, {{ l.row }}</td>
              <td>
                {{ l.account }}
                <span v-if="l.replaced" class="block text-quiet">Taken from the unpaid file</span>
                <span v-if="l.problem" class="block text-bad">{{ l.problem }}</span>
              </td>
              <td>
                {{ [l.contact, l.reference].filter(Boolean).join(', ') }}
                <span v-if="l.date" class="block text-quiet">{{ formatDate(l.date) }}</span>
                <span v-if="l.dueOn" class="block text-quiet">Due {{ formatDate(l.dueOn) }}</span>
              </td>
              <td class="text-right tabular-nums">{{ Number(l.debit) ? formatMoney(l.debit) : '' }}</td>
              <td class="text-right tabular-nums">{{ Number(l.credit) ? formatMoney(l.credit) : '' }}</td>
            </tr>
          </tbody>
        </table>
      </div>
      <p class="mt-3 text-sm">Debits {{ formatMoney(preview.debit) }}, credits {{ formatMoney(preview.credit) }}.</p>
      <p v-if="preview.problem" class="mt-1 text-sm text-bad">{{ preview.problem }}</p>
      <UButton v-else class="mt-3" :loading="form.busy.value" @click="send(true)">Save balances for {{ formatDate(day) }}</UButton>
    </template>
  </section>
</template>
