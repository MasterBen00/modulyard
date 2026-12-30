<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get, post } from '../../core/api'
import { formatDate, formatNumber } from '../../core/format'
import type { Rec, RecordType } from '../../core/records/types'
import { can } from '../../core/session'
import { attempt } from '../../core/ui/toast'
import BundlePanel from './BundlePanel.vue'
import ByProducts from './ByProducts.vue'
import CostPanel from './CostPanel.vue'
import MoveDialog from './MoveDialog.vue'
import QuantityDialog from './QuantityDialog.vue'
import ReportDialog from './ReportDialog.vue'
import SendDialog from './SendDialog.vue'
import type { Material } from './lots'

const props = defineProps<{ type: RecordType; record: Rec }>()
interface Step { id: string | null; step: number; name: string; centre: string | null; state: string; good: string; scrapped: string; left: string; people: string[]; supplier: string | null; outside: { id: string; name: string }[] }
interface View { left: string; unit: string; tracking: string; materials: Material[]; steps: Step[]; output: { date: string; quantity: string; lots: string[]; person: string | null }[]; checks: { id: string; name: string }[]; mayFinish: boolean }
const client = useQueryClient()
const url = computed(() => `/api/manufacturing/orders/${props.record.id}`)
const { data, error } = useQuery({ queryKey: computed(() => ['list', 'production', props.record.id, props.record.version]), queryFn: () => get<View>(url.value) })
const running = computed(() => ['RELEASED', 'DOING'].includes(props.record.values.state as string))
const planned = computed(() => props.record.values.state === 'PLANNED')
const run = computed(() => running.value && can('manufacturing.order.run'))
const moving = ref<{ line: Material | null; back: boolean } | null>(null)
const reporting = ref(false)
const resizing = ref(false)
const sending = ref<Step | null>(null)
const colours: Record<string, string> = { WAITING: 'text-quiet', READY: 'text-brand', DOING: 'text-success', PAUSED: 'text-quiet', DONE: 'text-success', CANCELLED: 'text-quiet' }
const titles: Record<string, string> = { WAITING: 'Waiting', READY: 'Ready', DOING: 'Being done', PAUSED: 'Paused', DONE: 'Done', CANCELLED: 'Cancelled' }
const open = (m: Material) => Math.max(0, Number(m.quantity) - Number(m.used))
const missing = computed(() => (planned.value || running.value ? data.value?.materials.filter((m) => Number(m.missing) > 0) ?? [] : []))
const canKeep = computed(() => run.value && !!data.value?.materials.some((m) => open(m) > Number(m.reserved) && Number(m.free) > 0))
async function refresh() { await client.invalidateQueries() }
async function keep() { await attempt(() => post(`${url.value}/reserve`), 'Materials kept for this order'); await refresh() }
async function finish() { await attempt(() => post(`/api/records/manufacturing.order/${props.record.id}/actions/finish`), 'Order finished'); await refresh() }
</script>

<template>
  <p v-if="error" role="alert" class="panel p-4 text-sm text-bad">{{ error.message }}</p>
  <USkeleton v-else-if="!data" class="h-48 rounded-xl" aria-label="Loading" />
  <template v-else>
    <section v-if="running || data.output.length" class="panel p-4 text-sm" aria-label="Progress">
      <div class="flex items-center justify-between gap-2"><h2 class="font-semibold">Progress</h2><UButton v-if="run && record.values.kind === 'MAKE'" size="sm" color="neutral" variant="outline" icon="i-lucide-pencil" @click="resizing = true">Change quantity</UButton></div>
      <div class="mt-3 h-2 overflow-hidden rounded-full bg-raised" role="progressbar" aria-label="Made" :aria-valuenow="Number(record.values.made)" aria-valuemin="0" :aria-valuemax="Number(record.values.quantity)"><div class="h-full rounded-full bg-brand" :style="{ width: `${(100 * Number(record.values.made)) / Number(record.values.quantity)}%` }" /></div>
      <p class="mt-2">{{ formatNumber(record.values.made as string) }} of {{ formatNumber(record.values.quantity as string) }} {{ data.unit }} made<template v-if="Number(record.values.scrapped)">, {{ formatNumber(record.values.scrapped as string) }} went wrong</template>.</p>
      <ul v-if="data.output.length" class="mt-3 divide-y divide-line border-t border-line">
        <li v-for="(o, i) in data.output" :key="i" class="flex justify-between gap-3 py-2"><span class="min-w-0 break-words text-quiet">{{ formatDate(o.date) }}<template v-if="o.person">, {{ o.person }}</template><span v-if="o.lots.length" class="block font-mono text-xs">{{ o.lots.join(', ') }}</span></span><span class="tabular-nums">{{ formatNumber(o.quantity) }}</span></li>
      </ul>
      <p v-for="c in data.checks" :key="c.id" class="mt-3 text-quiet"><RouterLink :to="`/r/manufacturing.quality_check/${c.id}`" class="link">{{ c.name }}</RouterLink> waits for a quality check.</p>
      <UButton v-if="run && !data.steps.length && Number(data.left) > 0" class="mt-3" icon="i-lucide-check" @click="reporting = true">Report what was made</UButton>
      <template v-if="run && data.mayFinish"><p class="mt-3">Everything is made. Finish the order to give the products their real cost.</p><UButton class="mt-3" icon="i-lucide-flag" @click="finish">Finish order</UButton></template>
    </section>
    <section v-if="data.steps.length" class="panel p-4 text-sm" aria-label="Steps">
      <h2 class="font-semibold">Steps</h2>
      <ol class="mt-2 divide-y divide-line">
        <li v-for="s in data.steps" :key="s.step" class="py-2.5">
          <div class="flex justify-between gap-3">
            <span class="min-w-0 break-words"><RouterLink v-if="s.id && running && !s.supplier && can('manufacturing.floor.create')" :to="`/manufacturing/floor/${s.id}`" class="link">{{ s.step }}. {{ s.name }}</RouterLink><span v-else class="font-medium">{{ s.step }}. {{ s.name }}</span></span>
            <span v-if="s.id" :class="colours[s.state]">{{ titles[s.state] }}</span>
          </div>
          <p class="text-quiet">{{ [s.supplier ?? s.centre, s.people.length ? s.people.join(', ') : null, s.id && Number(s.good) ? `${formatNumber(s.good)} good` : null, Number(s.scrapped) ? `${formatNumber(s.scrapped)} wrong` : null, Number(s.left) ? `${formatNumber(s.left)} waiting` : null].filter(Boolean).join(' · ') }}</p>
          <p v-if="s.outside.length" class="mt-1 flex flex-wrap gap-x-3"><RouterLink v-for="o in s.outside" :key="o.id" :to="`/r/manufacturing.outside/${o.id}`" class="link">{{ o.name }}</RouterLink></p>
          <UButton v-if="run && s.supplier && Number(s.left)" size="sm" class="mt-2" color="neutral" variant="outline" icon="i-lucide-truck" @click="sending = s">Send to {{ s.supplier }}</UButton>
        </li>
      </ol>
    </section>
    <BundlePanel v-if="data.steps.length && !planned" :order="record.id" :unit="data.unit" :run="run" />
    <SendDialog v-if="sending" :step="sending" :unit="data.unit" :due="record.values.dueOn as string" @close="sending = null" />
    <section v-if="data.materials.length" class="panel p-4 text-sm" aria-label="Materials in stock">
      <h2 class="font-semibold">Materials in stock</h2>
      <p v-if="missing.length" class="mt-1 text-bad">{{ missing.length === 1 ? 'One material is' : `${missing.length} materials are` }} missing.</p>
      <ul class="mt-2 divide-y divide-line">
        <li v-for="m in data.materials" :key="m.id" class="py-2.5">
          <div class="flex justify-between gap-3"><RouterLink :to="`/r/catalogue.item/${m.item}`" class="link min-w-0 break-words">{{ m.name }}</RouterLink><span class="shrink-0 tabular-nums">{{ formatNumber(m.used) }} of {{ formatNumber(m.quantity) }} {{ m.unit }}</span></div>
          <p class="text-quiet"><span v-if="Number(m.missing) && (planned || running)" class="text-bad">{{ formatNumber(m.missing) }} missing</span><template v-else-if="running && open(m)">{{ Number(m.reserved) >= open(m) ? 'kept for this order' : `${formatNumber(m.reserved)} kept, ${formatNumber(m.free)} more in stock` }}</template><template v-else-if="planned">in stock</template><template v-else>taken</template></p>
          <p v-if="Number(m.missing) && (planned || running)" class="flex flex-wrap gap-x-3 text-quiet">
            <span v-if="Number(m.held)">{{ formatNumber(m.held) }} on quality hold</span><span v-if="Number(m.expired)">{{ formatNumber(m.expired) }} expired</span>
            <span v-if="Number(m.incoming)">{{ formatNumber(m.incoming) }} expected</span>
          </p>
          <p v-if="m.lots.length" class="font-mono text-xs break-words text-quiet">{{ m.lots.join(', ') }}</p>
          <p v-if="run" class="mt-1 flex gap-4"><button type="button" class="link" :aria-label="`Take ${m.name}`" @click="moving = { line: m, back: false }">Take</button><button v-if="Number(m.used) > 0" type="button" class="link" :aria-label="`Put ${m.name} back`" @click="moving = { line: m, back: true }">Put back</button></p>
        </li>
      </ul>
      <div v-if="run" class="mt-3 flex flex-wrap gap-2 border-t border-line pt-3">
        <UButton v-if="canKeep" color="neutral" variant="outline" icon="i-lucide-lock" @click="keep">Keep for this order</UButton>
        <UButton color="neutral" variant="outline" icon="i-lucide-plus" @click="moving = { line: null, back: false }">Take something else</UButton>
      </div>
    </section>
    <ByProducts v-if="!planned && record.values.state !== 'CANCELLED'" :order="record.id" :version="record.version" :run="run" />
    <CostPanel v-if="!planned && record.values.state !== 'CANCELLED' && can('manufacturing.costs.see')" :order="record.id" :version="record.version" />
    <MoveDialog v-if="moving" :order="record.id" :line="moving.line" :back="moving.back" @close="moving = null" />
    <QuantityDialog v-if="resizing" :url :quantity="String(record.values.quantity)" :unit="data.unit" @close="resizing = false" />
    <ReportDialog v-if="reporting" :url="`${url}/report`" :left="data.left" :unit="data.unit" :tracking="data.tracking" :lot="(record.values.lot as string) ?? ''" last @close="reporting = false" />
  </template>
</template>
