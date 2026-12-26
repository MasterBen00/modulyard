<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, reactive, ref, watch } from 'vue'
import { get, post, put } from '../../core/api'
import { formatMoment, formatMoney } from '../../core/format'
import LinkInput from '../../core/records/LinkInput.vue'
import type { Rec, RecordType } from '../../core/records/types'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { attempt, toast } from '../../core/ui/toast'

/** The bids of a tender: sealed until the closing time, then with points and an award. */
const props = defineProps<{ type: RecordType; record: Rec }>()
interface Bid { id: string; supplierId: string; supplier: string; receivedAt: string; enteredBy: string; amount: string | null; terms: string | null; pricePoints: string | null; points: Record<string, number>; total: string | null }
interface View { state: string; closesAt: string; closed: boolean; priceWeight: number; points: { id: string; name: string; weight: number }[]; bids: Bid[]; winnerId: string | null; reason: string | null; mayBid: boolean; mayAward: boolean }
const base = computed(() => `/api/purchasing/tenders/${props.record.id}`)
const client = useQueryClient()
const { data } = useQuery({ queryKey: computed(() => ['tender', props.record.id, props.record.version]), queryFn: () => get<View>(base.value) })
const again = () => Promise.all([client.invalidateQueries({ queryKey: ['tender'] }), client.invalidateQueries({ queryKey: ['side'] })])
const form = useForm()

const adding = ref(false)
const bid = reactive({ supplierId: null as string | null, amount: '', terms: '' })
function start() { Object.assign(bid, { supplierId: null, amount: '', terms: '' }); form.fields.value = {}; form.problem.value = ''; adding.value = true }
async function save() {
  if (!(await form.submit(() => post(`${base.value}/bids`, { ...bid, amount: bid.amount.replaceAll(',', '').trim() || null, terms: bid.terms || null })))) return
  adding.value = false
  toast('The bid is sealed')
  await again()
}

const typed = reactive<Record<string, string>>({})
watch(data, (d) => d?.bids.forEach((b) => d.points.forEach((p) => (typed[`${b.id} ${p.id}`] = String(b.points[p.id] ?? '')))), { immediate: true })
const rate = (b: Bid) => attempt(async () => {
  const points: Record<string, number> = {}
  for (const p of data.value!.points) { const text = String(typed[`${b.id} ${p.id}`] ?? '').trim(); if (text) points[p.id] = Number(text) }
  await put(`${base.value}/bids/${b.id}/points`, points)
  await again()
})

const winner = ref<Bid | null>(null)
const reason = ref('')
async function award() {
  if (!(await form.submit(() => post(`${base.value}/award`, { bid: winner.value!.id, reason: reason.value })))) return
  winner.value = null
  toast('Awarded')
  await client.invalidateQueries()
}
</script>

<template>
  <section v-if="data && data.state !== 'DRAFT'" class="panel p-4 text-sm" aria-label="Bids">
    <div class="mb-2 flex flex-wrap items-center justify-between gap-2">
      <h2 class="font-semibold">Bids</h2>
      <UButton v-if="data.state === 'RUNNING' && data.mayBid && !data.closed" size="sm" icon="i-lucide-plus" @click="start">Add a bid</UButton>
    </div>
    <p v-if="data.state === 'RUNNING'" class="mb-3 text-quiet">{{ data.closed ? 'The closing time has passed. The bids can be opened now.' : `Nobody can read a price before ${formatMoment(data.closesAt)}.` }}</p>
    <p v-if="data.state === 'AWARDED'" class="mb-3">{{ data.reason }}</p>
    <p v-if="!data.bids.length" class="text-quiet">No bids yet.</p>
    <ul v-else class="divide-y divide-line">
      <li v-for="b in data.bids" :key="b.id" class="py-3 first:pt-0 last:pb-0">
        <div class="flex flex-wrap items-baseline justify-between gap-x-3">
          <p class="font-medium break-words">{{ b.supplier }} <UBadge v-if="b.supplierId === data.winnerId" color="success" variant="outline" class="rounded-full bg-panel">Winner</UBadge></p>
          <p v-if="b.amount" class="font-medium tabular-nums">{{ formatMoney(b.amount) }}</p>
          <p v-else class="flex items-center gap-1 text-quiet"><UIcon name="i-lucide-lock" class="size-3.5" />Sealed</p>
        </div>
        <p class="text-xs text-quiet">{{ formatMoment(b.receivedAt) }}, written by {{ b.enteredBy }}</p>
        <p v-if="b.terms" class="mt-1 whitespace-pre-line break-words">{{ b.terms }}</p>
        <template v-if="b.amount">
          <dl class="mt-2 space-y-1.5">
            <div class="flex items-center justify-between gap-3"><dt class="text-quiet">Price, {{ data.priceWeight }}%</dt><dd class="tabular-nums">{{ Number(b.pricePoints) }}</dd></div>
            <div v-for="p in data.points" :key="p.id" class="flex items-center justify-between gap-3">
              <dt class="min-w-0 break-words text-quiet">{{ p.name }}, {{ p.weight }}%</dt>
              <dd><input v-if="data.state === 'OPENED' && data.mayAward" v-model="typed[`${b.id} ${p.id}`]" class="input w-20 text-right tabular-nums" inputmode="numeric" :aria-label="`Points of ${b.supplier} for ${p.name}, 0 to 100`" @change="rate(b)" /><span v-else class="tabular-nums">{{ b.points[p.id] ?? '' }}</span></dd>
            </div>
            <div class="flex items-center justify-between gap-3 font-medium"><dt>Together</dt><dd class="tabular-nums">{{ b.total === null ? 'Points are missing' : Number(b.total) }}</dd></div>
          </dl>
          <UButton v-if="data.state === 'OPENED' && data.mayAward && data.bids.every((x) => x.total !== null)" class="mt-2" size="sm" color="neutral" variant="outline" @click="winner = b; reason = ''">Award to {{ b.supplier }}</UButton>
        </template>
      </li>
    </ul>
    <ModalDialog v-if="adding" title="Add a bid" @close="adding = false">
      <form class="space-y-4" novalidate @submit.prevent="save">
        <FormField v-slot="f" label="Supplier" required :error="form.fields.value.supplierId"><LinkInput :id="f.id" v-model="bid.supplierId" link-to="contacts.contact" :invalid="f.invalid" :describedby="f.describedby" /></FormField>
        <TextField v-model="bid.amount" label="Price" required inputmode="decimal" :error="form.fields.value.amount" />
        <FormField v-slot="f" label="What they offer" :error="form.fields.value.terms"><textarea :id="f.id" v-model="bid.terms" class="input min-h-24" rows="4" :aria-describedby="f.describedby" /></FormField>
        <p class="text-quiet">Once saved, nobody can read it before the closing time, not even you. A new bid of the same supplier takes its place.</p>
        <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-bad">{{ form.problem.value }}</p>
        <UButton type="submit" :loading="form.busy.value">Seal the bid</UButton>
      </form>
    </ModalDialog>
    <ModalDialog v-if="winner" :title="`Award to ${winner.supplier}?`" @close="winner = null">
      <form class="space-y-4" novalidate @submit.prevent="award">
        <FormField v-slot="f" label="Why this bid" :error="form.fields.value.reason" help="Needed when another bid has more points."><textarea :id="f.id" v-model="reason" class="input min-h-20" rows="3" :aria-invalid="f.invalid" :aria-describedby="f.describedby" /></FormField>
        <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-bad">{{ form.problem.value }}</p>
        <UButton type="submit" :loading="form.busy.value">Award</UButton>
      </form>
    </ModalDialog>
  </section>
</template>
