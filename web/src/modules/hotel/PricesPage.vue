<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { get, post } from '../../core/api'
import { formatDate, formatNumber, today } from '../../core/format'
import { can, company } from '../../core/session'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import PageHeader from '../../core/ui/PageHeader.vue'
import ShowMore from '../../core/ui/ShowMore.vue'
import { useFirst } from '../../core/ui/first'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'
import { plus } from './kit'

/** Every price of every day, and how full the hotel is. A change here makes a season, so it can be seen and taken back. */
interface Row { type: string; typeName: string; plan: string; planName: string; days: { date: string; price: string; why: string | null; left: number }[] }
interface Prices { from: string; today: string; rows: Row[]; sold: number[]; rooms: number }
const route = useRoute()
const router = useRouter()
const client = useQueryClient()
const from = computed(() => (/^\d{4}-\d{2}-\d{2}$/.test(String(route.query.from ?? '')) ? String(route.query.from) : today()))
const { data, error } = useQuery({ queryKey: computed(() => ['hotel', 'prices', from.value]), queryFn: () => get<Prices>(`/api/hotel/prices?from=${from.value}&days=14`), placeholderData: (d) => d })
const heads = computed(() => Array.from({ length: data.value?.sold.length ?? 0 }, (_, i) => plus(data.value!.from, i)))
const types = computed(() => [...new Map(data.value?.rows.map((r) => [r.type, r.typeName]) ?? [])])
const { shown: typesShown, left, more } = useFirst(types, 50)
const rowsOf = computed(() => Map.groupBy(data.value?.rows ?? [], (r) => r.type))
const plans = computed(() => [...new Map(data.value?.rows.map((r) => [r.plan, r.planName]) ?? [])])
const word = (day: string) => new Intl.DateTimeFormat('en-GB', { weekday: 'short', day: 'numeric', month: 'short', timeZone: 'UTC' }).format(new Date(`${day}T12:00:00Z`))
const full = (i: number) => (data.value?.rooms ? Math.round((data.value.sold[i]! / data.value.rooms) * 100) : 0)

const open = ref(false)
const form = useForm()
const v = ref({ name: '', firstDay: '', lastDay: '', typeId: '', planId: '', how: 'percent', value: '', leastNights: '' })
function change(day: string, row?: Row) {
  if (!can('hotel.season.create')) return
  v.value = { name: '', firstDay: day, lastDay: day, typeId: row?.type ?? '', planId: row?.plan ?? '', how: row ? 'price' : 'percent', value: '', leastNights: '' }
  form.problem.value = ''
  form.fields.value = {}
  open.value = true
}
async function save() {
  const x = v.value
  const ok = await form.submit(() => post('/api/records/hotel.season', {
    name: x.name.trim() || `Prices from ${formatDate(x.firstDay)}`, firstDay: x.firstDay || null, lastDay: x.lastDay || null, typeId: x.typeId || null, planId: x.planId || null, leastNights: x.leastNights.trim() || null,
    percent: x.how === 'percent' ? x.value.trim() || null : null, price: x.how === 'price' ? x.value.trim() || null : null, closed: x.how === 'closed',
  }))
  if (!ok) return
  open.value = false
  toast('Prices changed')
  await client.invalidateQueries({ queryKey: ['hotel'] })
}
</script>

<template>
  <PageHeader title="Price calendar" :note="`What a night costs for the people in the price, in ${company?.currencyCode ?? ''}, with meals. Choose a day to change it.`">
    <div class="flex items-center gap-1" role="group" aria-label="Days">
      <UButton color="neutral" variant="outline" icon="i-lucide-chevron-left" aria-label="Earlier" @click="router.replace({ query: { from: plus(from, -14) } })" />
      <input :value="from" type="date" class="input w-auto" aria-label="First day" @change="router.replace({ query: { from: ($event.target as HTMLInputElement).value || undefined } })">
      <UButton color="neutral" variant="outline" icon="i-lucide-chevron-right" aria-label="Later" @click="router.replace({ query: { from: plus(from, 14) } })" />
    </div>
    <UButton color="neutral" variant="outline" to="/r/hotel.season">Seasons and rules</UButton><UButton v-if="can('hotel.season.create')" icon="i-lucide-calendar-range" @click="change(from)">Change prices</UButton>
  </PageHeader>
  <p v-if="error && !data" role="alert" class="text-bad">{{ error.message }}</p>
  <USkeleton v-else-if="!data" class="h-96 w-full rounded-xl" aria-label="Loading" />
  <p v-else-if="!data.rows.length" class="panel p-6 text-sm">There are no prices yet. <RouterLink to="/r/hotel.plan" class="link">Add a price plan</RouterLink> with a price for each room type.</p>
  <section v-else class="panel overflow-x-auto" aria-label="Prices by day">
    <table class="w-full min-w-[70rem] text-sm">
      <thead class="text-xs text-quiet"><tr class="border-b border-line"><th class="sticky left-0 z-10 w-44 bg-panel px-3 py-2 text-left font-medium">Price plan</th><th v-for="h in heads" :key="h" class="px-1 py-2 font-medium" :class="h === data.today && 'text-brand'">{{ word(h) }}</th></tr>
        <tr class="border-b border-line"><th class="sticky left-0 z-10 bg-panel px-3 py-1.5 text-left font-medium">Full</th><td v-for="(h, i) in heads" :key="h" class="px-1 py-1.5 text-center tabular-nums"><span class="rounded px-1.5 py-0.5" :class="full(i) >= 90 ? 'bg-success/20 text-success' : full(i) >= 60 ? 'bg-brand/15 text-brand' : ''">{{ full(i) }}%</span></td></tr></thead>
      <tbody v-for="[id, name] in typesShown" :key="id">
        <tr class="border-b border-line bg-quiet/5 text-xs"><th class="sticky left-0 z-10 bg-panel px-3 py-1.5 text-left font-semibold">{{ name }}</th><td v-for="d in rowsOf.get(id)![0]!.days" :key="d.date" class="px-1 py-1.5 text-center" :class="d.left <= 0 ? 'text-bad' : 'text-quiet'">{{ d.left <= 0 ? 'full' : `${d.left} free` }}</td></tr>
        <tr v-for="r in rowsOf.get(id)" :key="r.plan" class="border-b border-line"><th class="sticky left-0 z-10 max-w-44 truncate bg-panel px-3 py-2 text-left font-normal" :title="r.planName">{{ r.planName }}</th>
          <td v-for="d in r.days" :key="d.date" class="p-0.5 text-center"><button type="button" class="w-full cursor-pointer rounded px-1 py-1.5 tabular-nums hover:bg-brand/10" :class="d.why && 'text-quiet line-through'" :title="d.why ?? undefined" :aria-label="`${r.typeName}, ${r.planName}, ${formatDate(d.date)}: ${formatNumber(d.price)}${d.why ? `, ${d.why}` : ''}`" @click="change(d.date, r)">{{ formatNumber(d.price) }}</button></td></tr>
      </tbody>
    </table>
    <ShowMore :left @more="more" />
  </section>
  <p v-if="data?.rows.length" class="mt-2 text-xs text-quiet">Prices that are crossed out cannot be booked for one night on that day. Point at them to see why.</p>
  <ModalDialog v-if="open" title="Change prices" @close="open = false">
    <form class="space-y-4" novalidate @submit.prevent="save">
      <div class="grid grid-cols-2 gap-3"><TextField v-model="v.firstDay" label="First night" type="date" required :error="form.fields.value.firstDay" /><TextField v-model="v.lastDay" label="Last night" type="date" required :min="v.firstDay" :error="form.fields.value.lastDay" /></div>
      <div class="grid grid-cols-1 gap-3 sm:grid-cols-2">
        <FormField v-slot="x" label="Room type"><select :id="x.id" v-model="v.typeId" class="input"><option value="">All</option><option v-for="[id, name] in types" :key="id" :value="id">{{ name }}</option></select></FormField>
        <FormField v-slot="x" label="Price plan"><select :id="x.id" v-model="v.planId" class="input"><option value="">All</option><option v-for="[id, name] in plans" :key="id" :value="id">{{ name }}</option></select></FormField>
        <FormField v-slot="x" label="What changes"><select :id="x.id" v-model="v.how" class="input"><option value="percent">Prices by, %</option><option value="price">The price of the room is</option><option value="closed">Nothing is sold</option><option value="nights">Only the fewest nights</option></select></FormField>
        <TextField v-if="v.how === 'percent' || v.how === 'price'" v-model="v.value" :label="v.how === 'percent' ? 'Percent, such as 20 or -10' : 'New price, without meals'" inputmode="decimal" required :error="form.fields.value.percent || form.fields.value.price" />
        <TextField v-model="v.leastNights" label="Fewest nights" inputmode="numeric" help="For guests who arrive then." :error="form.fields.value.leastNights" />
      </div>
      <TextField v-model="v.name" label="Name" maxlength="200" help="Such as Trade fair. It is kept in Seasons and rules, where you can change or archive it." />
      <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
      <div class="flex justify-end gap-2"><UButton type="button" color="neutral" variant="outline" @click="open = false">Cancel</UButton><UButton type="submit" :loading="form.busy.value">Save</UButton></div>
    </form>
  </ModalDialog>
</template>
