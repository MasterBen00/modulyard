<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, nextTick, onBeforeUnmount, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { get, post, put } from '../../core/api'
import { can } from '../../core/session'
import { formatDate, formatNumber } from '../../core/format'
import type { One, Rec, Values } from '../../core/records/types'
import FormField from '../../core/ui/FormField.vue'
import PageHeader from '../../core/ui/PageHeader.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'
import { count, type Scanned, type Work } from './scan'

const works: (Work & { title: string; empty: string; states: string[]; finish: { action: string; title: string } })[] = [
  { type: 'inventory.receipt', field: 'received', title: 'Receive', empty: 'No goods are expected.', states: ['WAITING'], finish: { action: 'receive', title: 'Receive what was scanned' } },
  { type: 'inventory.delivery', field: 'picked', title: 'Pick', empty: 'Nothing waits to be delivered.', states: ['READY', 'WAITING'], finish: { action: 'deliver', title: 'Deliver what was scanned' } },
  { type: 'inventory.stock_count', field: 'counted', title: 'Count', empty: 'No count is going on.', states: ['COUNTING'], finish: { action: 'finish', title: 'Finish counting' } },
]
const route = useRoute()
const router = useRouter()
const client = useQueryClient()
const work = computed(() => works.find((w) => w.type === route.params.type))
const id = computed(() => (route.params.id as string) || null)

const lists = useQuery({
  queryKey: ['list', 'scan'], enabled: computed(() => !id.value),
  queryFn: () => Promise.all(works.filter((w) => can(`${w.type}.view`)).map(async (w) => ({ ...w, rows: (await Promise.all(w.states.map((s) => post<{ rows: Rec[] }>(`/api/records/${w.type}/find`, { filters: [{ field: 'state', operator: 'is', value: s }], size: 50 }).then((r) => r.rows, () => [])))).flat() }))),
})
const doc = useQuery({ queryKey: computed(() => ['record', route.params.type, id.value]), enabled: computed(() => !!id.value && !!work.value), queryFn: () => get<One>(`/api/records/${work.value!.type}/${id.value}`) })
const picks = useQuery({
  queryKey: computed(() => ['picks', id.value]), enabled: computed(() => !!id.value && work.value?.field === 'picked'), retry: false,
  queryFn: () => get<{ result: { rows: { values: unknown[] }[] } }>(`/api/reports/inventory.pick_list?delivery=${id.value}`),
})
const lines = ref<Values[]>([])
const changed = ref(false)
watch(() => doc.data.value?.record, (record) => {
  if (!record || changed.value) return
  // Only what is scanned counts here, so an untouched line starts at nothing. In a count, empty means "not looked at yet".
  lines.value = ((record.values.lines as Values[]) ?? []).map((l) => ({ ...l, [work.value!.field]: l[work.value!.field] ?? (work.value!.field === 'counted' ? null : '0') }))
}, { immediate: true })
watch(id, () => { changed.value = false; lines.value = []; last.value = null; place.value = null; item.value = null; stopCamera() })

const code = ref('')
const box = ref<HTMLInputElement | null>(null)
const last = ref<{ text: string; bad: boolean; line: number | null } | null>(null)
const place = ref<{ id: string; name: string } | null>(null)
const item = ref<Scanned | null>(null)
let queue = Promise.resolve()
const scan = (text: string) => { if (text.trim()) queue = queue.then(() => read(text.trim())) }
function submit() {
  scan(code.value)
  code.value = ''
  void nextTick(() => box.value?.focus())
}
async function read(text: string) {
  let found: Scanned
  try {
    found = await get<Scanned>(`/api/inventory/scan?code=${encodeURIComponent(text)}`)
  } catch (error) {
    // A new batch or serial number is not known yet, so it belongs to the item that was scanned before it.
    if (work.value?.field !== 'received' || !item.value || item.value.tracking === 'NONE') return say((error as Error).message, true)
    found = { ...item.value, kind: 'LOT', lot: text, quantity: '1' }
  }
  if (found.kind === 'PLACE') {
    place.value = { id: found.location!, name: found.locationName! }
    return say(`You are at ${found.locationName}.`, false)
  }
  if (found.kind === 'ITEM') item.value = found
  const result = count(work.value!, lines.value, found, place.value?.id ?? null)
  if (typeof result === 'string') return say(result, !result.startsWith('Scan the '))
  changed.value = true
  say(`${found.itemName}${found.lot ? `, ${found.lot}` : ''}: ${formatNumber(lines.value[result]![work.value!.field] as string)}`, false, result)
}
function say(text: string, bad: boolean, line: number | null = null) {
  last.value = { text, bad, line }
  navigator.vibrate?.(bad ? [80, 60, 80] : 40)
}

const form = useForm()
async function save(finish: boolean) {
  const w = work.value!
  const path = `/api/records/${w.type}/${id.value}`
  const ok = await form.submit(async () => {
    const clean = lines.value.map((l) => Object.fromEntries(Object.entries(l).filter(([k]) => !k.endsWith('Label'))))
    await put(path, { version: doc.data.value!.record.version, values: { lines: clean } })
    changed.value = false
    if (finish) await post(`${path}/actions/${w.finish.action}`)
  })
  await client.invalidateQueries()
  if (!ok) return
  toast(finish ? `${w.title}: done` : 'Saved')
  if (finish) await router.push(`/r/${w.type}/${id.value}`)
}
const problem = computed(() => Object.values(form.fields.value)[0] ?? form.problem.value)

interface Detector { detect(source: HTMLVideoElement): Promise<{ rawValue: string }[]> }
const Reader = (window as unknown as { BarcodeDetector?: new () => Detector }).BarcodeDetector
const canFilm = !!Reader && !!navigator.mediaDevices
const video = ref<HTMLVideoElement | null>(null)
const filming = ref(false)
let film: MediaStream | null = null
async function startCamera() {
  try {
    film = await navigator.mediaDevices.getUserMedia({ video: { facingMode: 'environment' } })
  } catch {
    return say('The camera is not available. Allow it in your browser, or type the code.', true)
  }
  filming.value = true
  await nextTick()
  if (!video.value) return stopCamera()
  video.value.srcObject = film
  await video.value.play()
  const reader = new Reader!()
  let before = ''
  let since = 0
  while (filming.value && video.value) {
    const seen = (await reader.detect(video.value).catch(() => []))[0]?.rawValue
    // The same label stays in view for a while. Count it again only after it was away or two seconds passed.
    if (seen && (seen !== before || Date.now() - since > 2000)) {
      scan(seen)
      since = Date.now()
    }
    before = seen ?? ''
    await new Promise((done) => setTimeout(done, 200))
  }
}
function stopCamera() {
  filming.value = false
  film?.getTracks().forEach((t) => t.stop())
  film = null
}
onBeforeUnmount(stopCamera)
const label = (row: Rec) => [row.labels.contactId ?? row.labels.warehouseId, row.values.orderNumber].filter(Boolean).join(', ')
</script>

<template>
  <template v-if="!id || !work">
    <PageHeader title="Scan" note="Choose what you are working on." />
    <p v-if="lists.error.value" role="alert" class="text-bad">{{ lists.error.value.message }}</p>
    <div v-else class="grid gap-6 lg:grid-cols-3">
      <section v-for="w in lists.data.value" :key="w.type" class="panel p-4" :aria-label="w.title">
        <h2 class="font-semibold">{{ w.title }}</h2>
        <ul v-if="w.rows.length" class="mt-2 divide-y divide-line">
          <li v-for="row in w.rows" :key="row.id"><RouterLink :to="`/inventory/scan/${w.type}/${row.id}`" class="flex min-h-11 items-center justify-between gap-3 py-2 text-sm hover:text-brand"><span class="min-w-0"><span class="block truncate font-medium">{{ label(row) }}</span><span class="text-quiet">{{ formatDate(row.values.date as string) }}</span></span><UIcon name="i-lucide-chevron-right" class="size-4 shrink-0 text-quiet" /></RouterLink></li>
        </ul>
        <p v-else class="mt-2 text-sm text-quiet">{{ w.empty }}</p>
      </section>
    </div>
  </template>
  <div v-else class="mx-auto max-w-2xl">
    <PageHeader :title="work.title" :note="doc.data.value ? label(doc.data.value.record) : undefined" :back="{ to: '/inventory/scan', title: 'Scan' }" />
    <p v-if="doc.error.value" role="alert" class="text-bad">{{ doc.error.value.message }}</p>
    <template v-else-if="doc.data.value">
      <p v-if="doc.data.value.lockReason" class="panel p-4 text-sm">{{ doc.data.value.lockReason }}</p>
      <template v-else>
        <form class="panel space-y-3 p-4" @submit.prevent="submit">
          <video v-if="filming" ref="video" class="max-h-64 w-full rounded-lg bg-black object-cover" muted playsinline />
          <FormField v-slot="x" label="Scan or type a code"><input :id="x.id" ref="box" v-model="code" class="input" autocomplete="off" autocapitalize="off" enterkeyhint="done" autofocus /></FormField>
          <p v-if="last" aria-live="polite" class="text-base font-medium" :class="last.bad ? 'text-bad' : ''">{{ last.text }}</p>
          <p v-if="place && work.field === 'counted'" class="text-sm text-quiet">Counting at {{ place.name }}. <button type="button" class="link" @click="place = null">Count everywhere</button></p>
          <div class="flex flex-wrap gap-2">
            <UButton type="submit">Add</UButton>
            <UButton v-if="canFilm" color="neutral" variant="outline" icon="i-lucide-camera" @click="filming ? stopCamera() : startCamera()">{{ filming ? 'Stop the camera' : 'Use the camera' }}</UButton>
          </div>
        </form>
        <section v-if="picks.data.value?.result.rows.length" class="panel mt-4 p-4 text-sm" aria-label="Where to find it">
          <h2 class="font-semibold">Where to find it</h2>
          <ul class="mt-2 space-y-1"><li v-for="(row, i) in picks.data.value.result.rows" :key="i" class="flex justify-between gap-3"><span>{{ row.values[0] }}<span class="text-quiet">: {{ row.values[1] }}{{ row.values[3] ? `, ${row.values[3]}` : '' }}</span></span><span class="tabular-nums">{{ formatNumber(row.values[4] as string) }}</span></li></ul>
        </section>
        <ul class="panel mt-4 divide-y divide-line" aria-label="Goods">
          <li v-for="(line, i) in lines" :key="(line.id as string) ?? i" class="flex items-center gap-3 p-4 text-sm" :class="last?.line === i && 'bg-raised'">
            <div class="min-w-0 flex-1">
              <p class="font-medium break-words">{{ line.itemIdLabel }}</p>
              <p class="text-quiet">{{ [line.locationIdLabel, line.lot, line.unitIdLabel, ((line.lots as string[]) ?? []).join(', ')].filter(Boolean).join(', ') }}</p>
            </div>
            <input v-model="line[work.field]" class="input w-24 text-right tabular-nums" inputmode="decimal" :aria-label="`${work.title}: ${line.itemIdLabel}`" @input="changed = true" />
            <span v-if="work.field !== 'counted' || line.expected" class="w-14 shrink-0 text-quiet tabular-nums">of {{ formatNumber((work.field === 'counted' ? line.expected : line.quantity) as string) }}</span>
          </li>
        </ul>
        <p v-if="problem" role="alert" class="mt-4 text-sm text-bad">{{ problem }}</p>
        <div class="mt-4 flex flex-wrap gap-2">
          <UButton :loading="form.busy.value" @click="save(true)">{{ work.finish.title }}</UButton>
          <UButton color="neutral" variant="outline" :disabled="!changed" :loading="form.busy.value" @click="save(false)">Save for later</UButton>
        </div>
      </template>
    </template>
  </div>
</template>
