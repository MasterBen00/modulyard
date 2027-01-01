<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { get, post } from '../../core/api'
import { formatMoment, formatMoney } from '../../core/format'
import { me } from '../../core/session'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import PageHeader from '../../core/ui/PageHeader.vue'
import ScanBox from '../../core/ui/ScanBox.vue'
import { attempt } from '../../core/ui/toast'
import { COLUMNS, OUTCOMES, STATES, many, targets, type Card, type Person } from './kit'

/** Everything that is in the shop, by where it is. Cards are dragged, or moved with the list on the card. */
const client = useQueryClient()
const router = useRouter()
const { data: b, error } = useQuery({ queryKey: ['repairs', 'board'], queryFn: () => get<{ cards: Card[]; people: Person[]; canBench: boolean; canDesk: boolean }>('/api/repairs/board'), refetchInterval: 30_000 })
const who = ref(localStorage.getItem('repairs-who') ?? '')
watch(who, (v) => localStorage.setItem('repairs-who', v))
const search = ref('')
const scanning = ref(false)
const cards = computed(() => {
  const q = search.value.trim().toLowerCase()
  return (b.value?.cards ?? []).filter((c) => (!who.value || (who.value === 'NOBODY' ? !c.technician : c.technician === who.value)) && (!q || [c.number, c.device, c.contact, c.shelf, c.kind].some((t) => t?.toLowerCase().includes(q))))
})
const inside = (state: string) => cards.value.filter((c) => c.state === state)
const late = computed(() => cards.value.filter((c) => c.late).length)
const canMove = computed(() => b.value?.canBench || b.value?.canDesk)

const dragged = ref<Card | null>(null)
const over = ref('')
const asking = ref<{ card: Card; to: 'QUOTED' | 'READY' } | null>(null)
const refresh = () => Promise.all(['repairs', 'record', 'list', 'side'].map((k) => client.invalidateQueries({ queryKey: [k] })))
async function move(card: Card, to: string) {
  if (!targets(card.state).includes(to)) return
  if (to === 'QUOTED' || to === 'READY') { asking.value = { card, to }; return }
  await attempt(async () => { await post(`/api/repairs/jobs/${card.id}/move`, { to }) }, `${card.number}: ${STATES[to]}`)
  await refresh()
}
function drop(to: string) { const c = dragged.value; dragged.value = null; over.value = ''; if (c) void move(c, to) }
async function answer(work: () => Promise<unknown>, done: string) { if (await attempt(work, done)) asking.value = null; await refresh() }
const send = () => answer(() => post(`/api/records/repairs.job/${asking.value!.card.id}/actions/quote`), 'The price is on its way')
const ready = (outcome: string) => answer(() => post(`/api/repairs/jobs/${asking.value!.card.id}/ready`, { outcome }), 'The customer knows that it is ready')
function picked(event: globalThis.Event, card: Card) { const box = event.target as HTMLSelectElement; const to = box.value; box.value = ''; void move(card, to) }
const scan = (code: string) => router.push(`/repairs/scan/${encodeURIComponent(code.split('/').at(-1)!)}`)
</script>

<template>
  <PageHeader title="Board" :note="b ? `${many(b.cards.length, 'repair')} in the shop${late ? `, ${late} late` : ''}` : undefined"><UButton color="neutral" variant="outline" icon="i-lucide-scan-line" @click="scanning = true">Scan a label</UButton><UButton v-if="b?.canDesk" icon="i-lucide-package-plus" to="/repairs/new">Take something in</UButton></PageHeader>
  <p v-if="error && !b" role="alert" class="text-bad">{{ error.message }}</p>
  <USkeleton v-else-if="!b" class="h-96 w-full rounded-xl" aria-label="Loading" />
  <template v-else>
    <div class="mb-4 flex flex-wrap gap-3 text-sm">
      <input v-model="search" type="search" class="input w-full sm:w-64" placeholder="Number, customer, shelf" aria-label="Look for a repair">
      <select v-model="who" class="input w-full sm:w-56" aria-label="Whose repairs"><option value="">Everybody</option><option :value="me?.userId">Mine</option><option value="NOBODY">Nobody has them</option><option v-for="p in b.people.filter((x) => x.id !== me?.userId)" :key="p.id" :value="p.id">{{ p.name }}</option></select>
    </div>
    <div class="-mx-4 overflow-x-auto px-4 pb-4 sm:mx-0 sm:px-0" tabindex="0" role="region" aria-label="All places of the board">
      <div class="flex min-w-max items-start gap-3">
        <section v-for="[key, title] in COLUMNS" :key="key" class="w-64 shrink-0 rounded-lg border bg-canvas p-2 text-sm transition-colors" :class="dragged && targets(dragged.state).includes(key) ? (over === key ? 'border-brand bg-brand/10' : 'border-dashed border-brand/50') : 'border-line'" :aria-label="title"
          @dragover="dragged && targets(dragged.state).includes(key) && ($event.preventDefault(), (over = key))" @dragleave="over === key && (over = '')" @drop.prevent="drop(key)">
          <h2 class="flex items-center justify-between px-1 pb-2 font-semibold">{{ title }}<span class="rounded-full bg-panel px-2 text-xs font-normal text-quiet">{{ inside(key).length }}</span></h2>
          <div class="min-h-16 space-y-2">
            <article v-for="c in inside(key)" :key="c.id" class="panel border-l-4 p-3" :class="[c.late ? 'border-l-(--ui-error)' : c.priority === 'NOW' ? 'border-l-(--ui-warning)' : 'border-l-transparent', canMove && c.state !== 'READY' && 'cursor-grab', dragged?.id === c.id && 'opacity-50']" :draggable="canMove && c.state !== 'READY'" :aria-label="`${c.number}, ${c.device}`" @dragstart="dragged = c" @dragend="dragged = null; over = ''">
              <div class="flex items-start justify-between gap-2"><RouterLink :to="`/r/repairs.job/${c.id}`" class="link font-medium" draggable="false">{{ c.device }}</RouterLink><span v-if="c.unseen" class="inline-flex items-center gap-1 rounded-full bg-brand px-1.5 text-xs text-white dark:text-black" :title="many(c.unseen, 'new message')"><UIcon name="i-lucide-message-circle" class="size-3" />{{ c.unseen }}</span></div>
              <p class="truncate">{{ c.contact }}</p>
              <p class="mt-1 flex flex-wrap gap-x-2 text-xs text-quiet"><span>{{ c.number }}</span><span v-if="c.shelf">{{ c.shelf }}</span><span v-if="Number(c.total)">{{ formatMoney(c.total) }}</span></p>
              <ul class="mt-1.5 space-y-0.5 text-xs">
                <li v-if="c.priority !== 'NORMAL'" class="text-warning">{{ c.priority === 'NOW' ? 'Now' : 'Soon' }}</li>
                <li v-if="c.warranty === 'OURS'" class="text-warning">Our warranty</li>
                <li v-if="c.needsYes && !['BOOKED', 'RECEIVED', 'CHECKING', 'QUOTED'].includes(c.state)" class="text-bad">Over the agreed price</li>
                <li v-if="c.state === 'READY' && c.outcome !== 'FIXED'">{{ OUTCOMES[c.outcome!] }}</li>
                <li v-if="c.promisedAt && c.state !== 'READY'" :class="c.late && 'text-bad'">{{ c.late ? 'Late, promised for' : 'Promised for' }} {{ formatMoment(c.promisedAt) }}</li>
                <li v-if="c.state === 'BOOKED' && c.comesAt">Comes {{ formatMoment(c.comesAt) }}</li>
                <li v-if="c.days >= 2" class="text-quiet">Here in this place for {{ many(c.days, 'day') }}</li>
                <li v-if="c.technicianName" class="flex items-center gap-1 text-quiet"><UIcon :name="c.running ? 'i-lucide-timer' : 'i-lucide-user'" class="size-3.5" :class="c.running && 'text-success'" />{{ c.technicianName }}{{ c.running ? ', at work now' : '' }}</li>
              </ul>
              <select v-if="canMove && targets(c.state).length" class="input mt-2 py-1 text-xs" :aria-label="`Move ${c.number}`" @change="picked($event, c)"><option value="">Move to</option><option v-for="t in targets(c.state)" :key="t" :value="t">{{ STATES[t] }}</option></select>
            </article>
          </div>
        </section>
      </div>
    </div>
  </template>
  <ModalDialog v-if="asking" :title="asking.to === 'QUOTED' ? `Send the price for ${asking.card.number}` : `How did ${asking.card.number} end?`" @close="asking = null">
    <div v-if="asking.to === 'QUOTED'" class="space-y-4 text-sm"><p>{{ asking.card.contact }} gets {{ formatMoney(asking.card.total) }} by email, and says yes or no on the page of the repair.</p><div class="flex justify-end gap-2"><UButton color="neutral" variant="outline" @click="asking = null">Not yet</UButton><UButton :disabled="!Number(asking.card.total)" @click="send">Send the price</UButton></div></div>
    <div v-else class="space-y-3 text-sm"><p>{{ asking.card.contact }} gets an email that it can be collected. Parts leave the stock, and the price goes on the bill.</p><div class="flex flex-wrap gap-2"><UButton @click="ready('FIXED')">It is repaired</UButton><UButton color="neutral" variant="outline" @click="ready('NOT_FIXED')">Could not be repaired</UButton></div></div>
  </ModalDialog>
  <ModalDialog v-if="scanning" title="Scan a label" @close="scanning = false"><ScanBox @scan="scan" /></ModalDialog>
</template>
