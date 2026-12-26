<script setup lang="ts">
import { computed, onBeforeUnmount, ref } from 'vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { attempt, toast } from '../../core/ui/toast'
import { totals } from './bill'
import * as money from './money'
import { answerAsk, asks, loadAsks, loadRoom, openOrder, takeAsk, type GuestAsk, openTable, room, served, shapes, type GuestOrder, type Table } from './tables'
import { amount, decimals, start } from './till'

const emit = defineEmits<{ done: [] }>()
const now = ref(Date.now())
const load = () => { now.value = Date.now(); return Promise.all([loadRoom(), loadAsks()]).catch(() => {}) }
void load()
const timer = setInterval(() => { if (!document.hidden) void load() }, 6000)
onBeforeUnmount(() => clearInterval(timer))

const areas = computed(() => {
  const all = new Map<string, Table[]>()
  for (const t of room.value?.tables ?? []) all.set(t.area ?? '', [...(all.get(t.area ?? '') ?? []), t])
  return [...all]
})
const at = (t: Table) => room.value?.orders.find((o) => o.tableId === t.id)
const away = computed(() => room.value?.orders.filter((o) => !o.tableId) ?? [])
const worth = (o: GuestOrder) => totals({ key: '', customer: null, note: '', approvalId: null, included: start.value!.settings.taxIncluded, lines: o.lines.map((l) => ({ ...l.line, quantity: l.quantity })) }, decimals.value, null).total
const minutes = (o: GuestOrder) => Math.max(0, Math.floor((now.value - Date.parse(o.openedAt)) / 60_000))
const since = (o: GuestOrder) => (minutes(o) < 60 ? `${minutes(o)} min` : `${Math.floor(minutes(o) / 60)} h ${minutes(o) % 60} min`)

const opening = ref<Table | 'away' | null>(null)
const guests = ref('2')
const name = ref('')
const busy = ref(false)
function choose(t: Table) {
  const order = at(t)
  if (order) return void go(() => openOrder(order))
  guests.value = '2'
  opening.value = t
}
async function go(work: () => Promise<unknown>) {
  if (busy.value) return
  busy.value = true
  if (await attempt(work)) { opening.value = null; emit('done') }
  busy.value = false
}
const take = (a: GuestAsk) => (a.kind === 'ORDER'
  ? go(async () => { const missing = await takeAsk(a); if (missing.length) toast(`Not at this till: ${missing.join(', ')}. Load the items again.`, true) })
  : attempt(() => answerAsk(a, true)))
const wish = (a: GuestAsk) => (a.kind === 'HELP' ? 'asks for somebody' : a.kind === 'BILL' ? 'wants to pay' : a.dishes.map((d) => `${d.quantity} × ${d.name}${d.note ? ` (${d.note})` : ''}`).join(', '))
const begin = () => go(() => (opening.value === 'away' ? openTable({ name: name.value }, 1) : openTable({ tableId: (opening.value as Table).id }, Number(money.typed(guests.value) ?? 0))))
</script>

<template>
  <section class="min-h-0 flex-1 space-y-6 overflow-y-auto p-4" aria-label="Tables">
    <p v-if="!room" class="py-16 text-center text-quiet">Getting the tables…</p>
    <template v-else>
      <section v-if="asks.length" aria-label="Guests ask">
        <h2 class="mb-2 font-semibold">Guests ask</h2>
        <ul class="space-y-2"><li v-for="a in asks" :key="a.id" class="flex flex-wrap items-center justify-between gap-3 rounded-xl border border-brand/50 bg-brand/8 p-3 text-sm"><p class="min-w-0 flex-1 basis-56 break-words"><strong>{{ a.table }}</strong> {{ wish(a) }}<span v-if="a.note" class="block text-quiet">{{ a.note }}</span></p><span class="flex gap-2"><UButton size="lg" :disabled="busy" @click="take(a)">{{ a.kind === 'ORDER' ? 'Put on the bill' : 'On my way' }}</UButton><UButton v-if="a.kind === 'ORDER'" size="lg" color="neutral" variant="outline" :disabled="busy" @click="attempt(() => answerAsk(a, false))">Refuse</UButton></span></li></ul>
      </section>
      <div v-for="[area, tables] in areas" :key="area">
        <h2 v-if="area" class="mb-2 font-semibold">{{ area }}</h2>
        <div v-if="tables.some((x) => x.left !== null)" class="mb-3 overflow-x-auto">
          <div class="relative aspect-[16/10] max-h-[75vh] w-full min-w-[34rem] rounded-xl border border-line bg-panel">
            <button v-for="t in tables.filter((x) => x.left !== null)" :key="t.id" type="button" class="absolute flex -translate-x-(--x) -translate-y-(--y) flex-col items-center justify-center overflow-hidden border text-center text-xs shadow-xs hover:border-brand" :class="[shapes[t.shape], at(t) ? 'border-brand/50 bg-brand/15' : 'border-line bg-page']" :style="{ left: `${t.left}%`, top: `${t.top}%`, '--x': `${t.left}%`, '--y': `${t.top}%` }" @click="choose(t)">
              <span class="max-w-full truncate px-1 text-sm font-semibold">{{ t.name }}</span>
              <template v-if="at(t)"><span class="text-quiet">{{ since(at(t)!) }}</span><span class="font-medium tabular-nums">{{ amount(worth(at(t)!)) }}</span></template>
              <span v-else class="text-quiet">{{ t.seats ? `Free, ${t.seats}` : 'Free' }}</span>
            </button>
          </div>
        </div>
        <div v-if="tables.some((x) => x.left === null)" class="grid grid-cols-[repeat(auto-fill,minmax(9.5rem,1fr))] gap-3">
          <button v-for="t in tables.filter((x) => x.left === null)" :key="t.id" type="button" class="flex min-h-28 flex-col rounded-xl border p-3 text-left text-sm shadow-xs hover:border-brand" :class="at(t) ? 'border-brand/50 bg-brand/8' : 'border-line bg-panel'" @click="choose(t)">
            <span class="text-base font-semibold">{{ t.name }}</span>
            <template v-if="at(t)"><span class="text-quiet">{{ at(t)!.guests }} {{ at(t)!.guests === 1 ? 'guest' : 'guests' }}, {{ since(at(t)!) }}</span><span class="mt-auto font-medium tabular-nums">{{ amount(worth(at(t)!)) }}</span></template>
            <span v-else class="text-quiet">{{ t.seats ? `Free, ${t.seats} seats` : 'Free' }}</span>
          </button>
        </div>
      </div>
      <div>
        <h2 class="mb-2 font-semibold">Without a table</h2>
        <div class="grid grid-cols-[repeat(auto-fill,minmax(9.5rem,1fr))] gap-3">
          <button v-for="o in away" :key="o.id" type="button" class="flex min-h-28 flex-col rounded-xl border border-brand/50 bg-brand/8 p-3 text-left text-sm shadow-xs hover:border-brand" @click="go(() => openOrder(o))">
            <span class="line-clamp-2 text-base font-semibold break-words">{{ o.name }}</span><span class="text-quiet">{{ since(o) }}</span><span class="mt-auto font-medium tabular-nums">{{ amount(worth(o)) }}</span>
          </button>
          <button type="button" class="flex min-h-28 flex-col items-center justify-center gap-2 rounded-xl border border-dashed border-line p-3 text-sm font-medium hover:border-brand" @click="name = ''; opening = 'away'"><UIcon name="i-lucide-shopping-bag" class="size-5 text-quiet" />To take away</button>
        </div>
      </div>
      <div v-if="room.orders.some((o) => o.ready)">
        <h2 class="mb-2 font-semibold">Ready to serve</h2>
        <ul class="flex flex-wrap gap-2"><li v-for="o in room.orders.filter((x) => x.ready)" :key="o.id"><UButton color="neutral" variant="outline" size="lg" icon="i-lucide-concierge-bell" @click="attempt(() => served(o.id).then(load))">{{ o.name }}: served</UButton></li></ul>
      </div>
    </template>
    <ModalDialog v-if="opening" :title="opening === 'away' ? 'To take away' : opening.name" @close="opening = null">
      <form class="space-y-4" novalidate @submit.prevent="begin">
        <TextField v-if="opening === 'away'" v-model="name" label="Name or number to call" autocomplete="off" maxlength="100" autofocus />
        <TextField v-else v-model="guests" label="Guests" inputmode="numeric" autocomplete="off" autofocus />
        <UButton type="submit" size="lg" :loading="busy">Start the order</UButton>
      </form>
    </ModalDialog>
  </section>
</template>
