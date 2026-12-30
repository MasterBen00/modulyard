<script setup lang="ts">
import { computed, ref } from 'vue'
import { formatDate, formatMoney, formatNumber } from '../../core/format'
import { newKey } from '../../core/offline'
import OfflinePage from '../../core/ui/OfflinePage.vue'
import TextField from '../../core/ui/TextField.vue'
import { attempt } from '../../core/ui/toast'
import { myRoad, results, search, type Phone, type Result, type Stop } from './road'

/** The round of a seller. Customers in the order of the visits, and their orders, also without a connection. */
const work = myRoad()
const known = computed<Phone | null>(() => work.shown.value)
const day = ref(0)
const selectedStop = ref<Stop | null>(null)
const customer = (id: string) => known.value?.customers.find((c) => c.id === id)
const at = computed(() => {
  const stop = selectedStop.value
  const current = stop && customer(stop.contactId)
  return stop && current ? { stop, customer: current } : null
})
const item = computed(() => new Map(known.value?.items.map((i) => [i.id, i])))
const done = (id: string) => known.value?.done.filter((d) => d.contactId === id) ?? []

const lines = ref<{ itemId: string; quantity: string }[]>([])
const typed = ref('')
const note = ref('')
const problem = ref('')
const found = computed(() => search(known.value?.items ?? [], typed.value).filter((i) => !lines.value.some((l) => l.itemId === i.id)))
const amount = (text: string) => (/^\d+([.,]\d+)?$/.test(text.trim()) ? Number(text.trim().replace(',', '.')) : NaN)
const price = (id: string) => at.value?.customer.usual.find((u) => u.itemId === id)?.price ?? item.value.get(id)?.price ?? null
const total = computed(() => lines.value.reduce((n, l) => n + (amount(l.quantity) || 0) * Number(price(l.itemId) ?? 0), 0))

function visit(stop: Stop) {
  if (!customer(stop.contactId)) return
  selectedStop.value = stop
  lines.value = []
  typed.value = note.value = problem.value = ''
  scrollTo(0, 0)
}
const usual = () => { lines.value = at.value!.customer.usual.filter((u) => item.value.has(u.itemId)).map((u) => ({ itemId: u.itemId, quantity: String(Number(u.quantity)) })) }
function step(line: { quantity: string }, by: number) { line.quantity = String(Math.max(0, (amount(line.quantity) || 0) + by)) }
async function save(result: Result) {
  const ordered = lines.value.filter((l) => amount(l.quantity) !== 0)
  problem.value = result !== 'ORDER' ? '' : !ordered.length ? 'Choose what they order.' : ordered.some((l) => !(amount(l.quantity) > 0)) ? 'Enter a quantity above 0 for each item.' : ''
  if (problem.value) return
  const { customer: c, stop } = at.value!
  const key = newKey()
  if (await attempt(() => work.add(`${results[result]}, ${c.name}`, key, { key, contactId: c.id, roundId: stop.roundId, at: new Date().toISOString(), result, note: note.value.trim() || null, lines: result === 'ORDER' ? ordered.map((l) => ({ itemId: l.itemId, quantity: String(amount(l.quantity)) })) : [] }))) selectedStop.value = null
}
const map = (address: string) => `https://www.google.com/maps/dir/?api=1&destination=${encodeURIComponent(address)}`
</script>

<template>
  <OfflinePage :title="at ? at.customer.name : 'My round'" :work :back="!!at" @back="selectedStop = null">
    <template #default="{ known: phone }">
      <template v-if="at">
        <div class="panel space-y-2 p-4 text-sm">
          <p v-if="at.customer.address">{{ at.customer.address }}</p><p v-if="at.stop.note" class="font-medium">{{ at.stop.note }}</p><p v-if="at.customer.last" class="text-quiet">Last order on {{ formatDate(at.customer.last) }}</p>
          <div class="flex flex-wrap gap-2 pt-1"><UButton v-if="at.customer.address" :to="map(at.customer.address)" target="_blank" color="neutral" variant="outline" icon="i-lucide-navigation" class="min-h-11">Show the way</UButton><UButton v-if="at.customer.phone" :to="`tel:${at.customer.phone.replace(/[^+\d]/g, '')}`" color="neutral" variant="outline" icon="i-lucide-phone" class="min-h-11">Call</UButton><UButton v-if="at.customer.usual.length && !lines.length" color="neutral" variant="outline" icon="i-lucide-repeat" class="min-h-11" @click="usual">Same as last time</UButton></div>
        </div>
        <section class="panel p-4" aria-label="Order">
          <ul v-if="lines.length" class="mb-3 divide-y divide-line text-sm"><li v-for="(l, i) in lines" :key="l.itemId" class="flex items-center gap-2 py-2.5"><span class="min-w-0 flex-1"><span class="block break-words">{{ item.get(l.itemId)?.name }}</span><span class="block text-quiet">{{ price(l.itemId) === null ? 'No price yet' : formatMoney(price(l.itemId)!) }} / {{ item.get(l.itemId)?.unit }}</span></span>
            <UButton color="neutral" variant="outline" icon="i-lucide-minus" class="min-h-11" :aria-label="`One less ${item.get(l.itemId)?.name}`" @click="step(l, -1)" /><input v-model="l.quantity" class="input min-h-11 w-16 text-center" inputmode="decimal" :aria-label="`Quantity of ${item.get(l.itemId)?.name}`" /><UButton color="neutral" variant="outline" icon="i-lucide-plus" class="min-h-11" :aria-label="`One more ${item.get(l.itemId)?.name}`" @click="step(l, 1)" /><UButton color="neutral" variant="ghost" icon="i-lucide-x" class="min-h-11" :aria-label="`Remove ${item.get(l.itemId)?.name}`" @click="lines.splice(i, 1)" /></li></ul>
          <input v-model="typed" type="search" class="input min-h-11" aria-label="Add an item" placeholder="Add an item by name or code" />
          <ul v-if="found.length" class="mt-2 max-h-72 divide-y divide-line overflow-y-auto rounded-lg border border-line text-sm"><li v-for="i in found" :key="i.id"><button type="button" class="flex min-h-11 w-full items-center justify-between gap-3 px-3 py-2 text-left hover:bg-raised" @click="lines.push({ itemId: i.id, quantity: '1' }); typed = ''"><span class="min-w-0 break-words">{{ i.name }}</span><span v-if="i.price" class="shrink-0 text-quiet">{{ formatMoney(i.price) }}</span></button></li></ul>
          <p v-else-if="typed.trim()" class="mt-2 text-sm text-quiet">Nothing found.</p>
          <p v-if="lines.length" class="mt-3 flex justify-between border-t border-line pt-3 font-semibold"><span>About</span><span class="tabular-nums">{{ formatMoney(String(Math.round(total * 100) / 100)) }}</span></p>
          <p v-if="lines.length" class="text-xs text-quiet">Before offers. The final prices are set when the order arrives in the office.</p>
        </section>
        <TextField v-model="note" label="Note" maxlength="2000" />
        <p v-if="problem" role="alert" class="text-sm text-bad">{{ problem }}</p>
        <UButton size="xl" block class="min-h-13" icon="i-lucide-check" @click="save('ORDER')">Save the order</UButton>
        <div v-if="!lines.length" class="grid grid-cols-3 gap-2"><UButton v-for="r in (['NO_ORDER', 'CLOSED', 'NOT_THERE'] as const)" :key="r" color="neutral" variant="outline" class="min-h-11 justify-center" @click="save(r)">{{ results[r] }}</UButton></div>
      </template>
      <template v-else>
        <div class="-mx-4 flex gap-2 overflow-x-auto px-4 pb-1" role="group" aria-label="Day"><UButton v-for="(d, i) in phone.days" :key="d.date" class="min-h-11 shrink-0" :color="i === day ? 'primary' : 'neutral'" :variant="i === day ? 'solid' : 'outline'" :aria-pressed="i === day" @click="day = i">{{ i === 0 ? 'Today' : new Date(`${d.date}T12:00:00Z`).toLocaleDateString('en-GB', { weekday: 'short', day: 'numeric', timeZone: 'UTC' }) }}<span class="opacity-70">({{ d.stops.length }})</span></UButton></div>
        <div v-if="!phone.days[day]?.stops.length" class="panel p-8 text-center"><UIcon name="i-lucide-route" class="size-8 text-quiet" /><h2 class="mt-2 font-semibold">No customers on this day</h2><p class="mt-1 text-sm text-quiet">Your rounds are made in Sales, Rounds.</p></div>
        <ol v-else class="space-y-3"><li v-for="(s, i) in phone.days[day]!.stops" :key="s.roundId + s.contactId"><button type="button" class="panel flex w-full items-start gap-3 p-4 text-left" :disabled="day > 0" :class="{ 'opacity-70': day === 0 && done(s.contactId).length }" @click="visit(s)">
          <span class="grid size-8 shrink-0 place-items-center rounded-full bg-raised text-sm font-semibold"><UIcon v-if="day === 0 && done(s.contactId).length" name="i-lucide-check" class="size-4 text-success" aria-label="Visited" /><template v-else>{{ formatNumber(i + 1) }}</template></span>
          <span class="min-w-0 flex-1"><span class="block font-medium break-words">{{ customer(s.contactId)?.name }}</span><span class="block text-sm text-quiet">{{ customer(s.contactId)?.address }}</span><span v-if="s.note" class="block text-sm">{{ s.note }}</span></span>
          <span v-if="day === 0 && done(s.contactId).length" class="shrink-0 text-right text-sm text-quiet"><span v-for="d in done(s.contactId)" :key="d.key" class="block">{{ d.order ?? results[d.result] }}</span></span></button></li></ol>
      </template>
    </template>
  </OfflinePage>
</template>
