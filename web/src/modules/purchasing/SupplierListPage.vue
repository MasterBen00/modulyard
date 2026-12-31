<script setup lang="ts">
import { useQueryClient } from '@tanstack/vue-query'
import { computed, reactive, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { post } from '../../core/api'
import { formatMoney, formatNumber, today } from '../../core/format'
import LinkInput from '../../core/records/LinkInput.vue'
import PageHeader from '../../core/ui/PageHeader.vue'
import { attempt, toast } from '../../core/ui/toast'

interface Sheet { headings: string[]; guess: Record<string, number>; rows: string[][] }
interface Match { row: number; item: string | null; itemName: string | null; unit: string | null; unitName: string | null; price: string | null; minQuantity: string | null; days: number | null; was: string | null; other: string | null; otherName: string | null; problem: string | null; chosen: boolean }
const COLUMNS = { code: "Supplier's code", barcode: 'Barcode', name: 'Name', price: 'Price', minQuantity: 'From quantity', days: 'Delivery days' }
type Column = keyof typeof COLUMNS
const router = useRouter()
const client = useQueryClient()
const supplier = ref<string | null>(null)
const startsOn = ref(today())
const sheet = ref<Sheet | null>(null)
const column = reactive<Record<Column, number | null>>({ code: null, barcode: null, name: null, price: null, minQuantity: null, days: null })
const rows = ref<Match[] | null>(null)
const missing = ref<{ item: string; name: string; price: string }[]>([])
const endMissing = ref(false)
const only = ref<'all' | 'changed' | 'unknown'>('all')
const busy = ref(false)

async function read(event: Event) {
  const input = event.target as HTMLInputElement
  const file = input.files?.[0]
  if (!file) return
  const body = new FormData()
  body.append('file', file)
  rows.value = null
  await attempt(async () => {
    sheet.value = await post<Sheet>('/api/purchasing/supplier-list/read', body)
    for (const key of Object.keys(COLUMNS) as Column[]) column[key] = sheet.value.guess[key] ?? null
  })
  input.value = ''
}
const cell = (row: number, key: Column) => { const at = column[key]; return at === null ? null : (sheet.value?.rows[row]?.[at] ?? null) }
const ready = computed(() => supplier.value && sheet.value && column.price !== null && (column.code !== null || column.barcode !== null))
async function compare() {
  busy.value = true
  await attempt(async () => {
    const answer = await post<{ rows: Omit<Match, 'chosen'>[]; missing: typeof missing.value }>('/api/purchasing/supplier-list/compare', { contactId: supplier.value, startsOn: startsOn.value, rows: sheet.value!.rows.map((_, i) => Object.fromEntries((Object.keys(COLUMNS) as Column[]).map((k) => [k, cell(i, k)]))) })
    rows.value = answer.rows.map((r) => ({ ...r, chosen: !!r.item && !r.problem && Number(r.was) !== Number(r.price) }))
    missing.value = answer.missing
    endMissing.value = false
    only.value = 'all'
  })
  busy.value = false
}
watch([supplier, startsOn, column], () => { rows.value = null })
const change = (r: Match) => r.was !== null && Number(r.was) > 0 && r.price !== null ? ((Number(r.price) - Number(r.was)) * 100) / Number(r.was) : null
const changed = (r: Match) => !!r.item && (r.was === null || Number(r.was) !== Number(r.price))
const shown = computed(() => (rows.value ?? []).filter((r) => only.value === 'all' || (only.value === 'changed' ? changed(r) : !r.item)))
const chosen = computed(() => (rows.value ?? []).filter((r) => r.chosen && r.item && !r.problem))
const counts = computed(() => ({ all: rows.value?.length ?? 0, changed: rows.value?.filter(changed).length ?? 0, unknown: rows.value?.filter((r) => !r.item).length ?? 0 }))
const TABS = { all: 'All', changed: 'New price', unknown: 'Not known here' }
function choose(r: Match, item: string | null) { r.item = item; r.unit = null; r.chosen = !!item && !r.problem }
async function take() {
  busy.value = true
  let done = { changed: 0, same: 0, ended: 0 }
  const worked = await attempt(async () => {
    done = await post('/api/purchasing/supplier-list', { contactId: supplier.value, startsOn: startsOn.value, gone: endMissing.value ? missing.value.map((m) => m.item) : [], rows: chosen.value.map((r) => ({ item: r.item, unit: r.unit, code: cell(r.row, 'code'), price: r.price, minQuantity: r.minQuantity, days: r.days })) })
  })
  busy.value = false
  if (!worked) return
  toast(`${done.changed} ${done.changed === 1 ? 'price' : 'prices'} saved${done.ended ? `, ${done.ended} ended` : ''}`)
  await client.invalidateQueries({ queryKey: ['list'] })
  await router.push('/r/purchasing.supplier_price')
}
</script>

<template>
  <PageHeader title="Supplier's price list" note="Upload the list a supplier sent you. You see what changes before anything is saved.">
    <UButton v-if="rows" icon="i-lucide-check" :loading="busy" :disabled="!chosen.length && !(endMissing && missing.length)" @click="take">Save {{ chosen.length }} {{ chosen.length === 1 ? 'price' : 'prices' }}</UButton>
  </PageHeader>
  <section class="panel grid gap-4 p-5 sm:grid-cols-3">
    <div class="text-sm"><label for="list-supplier" class="mb-1.5 block font-medium">Supplier</label><LinkInput id="list-supplier" v-model="supplier" link-to="contacts.contact" where="supplier=true" name="Supplier" placeholder="Choose a supplier" /></div>
    <label class="text-sm"><span class="mb-1.5 block font-medium">Prices start on</span><input v-model="startsOn" type="date" class="input" /></label>
    <label class="text-sm"><span class="mb-1.5 block font-medium">File, .xlsx or .csv</span><input type="file" accept=".csv,.xlsx" class="input file:mr-3 file:border-0 file:bg-transparent file:font-medium" @change="read" /></label>
  </section>
  <section v-if="sheet" class="panel mt-4 p-5">
    <h2 class="font-semibold">Which column is what?</h2>
    <p class="mt-1 text-sm text-quiet">Items are found by the supplier's code you used before, then by barcode, then by your own item code.</p>
    <div class="mt-4 grid gap-4 sm:grid-cols-3">
      <label v-for="(title, key) in COLUMNS" :key="key" class="text-sm"><span class="mb-1.5 block font-medium">{{ title }}</span>
        <select v-model="column[key]" class="input" :aria-label="title"><option :value="null">Not in the file</option><option v-for="(h, i) in sheet.headings" :key="i" :value="i">{{ h || `Column ${i + 1}` }}</option></select></label>
    </div>
    <UButton class="mt-5" :loading="busy" :disabled="!ready" @click="compare">Compare {{ formatNumber(sheet.rows.length) }} rows</UButton>
  </section>
  <template v-if="rows">
    <div class="mt-6 flex flex-wrap gap-2" role="group" aria-label="Show">
      <button v-for="(title, key) in TABS" :key="key" type="button" class="rounded-md border px-3 py-1.5 text-sm" :class="only === key ? 'border-brand bg-brand/10 text-brand' : 'border-line bg-panel'" :aria-pressed="only === key" @click="only = key">{{ title }} ({{ counts[key] }})</button>
    </div>
    <ul class="panel mt-3 divide-y divide-line text-sm">
      <li v-for="r in shown" :key="r.row" class="grid items-center gap-x-3 gap-y-2 px-4 py-3 sm:grid-cols-[1.5rem_minmax(0,1fr)_14rem_9rem]">
        <input v-model="r.chosen" type="checkbox" class="size-4 accent-brand" :disabled="!r.item || !!r.problem" :aria-label="`Save the price of ${r.itemName ?? cell(r.row, 'name') ?? cell(r.row, 'code') ?? 'this row'}`" />
        <div class="min-w-0">
          <RouterLink v-if="r.itemName" :to="`/r/catalogue.item/${r.item}`" target="_blank" class="font-medium break-words hover:underline">{{ r.itemName }}</RouterLink>
          <LinkInput v-else :id="`item-${r.row}`" :model-value="r.item" link-to="catalogue.item" :name="`Item for ${cell(r.row, 'name') ?? cell(r.row, 'code')}`" placeholder="Which item is this?" @update:model-value="choose(r, $event as string | null)" />
          <p class="mt-0.5 break-words text-quiet">{{ [cell(r.row, 'code'), cell(r.row, 'name')].filter(Boolean).join(', ') }}</p>
          <p v-if="r.problem" class="text-bad">{{ r.problem }}</p>
        </div>
        <p class="text-quiet"><template v-if="r.other">{{ r.otherName }}: {{ formatMoney(r.other) }}<span v-if="r.price && Number(r.other) < Number(r.price)" class="block text-bad">cheaper there</span></template></p>
        <div class="tabular-nums sm:text-right"><span class="font-medium">{{ r.price ? formatMoney(r.price) : '' }}</span><span v-if="r.unitName" class="text-quiet"> / {{ r.unitName }}</span>
          <p v-if="change(r) !== null" :class="change(r)! > 0 ? 'text-bad' : change(r)! < 0 ? 'text-success' : 'text-quiet'">{{ change(r) === 0 ? 'No change' : `${change(r)! > 0 ? '+' : ''}${formatNumber(change(r)!.toFixed(1))}%, was ${formatMoney(r.was!)}` }}</p>
          <p v-else-if="r.item" class="text-quiet">First price</p></div>
      </li>
      <li v-if="!shown.length" class="px-4 py-6 text-center text-quiet">Nothing here</li>
    </ul>
    <section v-if="missing.length" class="panel mt-4 p-5 text-sm">
      <h2 class="font-semibold">{{ missing.length }} {{ missing.length === 1 ? 'item' : 'items' }} you buy here {{ missing.length === 1 ? 'is' : 'are' }} not in the file</h2>
      <p class="mt-1 text-quiet">{{ missing.slice(0, 20).map((m) => m.name).join(', ') }}{{ missing.length > 20 ? ` and ${missing.length - 20} more` : '' }}</p>
      <label class="mt-3 flex items-center gap-2"><input v-model="endMissing" type="checkbox" class="size-4 accent-brand" />End their prices the day before</label>
    </section>
  </template>
</template>
