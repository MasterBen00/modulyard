<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, onBeforeUnmount, ref } from 'vue'
import { useRoute } from 'vue-router'
import { call, post, unreachable } from '../../core/api'
import { formatMoment, formatMoney } from '../../core/format'
import { can, keepSession, me } from '../../core/session'
import PageHeader from '../../core/ui/PageHeader.vue'
import ScanBox from '../../core/ui/ScanBox.vue'
import { attempt } from '../../core/ui/toast'
import { RESULTS, clean, decide, many, type DoorView, type Guest, type Result, type Scan } from './kit'

/** Lets guests in. Without a connection it decides from the list it has, and sends what it scanned later. */
const id = useRoute().params.id as string
const KEY = `modulyard-door-${me.value?.userId}-${id}`
const read = <T,>(store: Storage, key: string, or: T): T => { try { return JSON.parse(store.getItem(key) ?? 'null') ?? or } catch { return or } }
/** Only codes and times stay on the device. The names go when the tab is closed. */
const waiting = ref<Scan[]>(read(localStorage, KEY, []))
const keep = () => (waiting.value.length ? localStorage.setItem(KEY, JSON.stringify(waiting.value)) : localStorage.removeItem(KEY))
const offline = ref(false)
let known = read<DoorView | null>(sessionStorage, KEY, null)
const { data: d, error, refetch } = useQuery({
  queryKey: ['events', 'door', id], refetchInterval: 20_000, networkMode: 'always', retry: false,
  queryFn: async (): Promise<DoorView> => {
    try {
      const fresh = await call<DoorView>('GET', `/api/events/door/${id}`, undefined, { patience: 10 })
      try { sessionStorage.setItem(KEY, JSON.stringify(fresh)) } catch { /* too large for this browser; it works while the page is open */ }
      offline.value = false
      known = fresh
      return fresh
    } catch (problem) {
      if (!known || !unreachable(problem)) throw problem
      offline.value = true
      return known
    }
  },
})
keepSession(`/events/door/${id}`)

const last = ref<(Result & { at: string }) | null>(null)
const trouble = ref<{ code: string; text: string }[]>([])
const ask = (s: Scan) => call<Result>('POST', `/api/events/door/${id}/scan`, s, { patience: 6 })
let sending = false
async function flush() {
  if (sending || !waiting.value.length) return
  sending = true
  try {
    for (const s of [...waiting.value]) {
      try {
        // Somebody at the door decided already, so what is left to pay does not stop it now.
        const r = await ask({ ...s, anyway: true })
        if (r.result !== 'IN') trouble.value.push({ code: s.code, text: `${r.name ?? 'Unknown'}: ${RESULTS[r.result]!.title.toLowerCase()}${r.before ? `, ${formatMoment(r.before)}` : ''}` })
      } catch (problem) {
        if (unreachable(problem)) return
        trouble.value.push({ code: s.code, text: (problem as Error).message })
      }
      waiting.value = waiting.value.filter((x) => x.code !== s.code || x.at !== s.at)
      keep()
    }
    await refetch()
  } finally { sending = false }
}
const timer = setInterval(flush, 15_000)
window.addEventListener('online', flush)
onBeforeUnmount(() => { clearInterval(timer); window.removeEventListener('online', flush) })
void flush()

async function scan(typed: string, anyway = false) {
  const s: Scan = { code: clean(typed), at: new Date().toISOString(), anyway }
  let r: Result
  try {
    r = await ask(s)
    offline.value = false
  } catch (problem) {
    if (!unreachable(problem) || !d.value) { await attempt(() => Promise.reject(problem)); return }
    offline.value = true
    r = decide(d.value, waiting.value, s.code, anyway)
    if (r.result === 'IN') { waiting.value.push(s); keep() }
  }
  last.value = { ...r, at: s.at }
  navigator.vibrate?.(r.result === 'IN' ? 60 : [120, 80, 120])
  if (!offline.value) void refetch()
}
const search = ref('')
const isIn = (g: Guest) => (d.value!.daily ? g.today : g.state === 'USED') || waiting.value.some((s) => s.code === g.code)
const found = computed(() => { const q = search.value.trim().toLowerCase(); return (d.value?.guests ?? []).filter((g) => !q || [g.name, g.buyer, g.number, g.code, g.seat ?? ''].some((t) => t.toLowerCase().includes(q))) })
const came = computed(() => d.value?.guests.filter(isIn).length ?? 0)
const back = (g: Guest) => attempt(async () => { await post(`/api/events/door/${id}/back`, { code: g.code }); last.value = null; await refetch() }, `${g.name} is not in any more`)
</script>

<template>
  <PageHeader title="Door" :note="d ? `${d.name}, ${formatMoment(d.startsAt)}` : ''" :back="{ to: '/events/on', title: 'What is on' }"><UButton v-if="can('events.desk.sell')" color="neutral" variant="outline" icon="i-lucide-ticket" :to="`/events/desk/${id}`">Sell tickets</UButton></PageHeader>
  <p v-if="error && !d" role="alert" class="text-bad">{{ error.message }}</p>
  <USkeleton v-else-if="!d" class="h-96 rounded-xl" aria-label="Loading" />
  <p v-else-if="d.state === 'CANCELLED'" class="panel p-5 text-sm">This event was called off.</p>
  <div v-else class="grid grid-cols-1 items-start gap-4 text-sm lg:grid-cols-2">
    <div class="space-y-4">
      <p v-if="offline || waiting.length" role="status" class="rounded-md bg-warning/10 p-3">{{ offline ? 'No connection. You can go on: the list on this device decides.' : 'Sending what was scanned without a connection.' }}<template v-if="waiting.length"> {{ many(waiting.length, 'scan') }} to send.</template><template v-if="offline"> Tickets sold since then, and guests let in at another door, are not known here.</template></p>
      <section class="panel p-4" aria-label="Scan"><ScanBox button="Check" @scan="scan($event)" /></section>
      <section v-if="last" class="panel border-l-4 p-5" :class="RESULTS[last.result]!.good ? 'border-l-success' : 'border-l-error'" role="status" aria-live="assertive"><p class="flex items-center gap-2 text-2xl font-semibold"><UIcon :name="RESULTS[last.result]!.good ? 'i-lucide-circle-check' : 'i-lucide-circle-x'" class="size-7 shrink-0" :class="RESULTS[last.result]!.good ? 'text-success' : 'text-bad'" />{{ RESULTS[last.result]!.title }}</p>
        <p v-if="last.name" class="mt-2 text-lg break-words">{{ last.name }}</p><p v-if="last.kind">{{ [last.kind, last.seat].filter(Boolean).join(', ') }}</p><p v-if="last.before" class="text-quiet">Came in {{ formatMoment(last.before) }}</p><p v-if="last.event">{{ last.event }}</p><p v-if="last.result === 'UNKNOWN'" class="text-quiet">{{ last.code }}{{ offline ? '. It may have been sold after the connection was lost.' : '' }}</p><p v-if="last.toPay">{{ formatMoney(last.toPay) }} to pay</p>
        <UButton v-if="last.result === 'PAY'" class="mt-3 min-h-11" color="neutral" variant="outline" @click="scan(last!.code, true)">Let them in anyway</UButton></section>
      <section v-if="trouble.length" class="panel p-4" aria-label="To look at"><h2 class="font-semibold">Let in without a connection, but</h2><ul class="mt-2 space-y-1"><li v-for="t in trouble" :key="t.code + t.text">{{ t.text }} <span class="text-quiet">{{ t.code }}</span></li></ul><button type="button" class="link mt-2" @click="trouble = []">Close</button></section>
    </div>
    <section class="panel p-4" aria-label="Guests"><div class="flex items-baseline justify-between gap-3"><h2 class="font-semibold">Guests</h2><p class="tabular-nums">{{ came }} of {{ d.all }} came in{{ d.daily ? ' today' : '' }}</p></div>
      <input v-model="search" type="search" class="input mt-3" aria-label="Find a guest" placeholder="Name, booking or seat"><p v-if="!found.length" class="mt-3 text-quiet">{{ d.guests.length ? 'Nobody with this name.' : 'No ticket was sold yet.' }}</p>
      <ul class="mt-2 divide-y divide-line"><li v-for="g in found.slice(0, 100)" :key="g.id" class="flex items-center justify-between gap-3 py-2.5"><div class="min-w-0"><p class="font-medium break-words">{{ g.name }}</p><p class="text-quiet">{{ [g.kind, g.seat, g.number, g.buyer === g.name ? '' : `bought by ${g.buyer}`].filter(Boolean).join(', ') }}</p><p v-if="g.toPay && !isIn(g)">{{ formatMoney(g.toPay) }} to pay</p></div>
        <UButton v-if="!isIn(g)" color="neutral" variant="outline" class="min-h-11 shrink-0" :aria-label="`Let ${g.name} in`" @click="scan(g.code)">Let in</UButton><span v-else class="shrink-0 text-right"><span class="flex items-center gap-1"><UIcon name="i-lucide-check" class="size-4 text-success" />In</span><button v-if="!offline && !waiting.some((s) => s.code === g.code)" type="button" class="link" :aria-label="`${g.name} did not come in`" @click="back(g)">Undo</button></span></li></ul>
      <p v-if="found.length > 100" class="mt-2 text-quiet">{{ found.length - 100 }} more. Type a name to find them.</p></section>
  </div>
</template>
