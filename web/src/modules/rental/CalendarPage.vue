<script setup lang="ts">
import { keepPreviousData, useQuery } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { get } from '../../core/api'
import { formatMoment, today } from '../../core/format'
import { can } from '../../core/session'
import LinkInput from '../../core/records/LinkInput.vue'
import ScanBox from '../../core/ui/ScanBox.vue'
import { attempt, toast } from '../../core/ui/toast'
import PageHeader from '../../core/ui/PageHeader.vue'
import { lanes, spot, states, type Calendar, type Taken } from './kit'

/** Every unit and counted item on a line, with who has it when. */
const route = useRoute()
const router = useRouter()
const shift = (day: string, days: number) => new Date(Date.parse(day) + days * 86_400_000).toISOString().slice(0, 10)
const isDay = (text: unknown): text is string => typeof text === 'string' && /^\d{4}-\d\d-\d\d$/.test(text) && !Number.isNaN(Date.parse(text))
const from = computed(() => (isDay(route.query.day) ? route.query.day : today()))
const days = computed(() => (route.query.days === '7' ? 7 : route.query.days === '30' ? 30 : 14))
const page = computed(() => Math.max(Number(route.query.page) || 0, 0))
const item = computed(() => (typeof route.query.item === 'string' ? route.query.item : ''))
const go = (query: Record<string, string | undefined>) => router.replace({ query: { ...route.query, ...query } })
const { data, error } = useQuery({ queryKey: computed(() => ['rental', 'calendar', from.value, days.value, page.value, item.value]), queryFn: () => get<Calendar>(`/api/rental/calendar?from=${from.value}&days=${days.value}&page=${page.value}${item.value ? `&item=${encodeURIComponent(item.value)}` : ''}`), placeholderData: keepPreviousData, refetchInterval: 60_000 })
const { data: chosen } = useQuery({ queryKey: computed(() => ['rental', 'item-name', item.value]), enabled: computed(() => !!item.value), queryFn: () => get<{ record: { values: { name: string } } }>(`/api/records/rental.item/${item.value}`) })
const heads = computed(() => Array.from({ length: data.value?.days ?? 0 }, (_, i) => shift(data.value!.from, i)))
const head = (day: string, how: Intl.DateTimeFormatOptions) => new Intl.DateTimeFormat('en-GB', { ...how, timeZone: 'UTC' }).format(new Date(day))
const rows = computed(() => (data.value?.rows ?? []).map((r) => { const bars = lanes(r.taken); return { ...r, bars, lines: Math.max(1, ...bars.map((b) => b.lane + 1)) } }))
const place = (t: Taken) => { const d = data.value!.daysStart; const a = spot(t.from, d); return { left: `${a}%`, width: `${Math.max(spot(t.to, d) - a, 0.6)}%` } }
const after = (t: Taken) => { const d = data.value!.daysStart; const a = spot(t.to, d); return { left: `${a}%`, width: `${spot(t.until, d) - a}%` } }
const late = (t: Taken) => t.state === 'OUT' && t.to !== null && Date.parse(t.to) < Date.now()
const look = (t: Taken) => (t.block ? 'border-edge border-dashed bg-raised text-quiet' : late(t) ? 'border-bad bg-[color-mix(in_oklab,var(--ui-error)_14%,var(--panel))]' : t.state === 'OUT' ? 'border-success bg-[color-mix(in_oklab,var(--ui-success)_16%,var(--panel))]' : t.state === 'WAITING' ? 'border-warning bg-[color-mix(in_oklab,var(--ui-warning)_16%,var(--panel))]' : t.state === 'RESERVED' ? 'border-brand bg-[color-mix(in_oklab,var(--ui-primary)_14%,var(--panel))]' : 'border-edge bg-raised')
const says = (t: Taken) => [`${t.quantity > 1 ? `${t.quantity} × ` : ''}${t.number}`, t.customer, late(t) ? 'late' : t.block ? 'blocked' : states[t.state ?? ''], `${formatMoment(t.from)} to ${t.to ? formatMoment(t.to) : 'open'}`].filter(Boolean).join(', ')
const link = (t: Taken) => (t.contract ? `/r/rental.contract/${t.contract}` : t.block && can('rental.block.view') ? `/r/rental.block/${t.block}` : undefined)
/** A scanned label opens the rental that has the thing. */
const scanning = ref(false)
const scan = (code: string) => attempt(async () => {
  const found = await get<{ text: string; contract: string | null }>(`/api/rental/scan?code=${encodeURIComponent(code)}`)
  if (found.contract) await router.push(`/r/rental.contract/${found.contract}`)
  else toast(`${found.text} is not rented or reserved.`)
})
</script>

<template>
  <PageHeader title="Rental calendar" :note="data ? `${head(data.from, { day: 'numeric', month: 'long' })} to ${head(shift(data.from, data.days - 1), { day: 'numeric', month: 'long', year: 'numeric' })}` : ''"><UButton v-if="can('rental.contract.create')" icon="i-lucide-plus" to="/r/rental.contract/new">New rental</UButton></PageHeader>
  <div class="mb-4 flex flex-wrap items-center gap-2">
    <UButton color="neutral" variant="outline" icon="i-lucide-chevron-left" aria-label="Earlier" @click="go({ day: shift(from, -days) })" />
    <UButton color="neutral" variant="outline" :disabled="from === today()" @click="go({ day: undefined })">Today</UButton>
    <UButton color="neutral" variant="outline" icon="i-lucide-chevron-right" aria-label="Later" @click="go({ day: shift(from, days) })" />
    <UButton color="neutral" variant="outline" icon="i-lucide-scan-barcode" :aria-expanded="scanning" @click="scanning = !scanning">Scan</UButton>
    <input class="input w-38" type="date" aria-label="First day" :value="from" @change="isDay(($event.target as HTMLInputElement).value) && go({ day: ($event.target as HTMLInputElement).value })" />
    <LinkInput id="calendar-item" class="w-full sm:ml-auto sm:w-56" :model-value="item || null" link-to="rental.item" name="Only this item" :label="item ? chosen?.record.values.name : ''" placeholder="All items" @update:model-value="go({ item: $event || undefined, page: undefined })" />
    <select class="input w-auto" aria-label="Days shown" :value="String(days)" @change="go({ days: ($event.target as HTMLSelectElement).value })"><option value="7">1 week</option><option value="14">2 weeks</option><option value="30">30 days</option></select>
  </div>
  <ScanBox v-if="scanning" class="mb-4 max-w-md" button="Open rental" @scan="scan" />
  <p v-if="error" role="alert" class="panel p-5 text-bad">{{ error.message }}</p>
  <USkeleton v-else-if="!data" class="h-96 rounded-xl" aria-label="Loading" />
  <div v-else-if="!rows.length && !page && !item" class="panel p-8 text-center"><h2 class="font-semibold">Nothing to rent out yet</h2><p class="mx-auto mt-1 max-w-md text-sm text-quiet">Add a price list, then an item, then its units.</p><UButton v-if="can('rental.item.create')" to="/r/rental.item/new" class="mt-4">Add an item</UButton></div>
  <section v-else class="panel overflow-auto" aria-label="Calendar">
    <div :style="{ minWidth: `${11 + data.days * (days === 30 ? 2.6 : 5)}rem` }">
      <div class="flex border-b border-line text-xs">
        <div class="sticky left-0 z-20 w-36 shrink-0 border-r border-line bg-panel sm:w-44" />
        <div v-for="d in heads" :key="d" class="min-w-0 flex-1 border-l border-line py-2 text-center first-of-type:border-l-0" :class="d === today() ? 'font-semibold text-brand' : 'text-quiet'"><span class="block">{{ head(d, { weekday: days === 30 ? 'narrow' : 'short' }) }}</span>{{ head(d, { day: 'numeric' }) }}</div>
      </div>
      <div v-for="r in rows" :key="r.unit ?? r.item" class="flex border-b border-line text-sm last:border-b-0" role="group" :aria-label="r.name">
        <div class="sticky left-0 z-20 flex w-36 shrink-0 flex-col justify-center border-r border-line bg-panel px-3 py-2 sm:w-44"><RouterLink class="link truncate" :title="r.name" :to="r.unit ? `/r/rental.unit/${r.unit}` : `/r/rental.item/${r.item}`">{{ r.name }}</RouterLink><span v-if="r.branch" class="truncate text-xs text-quiet">{{ r.branch }}</span><span v-if="r.pieces !== null" class="text-xs text-quiet">{{ r.pieces }} pieces</span><span v-else-if="r.state !== 'READY'" class="text-xs text-bad">{{ r.state === 'REPAIR' ? 'On repair' : 'On hold' }}</span></div>
        <div class="relative flex-1" :style="{ height: `${r.lines * 2.25 + 0.75}rem` }">
          <div v-for="(d, i) in heads.slice(1)" :key="d" class="absolute inset-y-0 border-l border-line" :style="{ left: `${((i + 1) / data.days) * 100}%` }" />
          <template v-for="b in r.bars" :key="b.taken.id">
            <div v-if="b.taken.to && b.taken.until !== b.taken.to" class="around absolute h-8 rounded-r-md" title="Cleaning and checking" :style="{ ...after(b.taken), top: `${b.lane * 2.25 + 0.5}rem` }" />
            <component :is="link(b.taken) ? 'RouterLink' : 'div'" :to="link(b.taken)" :aria-label="says(b.taken)" :title="says(b.taken)" class="absolute z-10 flex h-8 items-center gap-1 overflow-hidden rounded-md border border-l-4 px-1.5 text-xs whitespace-nowrap" :class="look(b.taken)" :style="{ ...place(b.taken), top: `${b.lane * 2.25 + 0.5}rem` }"><UIcon v-if="late(b.taken)" name="i-lucide-alarm-clock" class="size-3.5 shrink-0" /><span class="truncate">{{ b.taken.quantity > 1 ? `${b.taken.quantity} × ` : '' }}{{ b.taken.customer ?? b.taken.number }}</span></component>
          </template>
        </div>
      </div>
    </div>
  </section>
  <div v-if="data && (page || data.more)" class="mt-3 flex gap-2"><UButton color="neutral" variant="outline" :disabled="!page" @click="go({ page: String(page - 1) })">Previous items</UButton><UButton color="neutral" variant="outline" :disabled="!data.more" @click="go({ page: String(page + 1) })">More items</UButton></div>
  <p v-if="rows.length" class="mt-3 text-sm text-quiet">Blue is reserved, yellow waits for papers, green is with the customer, red is late, dashed is blocked. The lines after a rental are the time to clean and check.</p>
</template>

<style scoped>
.around { background: repeating-linear-gradient(45deg, color-mix(in oklab, var(--ui-text-muted) 28%, transparent) 0 2px, transparent 2px 6px); }
</style>
