<script setup lang="ts">
import { computed, ref } from 'vue'
import { formatDate, formatNumber } from '../../core/format'
import OfflinePage from '../../core/ui/OfflinePage.vue'
import ScanBox from '../../core/ui/ScanBox.vue'
import type { Scanned } from './scan'
import { scan, warehouse, type Doc, type Line, type Phone } from './warehouse'

/** Receiving and picking that goes on where the connection ends, such as at the back of a warehouse. */
const work = warehouse()
const groups = [{ type: 'inventory.receipt', title: 'Receive', empty: 'No goods are expected.', finish: 'Receive these goods' }, { type: 'inventory.delivery', title: 'Pick', empty: 'Nothing is ready to pick.', finish: 'Deliver these goods' }] as const
const doc = ref<Doc | null>(null)
const lines = ref<Line[]>([])
const last = ref<{ text: string; bad: boolean; line: number | null } | null>(null)
const item = ref<Scanned | null>(null)
const sure = ref(false)
const group = computed(() => groups.find((g) => g.type === doc.value?.type))
const done = (d: Doc) => d.lines.filter((l) => Number(l.done) >= Number(l.quantity)).length
function open(d: Doc) {
  doc.value = d
  lines.value = d.lines.map((l) => ({ ...l, lots: [...l.lots] }))
  last.value = item.value = null
  sure.value = false
  scrollTo(0, 0)
}
const changed = computed(() => !!doc.value && lines.value.some((l, i) => l.done !== doc.value!.lines[i]!.done || l.lots.join() !== doc.value!.lines[i]!.lots.join()))
const short = computed(() => lines.value.some((l) => Number(l.done) < Number(l.quantity)))
const wrong = computed(() => lines.value.find((l) => !/^\d+([.,]\d+)?$/.test(l.done.trim() || '0')))
function read(phone: Phone, code: string) {
  const said = scan(phone, doc.value!, lines.value, code, item.value)
  item.value = said.item
  last.value = said
  sure.value = false
  navigator.vibrate?.(said.bad ? [80, 60, 80] : 40)
}
async function keep(finish: boolean) {
  const d = doc.value!
  if (finish && short.value && !sure.value) return void (sure.value = true)
  if (finish || changed.value) await work.add(`${group.value!.title} ${d.order ?? d.number}${d.who ? `, ${d.who}` : ''}`, d.id, { type: d.type, finish, lines: lines.value.map((l, i) => ({ itemId: l.itemId, before: d.lines[i]!.done, done: (l.done.trim() || '0').replace(',', '.'), lots: l.lots })) })
  doc.value = null
}
</script>

<template>
  <OfflinePage v-slot="{ known }" title="Warehouse" :note="doc ? [group!.title, doc.order ?? doc.number].join(' ') : undefined" :work :back="!!doc" @back="wrong ? (doc = null) : keep(false)">
    <template v-if="!doc">
      <section v-for="g in groups" :key="g.type" class="panel p-4" :aria-label="g.title">
        <h2 class="font-semibold">{{ g.title }}</h2>
        <ul v-if="known.docs.some((d) => d.type === g.type)" class="mt-2 divide-y divide-line">
          <li v-for="d in known.docs.filter((x) => x.type === g.type)" :key="d.id"><button type="button" class="flex min-h-14 w-full items-center justify-between gap-3 py-2 text-left text-sm" @click="open(d)"><span class="min-w-0"><span class="block truncate font-medium">{{ d.who ?? d.number }}</span><span class="text-quiet">{{ [d.order ?? d.number, formatDate(d.date)].join(', ') }}</span></span><span class="shrink-0 text-quiet tabular-nums">{{ done(d) }} of {{ d.lines.length }}</span></button></li>
        </ul>
        <p v-else class="mt-2 text-sm text-quiet">{{ g.empty }}</p>
      </section>
    </template>
    <template v-else>
      <section class="panel p-4" aria-label="Scan"><ScanBox @scan="(code) => read(known, code)" /><p v-if="last" aria-live="polite" class="mt-3 font-medium break-words" :class="last.bad ? 'text-bad' : ''">{{ last.text }}</p></section>
      <section v-if="doc.places.length" class="panel p-4 text-sm" aria-label="Where to find it"><h2 class="font-semibold">Where to find it</h2><ul class="mt-2 space-y-1.5"><li v-for="(p, i) in doc.places" :key="i" class="flex justify-between gap-3"><span class="min-w-0 break-words"><b class="font-medium">{{ p.place }}</b>: {{ p.item }}{{ p.lot ? `, ${p.lot}` : '' }}</span><span class="shrink-0 tabular-nums">{{ formatNumber(p.quantity) }} {{ p.unit }}</span></li></ul></section>
      <ul class="panel divide-y divide-line" aria-label="Goods">
        <li v-for="(l, i) in lines" :key="i" class="flex items-center gap-3 p-4 text-sm" :class="last?.line === i ? 'bg-raised' : ''">
          <div class="min-w-0 flex-1"><p class="font-medium break-words">{{ l.itemName }}</p><p v-if="l.lots.length" class="break-words text-quiet">{{ l.lots.join(', ') }}</p><p class="text-quiet">{{ l.unitName }}</p></div>
          <input v-model="l.done" class="input w-20 text-right tabular-nums" inputmode="decimal" :aria-label="`${group!.title}: ${l.itemName}`" @input="sure = false" /><span class="w-12 shrink-0 text-quiet tabular-nums">of {{ formatNumber(l.quantity) }}</span>
        </li>
      </ul>
      <p v-if="wrong" role="alert" class="text-sm text-bad">Enter a number for {{ wrong.itemName }}.</p>
      <p v-if="sure" role="status" class="text-sm">Not everything is there. The rest stays open for later. Press again to go on.</p>
      <div class="grid gap-2"><UButton v-if="doc.mayFinish" block size="lg" :disabled="!!wrong" @click="keep(true)">{{ sure ? 'Yes, go on' : group!.finish }}</UButton><UButton block size="lg" color="neutral" variant="outline" :disabled="!!wrong || !changed" @click="keep(false)">Save for later</UButton></div>
    </template>
  </OfflinePage>
</template>
