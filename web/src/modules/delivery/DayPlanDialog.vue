<script setup lang="ts">
import { computed, ref } from 'vue'
import { post } from '../../core/api'
import { formatDate, formatNumber } from '../../core/format'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'
import { count, useRefresh } from './stops'
import type { Board } from './types'

/** Proposes routes for a day. The person looks at them, and only then something changes. */
interface Job { id: string; number: string; recipient: string; address: string; eta: string; window: string | null; late: boolean; from: string | null }
interface Way { driver: string; name: string; running: boolean; jobs: Job[]; km: string; before: string; ends: string; changed: boolean }
interface Plan { date: string; routes: Way[]; left: { id: string; number: string; recipient: string; why: string }[]; km: string; before: string }
const props = defineProps<{ board: Board; date: string }>()
const emit = defineEmits<{ close: [] }>()
const refresh = useRefresh()
const drivers = ref(props.board.drivers.map((d) => d.id))
const move = ref(false)
const plan = ref<Plan | null>(null)
const form = useForm()
const planned = computed(() => props.board.routes.some((r) => r.state === 'PLANNED' && r.date === props.date))
const changed = computed(() => plan.value?.routes.filter((r) => r.changed) ?? [])
const make = () => form.submit(async () => { plan.value = await post<Plan>('/api/delivery/day-plan/try', { date: props.date, drivers: drivers.value, move: move.value }) })
async function use() {
  const routes = changed.value.map((r) => ({ driver: r.driver, jobs: r.jobs.map((j) => j.id) }))
  if (!(await form.submit(() => post('/api/delivery/day-plan/use', { date: props.date, routes })))) return
  toast('The routes are planned')
  await refresh()
  emit('close')
}
</script>

<template>
  <ModalDialog :title="`Plan ${formatDate(date)}`" wide @close="emit('close')">
    <form v-if="!plan" class="space-y-4 text-sm" novalidate @submit.prevent="make">
      <p class="text-quiet">Shares the open jobs between the drivers and finds a short order. It looks at promised times, working hours, what fits in each vehicle, what each job asks for, and slow hours in the traffic. You see the result first.</p>
      <fieldset><legend class="mb-2 font-medium">Who drives</legend>
        <div class="grid gap-2 sm:grid-cols-2"><label v-for="d in board.drivers" :key="d.id" class="flex items-start gap-2.5"><input v-model="drivers" type="checkbox" class="mt-0.5" :value="d.id" /><span>{{ d.name }}<span class="block text-quiet">{{ [d.vehicle ?? 'No vehicle', d.hours].filter(Boolean).join(', ') }}</span></span></label></div>
      </fieldset>
      <label v-if="planned" class="flex items-start gap-2.5"><input v-model="move" type="checkbox" class="mt-0.5" /><span>Also give jobs that are planned already to other drivers<span class="block text-quiet">Routes that have started keep their jobs. Only the order of what is left can change.</span></span></label>
      <p v-if="form.problem.value" role="alert" class="text-bad">{{ form.problem.value }}</p>
      <UButton type="submit" icon="i-lucide-route" :loading="form.busy.value" :disabled="!drivers.length">Make a proposal</UButton>
    </form>
    <div v-else class="space-y-4 text-sm">
      <p v-if="!changed.length" class="rounded-xl bg-raised px-4 py-3">Nothing better was found. The routes can stay as they are.</p>
      <p v-else class="text-quiet">{{ formatNumber(plan.km) }} km in all, in straight lines<template v-if="Number(plan.before) > 0">, and {{ formatNumber(plan.before) }} km now</template>.</p>
      <section v-for="r in changed" :key="r.driver" class="rounded-xl border border-line" :aria-label="r.name">
        <header class="flex items-center justify-between gap-3 border-b border-line px-4 py-2.5"><span class="flex items-center gap-2.5"><span class="font-semibold">{{ r.name }}</span><span v-if="r.running" class="text-quiet">on the way</span></span><span class="text-quiet tabular-nums">{{ count(r.jobs.length, 'stop') }}, {{ formatNumber(r.km) }} km, back at {{ r.ends }}</span></header>
        <ol class="divide-y divide-line"><li v-for="j in r.jobs" :key="j.id" class="flex items-start gap-3 px-4 py-2"><span class="w-12 shrink-0 font-medium tabular-nums" :class="j.late && 'text-bad'">{{ j.eta }}</span><span class="min-w-0 flex-1"><span class="block truncate">{{ j.recipient }}</span><span class="block truncate text-quiet">{{ j.address }}</span></span><span class="shrink-0 text-right text-quiet">{{ j.window }}<UBadge v-if="j.from !== null" size="sm" color="primary" variant="subtle" class="ml-2 rounded-full">{{ j.from ? `From ${j.from}` : 'New' }}</UBadge></span></li></ol>
        <p v-if="!r.jobs.length" class="px-4 py-2.5 text-quiet">Nothing left to do.</p>
      </section>
      <section v-if="plan.left.length" class="rounded-xl bg-warning/15 px-4 py-3" aria-label="Not planned"><h3 class="font-medium">{{ count(plan.left.length, 'job') }} not planned</h3><ul class="mt-1 space-y-1"><li v-for="l in plan.left" :key="l.id"><RouterLink :to="`/r/delivery.job/${l.id}`" class="link">{{ l.recipient }}</RouterLink>: {{ l.why }}</li></ul></section>
      <p v-if="form.problem.value" role="alert" class="text-bad">{{ form.problem.value }}</p>
      <div class="flex gap-2"><UButton v-if="changed.length" :loading="form.busy.value" @click="use">Use these routes</UButton><UButton color="neutral" variant="outline" @click="plan = null">Back</UButton></div>
    </div>
  </ModalDialog>
</template>
