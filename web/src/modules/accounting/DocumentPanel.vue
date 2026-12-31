<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get, post, remove } from '../../core/api'
import { formatDate, formatMoney } from '../../core/format'
import { newWith, typesQuery, type Rec, type RecordType } from '../../core/records/types'
import { can } from '../../core/session'
import { attempt } from '../../core/ui/toast'

/** What is still open on an invoice, bill or payment, and what settled it. */
const props = defineProps<{ type: RecordType; record: Rec }>()
interface Item { id: string; owed: boolean; contact: string; number: string; dueOn: string; amount: string; balance: string; currency: string | null; foreignAmount: string | null; foreignBalance: string | null }
interface View { item: Item | null; settled: { id: string; type: string | null; sourceId: string; number: string; amount: string; date: string }[]; choices: Item[] }
const client = useQueryClient()
const types = useQuery(typesQuery)
const posted = computed(() => props.record.values.state !== 'DRAFT')
const { data } = useQuery({ queryKey: computed(() => ['list', 'open', props.type.key, props.record.id]), queryFn: () => get<View>(`/api/accounting/open/${props.type.key}/${props.record.id}`), enabled: posted })
const isInvoice = computed(() => props.type.key === 'accounting.invoice')
const isDocument = computed(() => isInvoice.value || props.type.key === 'accounting.bill')

const payType = computed(() => (isInvoice.value ? 'accounting.receipt' : 'accounting.supplier_payment'))
const canPay = computed(() => isDocument.value && props.record.values.state === 'OPEN' && props.record.values.kind !== 'CREDIT' && types.data.value?.find((t) => t.key === payType.value)?.canCreate)
// Everything here is in the currency of the document.
const left = (i: Item) => (i.currency ? i.foreignBalance! : i.balance)
const money = (amount: string) => formatMoney(amount, data.value?.item?.currency ?? undefined)
const currency = computed(() => props.record.values.currency as string | null)
const open = computed(() => (currency.value ? props.record.values.foreignBalance : props.record.values.balance))
const pay = computed(() => newWith(payType.value, {
  contactId: props.record.values.contactId, ...(currency.value ? { currency: currency.value, foreignAmount: open.value } : { amount: open.value }),
  lines: [{ documentId: props.record.id, documentIdLabel: props.record.values.number, amount: open.value }],
}, { contactId: props.record.labels.contactId ?? '' }))

// The next one is for a month later; the form is open for changes before anything is saved.
const repeats = computed(() => isDocument.value && props.record.values.kind === 'NORMAL' && types.data.value?.find((t) => t.key === 'accounting.repeat')?.canCreate)
const repeat = computed(() => newWith('accounting.repeat', { name: `${props.record.labels.contactId ?? ''}, every month`, [isInvoice.value ? 'invoiceId' : 'billId']: props.record.id }, { [isInvoice.value ? 'invoiceId' : 'billId']: String(props.record.values.number) }))

const notes = useQuery({
  queryKey: computed(() => ['list', 'notes', props.record.id]), enabled: computed(() => isDocument.value && posted.value),
  queryFn: () => post<{ rows: Rec[] }>(`/api/records/${props.type.key}/find`, { filters: [{ field: 'againstId', operator: 'is', value: props.record.id }], size: 20 }),
})
const busy = ref(false)
async function doing(work: () => Promise<unknown>, done: string) {
  busy.value = true
  if (await attempt(work, done)) await client.invalidateQueries()
  busy.value = false
}
const match = (other: Item) => {
  const item = data.value!.item!
  const amount = Number(left(other)) < Number(left(item)) ? left(other) : left(item)
  return doing(() => post('/api/accounting/settle', { owed: item.owed ? item.id : other.id, paid: item.owed ? other.id : item.id, amount }), 'Matched')
}
</script>

<template>
  <UButton v-if="repeats" class="w-full justify-center" color="neutral" variant="outline" icon="i-lucide-repeat" :to="repeat">Repeat this {{ isInvoice ? 'invoice' : 'bill' }}</UButton>
  <section v-if="posted && data?.item" class="panel p-4 text-sm" aria-label="Payment">
    <h2 class="flex items-center gap-2 font-semibold"><UIcon name="i-lucide-hand-coins" class="size-4 text-quiet" />{{ isDocument ? 'Payment' : 'Used for' }}</h2>
    <p class="mt-3 text-2xl font-semibold tabular-nums">{{ money(left(data.item)) }}</p>
    <p class="text-quiet">{{ Number(left(data.item)) === 0 ? 'Nothing is left open.' : `${isDocument ? 'still open' : 'not used yet'}, of ${money(data.item.foreignAmount ?? data.item.amount)}` }}<template v-if="isDocument && Number(data.item.balance) > 0">, due {{ formatDate(data.item.dueOn) }}</template></p>
    <UButton v-if="canPay" class="mt-3" :to="pay">{{ isInvoice ? 'Receive payment' : 'Pay this bill' }}</UButton>
    <template v-if="data.settled.length">
      <h3 class="mt-4 mb-1 font-medium">Settled with</h3>
      <ul class="space-y-1.5">
        <li v-for="s in data.settled" :key="s.id" class="flex items-baseline justify-between gap-3">
          <span class="min-w-0"><RouterLink v-if="s.type" :to="`/r/${s.type}/${s.sourceId}`" class="link">{{ s.number }}</RouterLink><template v-else>{{ s.number }}</template> <span class="text-quiet">{{ formatDate(s.date) }}</span></span>
          <span class="shrink-0 tabular-nums">{{ money(s.amount) }} <button v-if="can('accounting.settle')" type="button" class="link ml-1" :disabled="busy" :aria-label="`Undo the match with ${s.number}`" @click="doing(() => remove(`/api/accounting/settle/${s.id}`), 'Match undone')">Undo</button></span>
        </li>
      </ul>
    </template>
    <template v-if="data.choices.length">
      <h3 class="mt-4 mb-1 font-medium">Can be matched with</h3>
      <ul class="space-y-1.5">
        <li v-for="c in data.choices" :key="c.id" class="flex items-baseline justify-between gap-3"><span>{{ c.number }}</span>
          <span class="shrink-0 tabular-nums">{{ money(left(c)) }} <button type="button" class="link ml-1" :disabled="busy" :aria-label="`Match with ${c.number}`" @click="match(c)">Match</button></span></li>
      </ul>
    </template>
  </section>
  <section v-if="notes.data.value?.rows.length" class="panel p-4 text-sm" aria-label="Corrections">
    <h2 class="font-semibold">Corrections</h2>
    <ul class="mt-2 space-y-1.5"><li v-for="n in notes.data.value.rows" :key="n.id" class="flex justify-between gap-3"><RouterLink :to="`/r/${type.key}/${n.id}`" class="link">{{ n.values.number === 'Draft' ? 'Draft credit note, not posted yet' : n.values.number }}</RouterLink><span class="tabular-nums">{{ formatMoney(n.values.total as string) }}</span></li></ul>
  </section>
</template>
