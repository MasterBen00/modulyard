<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { get, post } from '../../core/api'
import { formatMoney, formatNumber } from '../../core/format'
import LinkInput from '../../core/records/LinkInput.vue'
import type { Rec } from '../../core/records/types'
import { can } from '../../core/session'
import FormField from '../../core/ui/FormField.vue'
import PageHeader from '../../core/ui/PageHeader.vue'
import ScanBox from '../../core/ui/ScanBox.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'
import LotsField from './LotsField.vue'
import { readLots } from './lots'

/** Scan a ticket, press Done, take the next one. */
interface One { id: string; code: string; order: string; number: string; product: string; unit: string; tracking: string; quantity: string; pieces: string; next: string | null; last: boolean; steps: { work: string; name: string; outside: boolean; good: string | null; lost: string | null; person: string | null }[] }
interface Mine { today: string; todayPay: string; month: string; monthPay: string }
const route = useRoute()
const router = useRouter()
const client = useQueryClient()
const code = computed(() => (route.params.code as string) || '')
const { data, error } = useQuery({ queryKey: computed(() => ['list', 'bundle', code.value]), enabled: computed(() => !!code.value), retry: false, queryFn: () => get<One>(`/api/manufacturing/bundles?code=${encodeURIComponent(code.value)}`) })
const { data: mine } = useQuery({ queryKey: ['list', 'bundles-mine'], queryFn: () => get<Mine>('/api/manufacturing/bundles/mine') })
const reasons = useQuery({ queryKey: ['list', 'scrap-reasons'], queryFn: () => post<{ rows: Rec[] }>('/api/records/manufacturing.scrap_reason/find', { size: 200 }) })
const scan = (text: string) => router.push(`/manufacturing/bundle/${encodeURIComponent(decodeURIComponent(text.trim().split('/').at(-1)!))}`)
const now = computed(() => data.value?.steps.find((s) => s.work === data.value!.next))
const lost = ref('')
const reason = ref('')
const note = ref('')
const lots = ref('')
const person = ref<string | null>(null)
const personName = ref('')
const form = useForm()
watch(code, () => { lost.value = reason.value = note.value = lots.value = ''; form.problem.value = '' })
const good = computed(() => Number(data.value?.pieces ?? 0) - (Number(lost.value) || 0))
const track = computed(() => !!data.value?.last && data.value.tracking === 'SERIAL' && good.value > 0)
async function done() {
  if (!(await form.submit(() => post(`/api/manufacturing/bundles/${data.value!.id}/done`, { work: data.value!.next, lost: lost.value || 0, reason: reason.value || null, note: note.value || null, person: person.value, lots: track.value ? readLots(lots.value) : [] })))) return
  toast(`${now.value?.name}: ${formatNumber(good.value)} done`)
  lost.value = reason.value = note.value = lots.value = ''
  await client.invalidateQueries({ queryKey: ['list'] })
}
</script>

<template>
  <PageHeader title="Bundles" note="Scan the ticket of the bundle you finished." />
  <div class="mx-auto max-w-xl space-y-4 text-sm">
    <ScanBox button="Open" @scan="scan" />
    <p v-if="mine" class="text-quiet">Today you did {{ formatNumber(mine.today) }} pieces{{ Number(mine.todayPay) ? `, ${formatMoney(mine.todayPay)}` : '' }}. This month {{ formatNumber(mine.month) }}{{ Number(mine.monthPay) ? `, ${formatMoney(mine.monthPay)}` : '' }}.</p>
    <p v-if="error" role="alert" class="panel p-5 text-bad">There is no bundle with the code {{ code }}.</p>
    <section v-else-if="data" class="panel space-y-4 p-5" :aria-label="`Bundle ${data.code}`">
      <div><h2 class="text-lg font-semibold">{{ data.code }}</h2><p class="break-words">{{ formatNumber(data.pieces) }} {{ data.unit }} {{ data.product }}<span v-if="data.pieces !== data.quantity" class="text-quiet">, at first {{ formatNumber(data.quantity) }}</span></p><RouterLink v-if="can('manufacturing.order.view')" :to="`/r/manufacturing.order/${data.order}`" class="link">{{ data.number }}</RouterLink></div>
      <form v-if="now" class="space-y-4" novalidate @submit.prevent="done">
        <p class="rounded-lg bg-brand/8 px-4 py-3">Now: <strong class="text-lg">{{ now.name }}</strong></p>
        <TextField v-model="lost" label="How many went wrong" inputmode="numeric" placeholder="0" :error="form.fields.value.lost ?? form.fields.value.scrap" />
        <template v-if="Number(lost) > 0">
          <FormField v-if="reasons.data.value?.rows.length" v-slot="x" label="What went wrong" :error="form.fields.value.reason"><select :id="x.id" v-model="reason" class="input"><option value="">Write it below</option><option v-for="r in reasons.data.value.rows" :key="r.id" :value="r.id">{{ r.values.name }}</option></select></FormField>
          <TextField v-model="note" label="Note" :error="reasons.data.value?.rows.length ? undefined : form.fields.value.reason" />
        </template>
        <LotsField v-if="track" v-model="lots" :tracking="data.tracking" :count="good" :error="form.fields.value.lots" />
        <FormField v-if="can('manufacturing.order.run')" v-slot="x" label="Done by" :error="form.fields.value.person" help="Leave it empty when you did it yourself."><LinkInput :id="x.id" v-model="person" :label="personName" link-to="platform.member" @picked="personName = $event?.label ?? ''" /></FormField>
        <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-bad">{{ form.problem.value }}</p>
        <UButton type="submit" size="xl" block icon="i-lucide-check" :loading="form.busy.value">Done, {{ formatNumber(Math.max(good, 0)) }} good</UButton>
      </form>
      <p v-else class="rounded-lg bg-success/10 px-4 py-3 font-medium text-success">{{ Number(data.pieces) ? 'This bundle is through all steps.' : 'Nothing is left of this bundle.' }}</p>
      <ol class="divide-y divide-line border-t border-line"><li v-for="s in data.steps" :key="s.work" class="flex justify-between gap-3 py-2"><span class="min-w-0 break-words" :class="s.work === data.next && 'font-medium'">{{ s.name }}</span><span class="shrink-0 text-right text-quiet">{{ s.good !== null ? `${formatNumber(s.good)} good${Number(s.lost) ? `, ${formatNumber(s.lost)} wrong` : ''}, ${s.person}` : s.outside ? 'done by another company' : '' }}</span></li></ol>
    </section>
  </div>
</template>
