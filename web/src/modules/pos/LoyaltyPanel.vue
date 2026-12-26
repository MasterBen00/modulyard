<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get, post } from '../../core/api'
import { formatDate, formatMoney, formatNumber } from '../../core/format'
import type { Rec, RecordType } from '../../core/records/types'
import { can } from '../../core/session'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'

/** Points, level and rewards of a customer. */
interface Reward { id: string; name: string; points: number; note: string | null }
interface View { on: boolean; points: number; worth: string | null; spent: string; level: { name: string; times: string; benefit: string | null } | null; next: string | null; toNext: string | null; endsNext: number; endsOn: string | null; rewards: Reward[]; moves: { date: string; about: string; by: string | null; points: number }[] }
const props = defineProps<{ type: RecordType; record: Rec }>()
const client = useQueryClient()
const url = computed(() => `/api/m/pos/points/${props.record.id}`)
const key = computed(() => ['pos-points', props.record.id])
const { data } = useQuery({ queryKey: key, queryFn: () => get<View>(url.value), enabled: can('pos.sell') })
const asking = ref<Reward | 'correct' | null>(null)
const points = ref('')
const why = ref('')
const form = useForm()
function open(what: Reward | 'correct') {
  form.problem.value = ''
  form.fields.value = {}
  points.value = why.value = ''
  asking.value = what
}
async function save() {
  const what = asking.value!
  const typed = points.value.trim().replace(/[\s,]/g, '')
  if (!(await form.submit(() => (what === 'correct' ? post(`${url.value}/correct`, { points: /^-?\d{1,7}$/.test(typed) ? Number(typed) : null, why: why.value }) : post(`${url.value}/reward`, { reward: what.id }))))) return
  toast(what === 'correct' ? 'Points changed' : `${what.name} given`)
  asking.value = null
  await client.invalidateQueries({ queryKey: key.value })
}
</script>

<template>
  <section v-if="data && (data.on || data.moves.length)" class="panel space-y-3 p-4 text-sm" aria-label="Loyalty">
    <div class="flex items-center justify-between gap-3"><h2 class="font-semibold">Loyalty</h2><UBadge v-if="data.level" color="neutral" variant="outline">{{ data.level.name }}</UBadge></div>
    <p><strong class="text-2xl font-semibold tabular-nums">{{ formatNumber(data.points) }}</strong> <span class="text-quiet">{{ data.points === 1 ? 'point' : 'points' }}<template v-if="data.worth && data.points">, worth {{ formatMoney(data.worth) }}</template></span></p>
    <p v-if="data.level?.benefit" class="break-words whitespace-pre-line">{{ data.level.benefit }}</p>
    <p v-if="data.next" class="text-quiet">Another {{ formatMoney(data.toNext) }} for {{ data.next }}.</p>
    <p v-if="data.endsNext && data.endsOn" class="text-quiet">{{ formatNumber(data.endsNext) }} of them end on {{ formatDate(data.endsOn) }}.</p>
    <ul v-if="can('pos.points.give') && data.rewards.length" class="divide-y divide-line border-y border-line">
      <li v-for="r in data.rewards" :key="r.id" class="flex items-center justify-between gap-3 py-2"><span class="min-w-0 break-words">{{ r.name }}<span class="block text-quiet">{{ formatNumber(r.points) }} points</span></span><UButton size="sm" color="neutral" variant="outline" :disabled="r.points > data.points" :aria-label="`Give ${r.name}`" @click="open(r)">Give</UButton></li>
    </ul>
    <details v-if="data.moves.length"><summary class="cursor-pointer font-medium">History</summary>
      <ul class="mt-2 divide-y divide-line"><li v-for="(m, i) in data.moves" :key="i" class="flex justify-between gap-3 py-2"><span class="min-w-0 break-words">{{ m.about }}<span class="block text-quiet">{{ formatDate(m.date) }}<template v-if="m.by">, {{ m.by }}</template></span></span><span class="shrink-0 tabular-nums">{{ m.points > 0 ? '+' : '' }}{{ formatNumber(m.points) }}</span></li></ul>
    </details>
    <button v-if="can('pos.points.give')" type="button" class="link" @click="open('correct')">Correct the points</button>
    <ModalDialog v-if="asking" :title="asking === 'correct' ? 'Correct the points' : `Give ${asking.name}`" @close="asking = null">
      <form class="space-y-4" novalidate @submit.prevent="save">
        <template v-if="asking === 'correct'"><TextField v-model="points" label="Points to add, or -10 to take 10 away" required inputmode="text" :error="form.fields.value.points" /><TextField v-model="why" label="Why" required maxlength="200" :error="form.fields.value.why" /></template>
        <template v-else><p>This takes {{ formatNumber(asking.points) }} points. {{ formatNumber(data.points - asking.points) }} are left.</p><p v-if="asking.note" class="whitespace-pre-line text-quiet">{{ asking.note }}</p></template>
        <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-bad">{{ form.problem.value }}</p>
        <UButton type="submit" :loading="form.busy.value">{{ asking === 'correct' ? 'Save' : 'Give it' }}</UButton>
      </form>
    </ModalDialog>
  </section>
</template>
