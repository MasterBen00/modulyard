<script setup lang="ts">
import { keepPreviousData, useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get, post, remove } from '../../core/api'
import { formatDate, formatNumber } from '../../core/format'
import LinkInput from '../../core/records/LinkInput.vue'
import { can } from '../../core/session'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import PageHeader from '../../core/ui/PageHeader.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { attempt, toast } from '../../core/ui/toast'
import { daysFrom, remainingHours, share, span, type Maintenance } from './schedule'

/** All open production orders on the hours the work centres have. Trying something changes nothing until it is used. */
interface Block { step: string; centre: string | null; centreName: string | null; from: string; to: string; minutes: string }
interface Row { id: string; number: string; item: string; product: string; quantity: string; unit: string; state: string; urgent: boolean; forWhom: string | null; dueOn: string; startsOn: string; endsOn: string | null; daysLate: number; waitsFor: string | null; missing: string[]; blocks: Block[]; scheduledOn: string | null }
interface Late { order: string; item: string; name: string; unit: string; quantity: string; neededOn: string; expectedOn: string | null; daysLate: number }
interface Plan { today: string; daysOff: number[]; centres: { id: string; name: string; hours: string; load: { day: string; minutes: string }[]; maintenance: Maintenance[] }[]; rows: Row[]; late: Late[]; inTime: number; byHand: boolean }
interface Extra { item: string; name: string; quantity: string; dueOn: string | null }
interface Try { turn: string[]; hours: Record<string, string>; extra: Extra[]; early: boolean }
interface Copy { id: string; name: string; content: Try; by: string | null }

const client = useQueryClient()
const may = computed(() => can('manufacturing.order.run'))
const nothing = (): Try => ({ turn: [], hours: {}, extra: [], early: false })
const trying = ref<Try>(nothing())
const changed = computed(() => !!(trying.value.turn.length || Object.keys(trying.value.hours).length || trying.value.extra.length || trying.value.early))
const { data, error, isFetching } = useQuery({
  queryKey: computed(() => ['list', 'schedule', JSON.stringify(trying.value)]), placeholderData: keepPreviousData, retry: false,
  queryFn: () => (changed.value ? post<Plan>('/api/manufacturing/schedule/try', { ...trying.value, extra: trying.value.extra.map(({ item, quantity, dueOn }) => ({ item, quantity, dueOn })) }) : get<Plan>('/api/manufacturing/schedule')),
})
const { data: copies } = useQuery({ queryKey: ['list', 'schedule-copies'], queryFn: () => get<Copy[]>('/api/manufacturing/schedule/copies') })

const weeks = ref(4)
const days = computed(() => (data.value ? daysFrom(data.value.today, weeks.value * 7) : []))
const lateRows = computed(() => data.value?.rows.filter((r) => r.daysLate > 0 || !r.endsOn).length ?? 0)

const search = ref('')
const allCentres = ref(false)
const shown = computed(() => (data.value?.centres ?? []).filter((c) => allCentres.value || c.load.length || c.maintenance.length || trying.value.hours[c.id] !== undefined))
const most = ref(50)
const found = computed(() => {
  const words = search.value.trim().toLowerCase()
  return (data.value?.rows ?? []).map((r, i) => ({ r, i })).filter(({ r }) => !words || `${r.number} ${r.product} ${r.forWhom ?? ''}`.toLowerCase().includes(words))
})
const dragged = ref<number | null>(null)
const over = ref<number | null>(null)
const said = ref('')
function move(from: number | null, to: number) {
  dragged.value = over.value = null
  const rows = data.value?.rows
  if (from === null || !rows || from === to || to < 0 || to >= rows.length) return
  const ids = rows.map((r) => r.id)
  const [id] = ids.splice(from, 1)
  ids.splice(to, 0, id!)
  trying.value = { ...trying.value, turn: ids }
  said.value = `${rows[from]!.number} is now number ${to + 1} in line`
}
function setHours(id: string, usual: string, text: string) {
  const hours = { ...trying.value.hours }
  const other = data.value?.centres.find((c) => c.id === id)
  if (text === '' || (Number(text) === Number(usual) && !other)) delete hours[id]
  else hours[id] = text
  trying.value = { ...trying.value, hours }
}
async function use() {
  if (await attempt(() => post('/api/manufacturing/schedule/turn', { orders: data.value!.rows.map((r) => r.id).filter((id) => !id.startsWith('00000000-')) }), 'This line is used now')) trying.value = { ...trying.value, turn: [] }
  await client.invalidateQueries({ queryKey: ['list', 'schedule'] })
}
async function automatic() {
  if (await attempt(() => post('/api/manufacturing/schedule/turn', { orders: [] }), 'Urgent and early orders come first again')) trying.value = { ...trying.value, turn: [] }
  await client.invalidateQueries({ queryKey: ['list', 'schedule'] })
}

const adding = ref(false)
const extra = ref({ item: null as string | null, name: '', quantity: '1', dueOn: '' })
const addForm = useForm()
async function add() {
  const next: Extra = { item: extra.value.item ?? '', name: extra.value.name, quantity: extra.value.quantity, dueOn: extra.value.dueOn || null }
  const all = [...trying.value.extra, next]
  if (!(await addForm.submit(() => post('/api/manufacturing/schedule/try', { ...trying.value, extra: all.map((e) => ({ item: e.item || null, quantity: e.quantity || null, dueOn: e.dueOn })) })))) return
  trying.value = { ...trying.value, extra: all }
  adding.value = false
  extra.value = { item: null, name: '', quantity: '1', dueOn: '' }
}

const keeping = ref(false)
const name = ref('')
const keepForm = useForm()
async function keep() {
  if (!(await keepForm.submit(() => post('/api/manufacturing/schedule/copies', { name: name.value, content: trying.value })))) return
  toast('Copy kept')
  keeping.value = false
  await client.invalidateQueries({ queryKey: ['list', 'schedule-copies'] })
}
function open(c: Copy) { trying.value = { ...nothing(), ...c.content, turn: c.content.turn ?? [], hours: c.content.hours ?? {}, extra: c.content.extra ?? [] } }
async function forget(c: Copy) {
  await attempt(() => remove(`/api/manufacturing/schedule/copies/${c.id}`), 'Copy deleted')
  await client.invalidateQueries({ queryKey: ['list', 'schedule-copies'] })
}
const tone = (s: number) => (s > 0.95 ? 'bg-brand text-white dark:text-black' : s > 0.5 ? 'bg-brand/50' : s > 0 ? 'bg-brand/20' : 'bg-raised')
const savingOrder = ref<string | null>(null)
async function applyStart(row: Row) {
  savingOrder.value = row.id
  try {
    await attempt(() => post(`/api/manufacturing/schedule/orders/${row.id}/apply`, { startsOn: row.startsOn }), 'Scheduled start saved')
    await client.invalidateQueries({ queryKey: ['list'] })
  } finally {
    savingOrder.value = null
  }
}
</script>

<template>
  <PageHeader title="Schedule" note="When each production order is ready, with the hours that the work centres really have.">
    <UButton v-if="can('manufacturing.maintenance_window.view')" to="/r/manufacturing.maintenance_window" color="neutral" variant="outline">Maintenance windows</UButton>
    <UButton color="neutral" variant="outline" icon="i-lucide-plus" @click="adding = true">Try a new order</UButton>
    <UButton v-if="may && changed" color="neutral" variant="outline" icon="i-lucide-copy" @click="keeping = true">Keep a copy</UButton>
    <UButton v-if="may && trying.turn.length" icon="i-lucide-check" @click="use">Use this line</UButton>
  </PageHeader>
  <p class="sr-only" aria-live="polite">{{ said }}</p>
  <p v-if="error" role="alert" class="panel mb-4 p-5 text-bad">{{ error.message }}<button v-if="changed" type="button" class="link ml-2" @click="trying = nothing()">Start again</button></p>
  <USkeleton v-else-if="!data" class="h-64 rounded-xl" aria-label="Loading" />
  <div v-if="data" class="space-y-6 text-sm" :class="isFetching && 'opacity-60'">
    <div v-if="changed" class="flex flex-wrap items-center gap-x-4 gap-y-2 rounded-lg border border-brand/40 bg-brand/5 px-4 py-3" role="status">
      <UIcon name="i-lucide-flask-conical" class="size-4 text-brand" />
      <span class="min-w-0 flex-1">You are trying something. Nothing has changed yet{{ trying.extra.length ? `, and ${trying.extra.length === 1 ? 'one order' : `${trying.extra.length} orders`} in here ${trying.extra.length === 1 ? 'does' : 'do'} not exist` : '' }}.</span>
      <button type="button" class="link" @click="trying = nothing()">Back to the real one</button>
    </div>
    <section v-if="data.late.length || data.inTime" class="panel p-5" aria-label="Customer orders">
      <h2 class="font-semibold">Customer orders</h2>
      <p class="text-quiet">{{ data.late.length ? `${data.late.length} ${data.late.length === 1 ? 'row' : 'rows'} will be late, ${data.inTime} in time.` : `All ${data.inTime} rows will be in time.` }}</p>
      <ul v-if="data.late.length" class="mt-3 max-h-72 divide-y divide-line overflow-y-auto" tabindex="0" aria-label="Late customer orders">
        <li v-for="(l, i) in data.late" :key="i" class="flex flex-wrap justify-between gap-x-4 py-2"><span class="min-w-0 break-words"><strong>{{ l.order }}</strong>: {{ formatNumber(l.quantity) }} {{ l.unit }} <RouterLink :to="`/r/catalogue.item/${l.item}`" class="link">{{ l.name }}</RouterLink>, promised for {{ formatDate(l.neededOn) }}</span><span class="text-bad">{{ l.expectedOn ? `there on ${formatDate(l.expectedOn)}, ${l.daysLate} ${l.daysLate === 1 ? 'day' : 'days'} late` : 'nothing planned' }}</span></li>
      </ul>
    </section>

    <UEmpty v-if="!data.rows.length" icon="i-lucide-circle-check" title="No open production orders" description="Plan one, or try a new order here." />
    <section v-else class="panel p-5" aria-label="Orders in line">
      <div class="flex flex-wrap items-start justify-between gap-3">
        <div><h2 class="font-semibold">Orders in line</h2><p class="text-quiet">{{ lateRows ? `${lateRows} of ${data.rows.length} will be late.` : `All ${data.rows.length} will be ready in time.` }} Move an order up to give it the hours first.</p></div>
        <div class="flex flex-wrap items-center gap-3">
          <button v-if="may && data.byHand && !trying.turn.length" type="button" class="link" @click="automatic">Put urgent and early ones first</button>
          <input v-model="search" type="search" class="input w-48" placeholder="Find an order" aria-label="Find an order" />
          <label class="flex items-center gap-2"><input v-model="trying.early" type="checkbox" />Start as early as possible</label>
          <select v-model="weeks" class="input w-auto" aria-label="How far to show"><option :value="2">2 weeks</option><option :value="4">4 weeks</option><option :value="8">8 weeks</option></select>
        </div>
      </div>
      <ol class="mt-3 divide-y divide-line">
        <li v-for="{ r, i } in found.slice(0, most)" :key="r.id" class="grid gap-x-4 gap-y-2 py-3 lg:grid-cols-[20rem_1fr]" :class="over === i && dragged !== null && 'bg-raised'" :draggable="true" @dragstart="dragged = i" @dragend="dragged = over = null" @dragover.prevent="over = i" @drop.prevent="move(dragged, i)">
          <div class="flex min-w-0 gap-2">
            <div class="flex shrink-0 flex-col"><button type="button" class="p-1 text-quiet hover:text-ink disabled:opacity-30" :disabled="i === 0" :aria-label="`Move ${r.number} to the front`" @click="move(i, 0)"><UIcon name="i-lucide-chevrons-up" class="block size-4" /></button><button type="button" class="p-1 text-quiet hover:text-ink disabled:opacity-30" :disabled="i === 0" :aria-label="`Move ${r.number} up`" @click="move(i, i - 1)"><UIcon name="i-lucide-chevron-up" class="block size-4" /></button><button type="button" class="p-1 text-quiet hover:text-ink disabled:opacity-30" :disabled="i === data.rows.length - 1" :aria-label="`Move ${r.number} down`" @click="move(i, i + 1)"><UIcon name="i-lucide-chevron-down" class="block size-4" /></button></div>
            <div class="min-w-0">
              <p class="break-words"><RouterLink v-if="!r.id.startsWith('00000000-')" :to="`/r/manufacturing.order/${r.id}`" class="link" draggable="false">{{ r.number }}</RouterLink><strong v-else>{{ r.number }}</strong> {{ formatNumber(r.quantity) }} {{ r.unit }} {{ r.product }}<UIcon v-if="r.urgent" name="i-lucide-flame" class="ml-1 inline-block size-3.5 text-bad" role="img" aria-label="Urgent" /></p>
              <p :class="r.daysLate || !r.endsOn ? 'text-bad' : 'text-quiet'">{{ r.endsOn ? `Ready ${formatDate(r.endsOn)}` : r.missing.length ? 'Start blocked' : 'Not ready within a year' }}{{ r.endsOn && r.daysLate ? `, ${r.daysLate} ${r.daysLate === 1 ? 'day' : 'days'} late` : '' }}</p>
              <p v-if="r.missing.length" class="break-words text-bad">Missing usable material: {{ r.missing.slice(0, 3).join(', ') }}{{ r.missing.length > 3 ? ` and ${r.missing.length - 3} more` : '' }}</p>
              <p v-else-if="r.waitsFor" class="break-words text-quiet">Waits for {{ r.waitsFor }}</p>
              <p v-if="r.scheduledOn" class="text-quiet">Scheduled for {{ formatDate(r.scheduledOn) }}</p>
              <UButton v-if="may && can('manufacturing.order.edit') && !changed && r.endsOn && !r.missing.length && r.state !== 'DOING' && r.scheduledOn !== r.startsOn" size="xs" color="neutral" variant="outline" :loading="savingOrder === r.id" :disabled="isFetching || !!savingOrder" @click="applyStart(r)">Use forecast start</UButton>
              <p v-if="r.forWhom" class="truncate text-quiet" :title="r.forWhom">For {{ r.forWhom }}</p>
            </div>
          </div>
          <div class="relative hidden min-h-10 self-center rounded bg-raised lg:block" aria-hidden="true">
            <div v-for="(d, n) in days" v-show="data.daysOff.includes(d.week)" :key="d.day" class="absolute inset-y-0 bg-line/60" :style="{ left: `${(n / days.length) * 100}%`, width: `${100 / days.length}%` }" />
            <template v-for="(b, n) in r.blocks" :key="n"><div v-if="span(b.from, b.to, data.today, days.length)" class="absolute inset-y-1.5 overflow-hidden rounded px-1 text-xs leading-7 whitespace-nowrap text-white" :class="r.daysLate ? 'bg-error-700' : b.centre ? 'bg-primary-600' : 'bg-neutral-600'" :style="span(b.from, b.to, data.today, days.length)" :title="`${b.step}${b.centreName ? `, ${b.centreName}` : ''}: ${formatDate(b.from)} to ${formatDate(b.to)}`">{{ b.step }}</div></template>
            <div v-if="span(r.dueOn, r.dueOn, data.today, days.length)" class="absolute inset-y-0 border-r-2 border-ink" :style="span(r.dueOn, r.dueOn, data.today, days.length)" />
          </div>
        </li>
      </ol>
      <p v-if="!found.length" class="py-6 text-center text-quiet">Nothing found.</p>
      <button v-if="found.length > most" type="button" class="link mt-3" @click="most += 50">Show more, {{ found.length - most }} are left</button>
      <p class="mt-3 hidden text-xs text-quiet lg:block">From {{ formatDate(data.today) }}, {{ weeks }} weeks. The dark line is the day it is due. Grey days are free days.</p>
    </section>

    <section v-if="data.centres.length" class="panel p-5" aria-label="Work centres">
      <h2 class="font-semibold">Work centres</h2>
      <p class="text-quiet">How full the next two weeks are. Change the hours to see what overtime would do.</p>
      <ul class="mt-3 divide-y divide-line">
        <li v-for="c in shown" :key="c.id" class="flex flex-wrap items-center gap-x-4 gap-y-2 py-2.5">
          <span class="w-48 min-w-0 break-words">{{ c.name }}</span>
          <label class="flex items-center gap-2 text-quiet"><input class="input w-20 text-right" inputmode="decimal" :value="trying.hours[c.id] ?? String(Number(c.hours))" :aria-label="`Hours a day of ${c.name}`" @change="setHours(c.id, c.hours, ($event.target as HTMLInputElement).value)" />hours a day</label>
          <ol class="flex min-w-0 flex-1 basis-72 gap-0.5" :aria-label="`Use of ${c.name}`">
            <li v-for="d in days.slice(0, 14)" :key="d.day" class="min-w-0 flex-1 rounded py-1.5 text-center text-xs" :class="remainingHours(c, d.day) < Number(c.hours) ? 'bg-warning/20' : tone(share(c, d.day))" :title="`${formatDate(d.day)} · ${data.daysOff.includes(d.week) ? 0 : remainingHours(c, d.day)} working hours · ${Math.round(share(c, d.day) * 100)}% booked`"><span aria-hidden="true">{{ Number(d.day.slice(8)) }}</span><span class="sr-only">{{ formatDate(d.day) }} · {{ data.daysOff.includes(d.week) ? 0 : remainingHours(c, d.day) }} working hours · {{ Math.round(share(c, d.day) * 100) }}% booked</span></li>
          </ol>
          <ul v-if="c.maintenance.length" class="w-full text-sm text-quiet">
            <li v-for="m in c.maintenance" :key="m.id"><RouterLink v-if="can('manufacturing.maintenance_window.view')" class="link" :to="`/r/manufacturing.maintenance_window/${m.id}`">{{ m.name }}</RouterLink><span v-else>{{ m.name }}</span> · {{ formatDate(m.from) }} to {{ formatDate(m.to) }} · {{ m.hoursPerDay === null ? 'Closed' : `${formatNumber(m.hoursPerDay)} hours unavailable per day` }}</li>
          </ul>
        </li>
      </ul>
      <button v-if="shown.length < data.centres.length" type="button" class="link mt-2" @click="allCentres = true">Show {{ data.centres.length - shown.length }} without work</button>
    </section>

    <section v-if="copies?.length" class="panel p-5" aria-label="Kept copies">
      <h2 class="font-semibold">Kept copies</h2>
      <ul class="mt-2 divide-y divide-line"><li v-for="c in copies" :key="c.id" class="flex items-center justify-between gap-3 py-2"><button type="button" class="link min-w-0 text-left break-words" @click="open(c)">{{ c.name }}</button><span class="flex shrink-0 items-center gap-3 text-quiet">{{ c.by }}<UButton v-if="may" size="sm" color="neutral" variant="ghost" icon="i-lucide-trash-2" :aria-label="`Delete ${c.name}`" @click="forget(c)" /></span></li></ul>
    </section>
  </div>

  <ModalDialog v-if="adding" title="Try a new order" @close="adding = false">
    <form class="space-y-4" novalidate @submit.prevent="add">
      <p class="text-sm text-quiet">See what it does to the others, and when it could be ready. No order is made.</p>
      <FormField v-slot="x" label="Product" :error="addForm.fields.value.item"><LinkInput :id="x.id" v-model="extra.item" :label="extra.name" link-to="catalogue.item" /></FormField>
      <div class="grid grid-cols-2 gap-4"><TextField v-model="extra.quantity" label="How many" inputmode="decimal" :error="addForm.fields.value.quantity" /><TextField v-model="extra.dueOn" label="Wanted by" type="date" /></div>
      <p v-if="addForm.problem.value && !Object.keys(addForm.fields.value).length" role="alert" class="text-sm text-bad">{{ addForm.problem.value }}</p>
      <UButton type="submit" :loading="addForm.busy.value">Try it</UButton>
    </form>
  </ModalDialog>
  <ModalDialog v-if="keeping" title="Keep a copy" @close="keeping = false">
    <form class="space-y-4" novalidate @submit.prevent="keep">
      <TextField v-model="name" label="Name" maxlength="100" placeholder="Saturday work" :error="keepForm.fields.value.name" />
      <p class="text-sm text-quiet">It keeps the line, the hours and the new orders. The dates are worked out again when you open it.</p>
      <UButton type="submit" :loading="keepForm.busy.value">Keep</UButton>
    </form>
  </ModalDialog>
</template>
