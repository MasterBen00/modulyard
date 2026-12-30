<script setup lang="ts">
import { keepPreviousData, useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, reactive, ref, watch } from 'vue'
import { get, post } from '../../core/api'
import { formatDate, formatNumber } from '../../core/format'
import LinkInput from '../../core/records/LinkInput.vue'
import FormField from '../../core/ui/FormField.vue'
import PageHeader from '../../core/ui/PageHeader.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import { attempt, toast } from '../../core/ui/toast'
import { can } from '../../core/session'
import { newKey } from '../../core/offline'
import { useForm } from '../../core/ui/form'

interface Row { item: string; name: string; unit: string; make: boolean; quantity: string; neededOn: string; startOn: string; late: boolean; unknown: boolean; supplier: string | null; supplierName: string | null; reasons: string[] }
interface Hurry { item: string; name: string; unit: string; quantity: string; what: string; comesOn: string; neededOn: string }
interface TransferChoice { from: string; warehouse: string; location: string; quantity: string; arrivesOn: string }
interface Plan {
  today: string; until: string; rows: Row[]; hurry: Hurry[]; mayBuy: boolean
  transfers: { item: string; neededOn: string; choices: TransferChoice[] }[]
  incoming: { item: string; name: string; arrivesOn: string; quantity: string; number: string; id: string; state: string }[]
  unavailable: { item: string; name: string; held: string; expired: string }[]
}
const client = useQueryClient()
const warehouse = ref<string | null>(null)
const warehouseName = ref('')
const { data: places } = useQuery({ queryKey: ['list', 'plan-warehouses'], queryFn: () => post<{ rows: { id: string; values: { name: string } }[] }>('/api/records/inventory.warehouse/find', { size: 100 }), enabled: can('inventory.warehouse.view') })
watch(places, (p) => { if (!warehouse.value && p?.rows[0]) { warehouse.value = p.rows[0].id; warehouseName.value = p.rows[0].values.name } }, { immediate: true })
const days = ref(60)
const together = ref(7)
const { data, error, isFetching } = useQuery({
  queryKey: computed(() => ['list', 'material-plan', warehouse.value, days.value, together.value]), enabled: computed(() => !!warehouse.value), placeholderData: keepPreviousData,
  queryFn: () => get<Plan>(`/api/manufacturing/plan?warehouse=${warehouse.value}&days=${days.value}&together=${together.value}`),
})
const key = (r: Pick<Row, 'item' | 'neededOn'>) => `${r.item} ${r.neededOn}`
const possible = (r: Row) => r.make ? can('manufacturing.order.create') : !!data.value?.mayBuy && can('purchasing.order.create')
const picked = reactive<Record<string, { on: boolean; quantity: string; supplier: string | null; supplierName: string }>>({})
watch(data, (d) => { for (const r of d?.rows ?? []) picked[key(r)] = { on: possible(r) && (r.make || !!r.supplier), quantity: String(Number(r.quantity)), supplier: r.supplier, supplierName: r.supplierName ?? '' } }, { immediate: true })
const groups = computed(() => [{ title: 'Make', rows: data.value?.rows.filter((r) => r.make) ?? [] }, { title: 'Buy', rows: data.value?.rows.filter((r) => !r.make) ?? [] }].filter((g) => g.rows.length))
const chosen = computed(() => (data.value?.rows ?? []).filter((r) => picked[key(r)]?.on))
const busy = ref(false)
const recovery = ref<{ row: Row; source: TransferChoice; requestId: string; date: string; quantity: string } | null>(null)
const transferForm = useForm()
const choices = computed(() => new Map((data.value?.transfers ?? []).map((s) => [key(s), s.choices])))
function chooseTransfer(row: Row, source: TransferChoice) {
  transferForm.problem.value = ''
  transferForm.fields.value = {}
  recovery.value = { row, source, requestId: newKey(), date: source.arrivesOn, quantity: String(Number(source.quantity)) }
}
async function draftTransfer() {
  const selection = recovery.value!
  if (!(await transferForm.submit(() => post('/api/manufacturing/plan/transfers', {
    requestId: selection.requestId, warehouse: warehouse.value, item: selection.row.item, from: selection.source.from,
    neededOn: selection.row.neededOn, expectedOn: selection.date, quantity: selection.quantity, days: days.value, together: together.value,
  })))) return
  recovery.value = null
  toast('Transfer drafted')
  await client.invalidateQueries({ queryKey: ['list'] })
}
async function carryOut() {
  busy.value = true
  let made = { make: 0, buy: 0 }
  const rows = chosen.value.map((r) => ({ item: r.item, make: r.make, quantity: picked[key(r)]!.quantity, neededOn: r.neededOn, startOn: r.startOn, supplier: picked[key(r)]!.supplier, reasons: r.reasons.join(', ') || null }))
  if (await attempt(async () => { made = await post<typeof made>('/api/manufacturing/plan', { warehouse: warehouse.value, rows }) }))
    toast([made.make && `${made.make} production ${made.make === 1 ? 'order' : 'orders'} planned`, made.buy && `${made.buy} draft purchase ${made.buy === 1 ? 'order' : 'orders'} made`].filter(Boolean).join(', '))
  await client.invalidateQueries({ queryKey: ['list'] })
  busy.value = false
}
</script>

<template>
  <PageHeader title="Material planning" note="Plan what to make, buy or transfer for this warehouse.">
    <UButton v-if="can('manufacturing.order.view')" to="/manufacturing/schedule" color="neutral" variant="outline">Production schedule</UButton>
    <UButton icon="i-lucide-check" :disabled="!chosen.length || isFetching" :loading="busy" @click="carryOut">Create {{ chosen.length === 1 ? 'one order' : `orders for ${chosen.length} rows` }}</UButton>
  </PageHeader>
  <div class="mb-4 flex flex-wrap items-end gap-4">
    <FormField v-slot="x" label="Warehouse" class="w-64"><LinkInput :id="x.id" :key="warehouseName ? 1 : 0" v-model="warehouse" :label="warehouseName" link-to="inventory.warehouse" /></FormField>
    <FormField v-slot="x" label="Look ahead"><select :id="x.id" v-model="days" class="input"><option :value="14">2 weeks</option><option :value="30">30 days</option><option :value="60">60 days</option><option :value="90">90 days</option><option :value="180">180 days</option></select></FormField>
    <FormField v-slot="x" label="Put needs together"><select :id="x.id" v-model="together" class="input"><option :value="1">Each day alone</option><option :value="7">For a week</option><option :value="14">For 2 weeks</option><option :value="30">For 30 days</option></select></FormField>
  </div>
  <p v-if="error" role="alert" class="panel p-5 text-bad">{{ error.message }}</p>
  <USkeleton v-else-if="!data" class="h-64 rounded-xl" aria-label="Loading" />
  <div v-else class="space-y-6 text-sm" :class="isFetching && 'opacity-60'">
    <section v-if="data.unavailable.length" class="panel space-y-2 p-5" aria-label="Stock unavailable">
      <h2 class="font-semibold">Stock unavailable</h2>
      <ul class="space-y-2">
        <li v-for="b in data.unavailable" :key="b.item">
          <RouterLink class="link" :to="`/r/catalogue.item/${b.item}`">{{ b.name }}</RouterLink>
          <span v-if="Number(b.held)"> · {{ formatNumber(b.held) }} on quality hold</span>
          <span v-if="Number(b.expired)"> · {{ formatNumber(b.expired) }} expired</span>
        </li>
      </ul>
    </section>
    <section v-if="data.incoming.length" class="panel space-y-2 p-5" aria-label="Expected stock transfers">
      <h2 class="font-semibold">Expected stock transfers</h2>
      <ul class="space-y-2">
        <li v-for="t in data.incoming" :key="`${t.id} ${t.item}`">
          <RouterLink class="link" :to="`/r/inventory.transfer/${t.id}`">{{ t.number === 'Draft' ? 'Draft stock transfer' : t.number }}</RouterLink>
          · {{ formatNumber(t.quantity) }} {{ t.name }} · {{ formatDate(t.arrivesOn) }}
          <span v-if="t.state === 'WAITING'" class="text-quiet"> · Not sent yet</span>
        </li>
      </ul>
    </section>
    <section v-if="data.hurry.length" class="panel p-5" aria-label="Coming too late">
      <h2 class="font-semibold">Coming too late</h2>
      <p class="text-quiet">This is on its way, so nothing new is planned for it. Ask for an earlier day.</p>
      <ul class="mt-3 space-y-2"><li v-for="(h, i) in data.hurry" :key="i" class="flex gap-2"><UIcon name="i-lucide-clock-alert" class="mt-0.5 size-4 shrink-0 text-warning" /><span class="min-w-0 break-words"><strong>{{ formatNumber(h.quantity) }} {{ h.unit }} {{ h.name }}</strong> ({{ h.what }}) comes on {{ formatDate(h.comesOn) }}, but is needed on {{ formatDate(h.neededOn) }}</span></li></ul>
    </section>
    <UEmpty v-if="!data.rows.length" icon="i-lucide-circle-check" title="Nothing to plan" :description="`Everything until ${formatDate(data.until)} is covered.`" />
    <section v-for="g in groups" :key="g.title" :aria-label="g.title">
      <h2 class="mb-2 font-semibold">{{ g.title }}</h2>
      <ul class="panel divide-y divide-line">
        <li v-for="r in g.rows" :key="key(r)" class="flex flex-wrap items-start gap-x-4 gap-y-3 px-4 py-3">
          <input v-model="picked[key(r)]!.on" type="checkbox" class="mt-1" :disabled="!possible(r)" :aria-label="`${g.title} ${r.name}, needed ${formatDate(r.neededOn)}`" />
          <div class="min-w-0 flex-1 basis-60">
            <RouterLink :to="`/r/catalogue.item/${r.item}`" class="link break-words">{{ r.name }}</RouterLink>
            <p class="text-quiet">Needed on {{ formatDate(r.neededOn) }}, {{ r.make ? 'start' : 'order' }} {{ r.startOn === data.today ? 'today' : `on ${formatDate(r.startOn)}` }}</p>
            <p v-if="r.late" class="text-bad">There is not enough time left. It will be late.</p>
            <p v-else-if="r.unknown" class="text-quiet">Nobody wrote down how long delivery takes. Add it to the supplier's price.</p>
            <p v-if="r.reasons.length" class="break-words text-quiet">For {{ r.reasons.join(', ') }}</p>
            <div v-if="choices.get(key(r))?.length" class="mt-2 flex flex-wrap gap-2">
              <UButton v-for="source in choices.get(key(r))" :key="source.from" size="sm" color="neutral" variant="outline" :disabled="isFetching" @click="chooseTransfer(r, source)">
                Transfer {{ formatNumber(source.quantity) }} from {{ source.warehouse }}
              </UButton>
            </div>
          </div>
          <div v-if="!r.make && possible(r)" class="w-56"><LinkInput v-model="picked[key(r)]!.supplier" :label="picked[key(r)]!.supplierName" link-to="contacts.contact" :name="`Supplier of ${r.name}`" placeholder="Supplier" /></div>
          <label class="flex items-center gap-2 text-quiet"><input v-model="picked[key(r)]!.quantity" class="input w-24 text-right tabular-nums" inputmode="decimal" :aria-label="`How many ${r.name}`" />{{ r.unit }}</label>
        </li>
      </ul>
    </section>
  </div>
  <ModalDialog v-if="recovery" :title="`Transfer ${recovery.row.name}`" @close="recovery = null">
    <form class="space-y-4" @submit.prevent="draftTransfer">
      <p class="text-sm">{{ recovery.source.warehouse }} · {{ recovery.source.location }}</p>
      <FormField v-slot="x" label="Amount" :error="transferForm.fields.value.quantity"><input :id="x.id" v-model="recovery.quantity" class="input w-full" inputmode="decimal" required /></FormField>
      <FormField v-slot="x" label="Expected arrival" :error="transferForm.fields.value.expectedOn"><input :id="x.id" v-model="recovery.date" type="date" class="input w-full" required /></FormField>
      <p v-if="transferForm.problem.value" class="text-sm text-bad" role="alert">{{ transferForm.problem.value }}</p>
      <UButton type="submit" :loading="transferForm.busy.value">Draft transfer</UButton>
    </form>
  </ModalDialog>
</template>
