<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, onUnmounted, ref } from 'vue'
import { useRoute } from 'vue-router'
import { get, post } from '../../core/api'
import { formatDate, formatNumber } from '../../core/format'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import PageHeader from '../../core/ui/PageHeader.vue'
import PageProblem from '../../core/ui/PageProblem.vue'
import { useForm } from '../../core/ui/form'
import { attempt, toast } from '../../core/ui/toast'
import ReportDialog from './ReportDialog.vue'
import { clock, type Material } from './lots'

interface Job { id: string; counted: string | null; order: string; number: string; product: string; productName: string; unit: string; tracking: string; step: number; steps: number; name: string; centre: string | null; state: string; left: string; good: string; scrapped: string; quantity: string; dueOn: string; urgent: boolean; instructions: string | null; note: string | null; list: string | null; plannedMinutes: string; workedMinutes: string; since: string | null; others: string[]; materials: Material[]; reasons: { id: string; name: string }[]; lot: string | null; last: boolean; mayFinish: boolean }
interface Stored { id: string; name: string; preview: boolean }
const route = useRoute()
const id = computed(() => route.params.id as string)
const client = useQueryClient()
const { data, error } = useQuery({ queryKey: computed(() => ['list', 'job', id.value]), queryFn: () => get<Job>(`/api/manufacturing/work/${id.value}`), refetchInterval: 30_000, retry: false })
const files = useQuery({ queryKey: computed(() => ['list', 'job-files', data.value?.list]), enabled: computed(() => !!data.value?.list), queryFn: () => get<Stored[]>(`/api/files/of/manufacturing.material_list/${data.value!.list}`), retry: false })
const isPicture = (f: Stored) => f.preview && /\.(png|jpe?g|webp|gif)$/i.test(f.name)
const now = ref(Date.now())
const timer = setInterval(() => (now.value = Date.now()), 10_000)
onUnmounted(() => clearInterval(timer))
const busy = ref(false)
const reporting = ref(false)
const adding = ref(false)
const minutes = ref('')
const form = useForm()
async function press(what: 'start' | 'pause') {
  busy.value = true
  await attempt(() => post(`/api/manufacturing/work/${id.value}/${what}`))
  await client.invalidateQueries({ queryKey: ['list'] })
  busy.value = false
}
async function addTime() {
  if (!(await form.submit(() => post(`/api/manufacturing/work/${id.value}/time`, { minutes: minutes.value })))) return
  adding.value = false
  minutes.value = ''
  toast('Time added')
  await client.invalidateQueries({ queryKey: ['list'] })
}
async function finish() {
  if (await attempt(() => post(`/api/records/manufacturing.order/${data.value!.order}/actions/finish`), 'Order finished')) await client.invalidateQueries()
}
const open = computed(() => !!data.value && ['READY', 'DOING', 'PAUSED'].includes(data.value.state))
</script>

<template>
  <PageProblem v-if="error" :text="error.message" />
  <USkeleton v-else-if="!data" class="h-96 rounded-xl" aria-label="Loading" />
  <template v-else>
    <PageHeader :title="data.name" :note="`${data.productName} · ${data.number} · step ${data.step} of ${data.steps}${data.centre ? ` · ${data.centre}` : ''}`" :back="{ to: '/manufacturing/floor', title: 'Floor' }" />
    <div class="grid items-start gap-5 lg:grid-cols-[minmax(0,1fr)_22rem]">
      <div class="space-y-5">
        <section class="panel p-5" aria-label="Work">
          <div class="flex flex-wrap items-end justify-between gap-4">
            <p><span class="text-4xl font-semibold tabular-nums">{{ formatNumber(data.left) }}</span> <span class="text-quiet">{{ data.unit }} to do</span></p>
            <p v-if="data.since" class="flex items-center gap-2 text-2xl font-semibold tabular-nums" aria-label="Your time"><span class="size-2.5 animate-pulse rounded-full bg-success motion-reduce:animate-none" aria-hidden="true" />{{ clock(data.since, now) }}</p>
          </div>
          <div v-if="open" class="mt-5 grid gap-3 sm:grid-cols-2">
            <UButton v-if="data.since" size="xl" color="neutral" variant="outline" icon="i-lucide-pause" class="min-h-16 justify-center text-lg" :disabled="busy" @click="press('pause')">Pause</UButton>
            <UButton v-else size="xl" icon="i-lucide-play" class="min-h-16 justify-center text-lg" :disabled="busy || !Number(data.left)" @click="press('start')">Start</UButton>
            <UButton size="xl" :color="data.since ? 'primary' : 'neutral'" :variant="data.since ? 'solid' : 'outline'" icon="i-lucide-check" class="min-h-16 justify-center text-lg" :disabled="busy || !Number(data.left)" @click="reporting = true">Report</UButton>
          </div>
          <p v-else-if="data.state === 'DONE'" class="mt-4 flex items-center gap-2 font-medium text-success"><UIcon name="i-lucide-circle-check" class="size-5" />This step is done.</p>
          <p v-else-if="data.state === 'WAITING'" class="mt-4 text-quiet">The step before this one has to hand over something first.</p>
          <p v-if="data.counted" class="mt-4 text-sm text-quiet"><UIcon name="i-lucide-gauge" class="mr-1.5 inline-block size-4 align-text-bottom" />The machine counted {{ formatNumber(data.counted) }} for this step. {{ formatNumber(Number(data.good) + Number(data.scrapped)) }} are reported.</p>
          <div v-if="data.mayFinish" class="mt-4 flex flex-wrap items-center gap-3 border-t border-line pt-4 text-sm"><span class="min-w-0 flex-1">Everything on this order is made.</span><UButton icon="i-lucide-flag" @click="finish">Finish order</UButton></div>
          <p v-if="data.others.filter((_, i) => !data!.since || i > 0).length && data.state === 'DOING'" class="mt-4 text-sm text-quiet">Working now: {{ data.others.join(', ') }}</p>
        </section>
        <section v-if="data.instructions || data.note || files.data.value?.length" class="panel p-5" aria-label="Instructions">
          <h2 class="font-semibold">Instructions</h2>
          <p v-if="data.instructions" class="mt-2 text-lg leading-relaxed break-words whitespace-pre-line">{{ data.instructions }}</p>
          <p v-if="data.note" class="mt-3 rounded-lg bg-raised px-3 py-2 break-words whitespace-pre-line">{{ data.note }}</p>
          <div v-if="files.data.value?.length" class="mt-4 grid gap-3 sm:grid-cols-2">
            <a v-for="f in files.data.value" :key="f.id" :href="`/api/files/${f.id}`" target="_blank" rel="noopener" class="overflow-hidden rounded-lg border border-line hover:border-brand"><img v-if="isPicture(f)" :src="`/api/files/${f.id}`" :alt="f.name" class="max-h-72 w-full object-contain" loading="lazy" /><span v-else class="flex items-center gap-2 p-3 text-sm"><UIcon name="i-lucide-file-text" class="size-5 text-quiet" /><span class="min-w-0 break-words">{{ f.name }}</span></span></a>
          </div>
        </section>
      </div>
      <div class="space-y-5 text-sm">
        <section class="panel p-4" aria-label="So far">
          <dl class="space-y-1.5 tabular-nums">
            <div class="flex justify-between gap-3"><dt class="text-quiet">Good</dt><dd>{{ formatNumber(data.good) }} of {{ formatNumber(data.quantity) }}</dd></div>
            <div v-if="Number(data.scrapped)" class="flex justify-between gap-3"><dt class="text-quiet">Went wrong</dt><dd>{{ formatNumber(data.scrapped) }}</dd></div>
            <div class="flex justify-between gap-3"><dt class="text-quiet">Due</dt><dd>{{ formatDate(data.dueOn) }}<span v-if="data.urgent" class="ml-2 font-medium text-bad">urgent</span></dd></div>
            <div v-if="Number(data.plannedMinutes) || Number(data.workedMinutes)" class="flex justify-between gap-3"><dt class="text-quiet">Minutes worked</dt><dd>{{ formatNumber(data.workedMinutes, 0) }}<template v-if="Number(data.plannedMinutes)"> of {{ formatNumber(data.plannedMinutes, 0) }} planned</template></dd></div>
          </dl>
          <button v-if="open" type="button" class="link mt-3" @click="adding = true">Add time I forgot to start</button>
        </section>
        <section v-if="data.materials.length" class="panel p-4" aria-label="Materials">
          <h2 class="font-semibold">Materials</h2>
          <ul class="mt-2 divide-y divide-line">
            <li v-for="m in data.materials" :key="m.id" class="py-2"><span class="flex justify-between gap-3"><span class="min-w-0 break-words">{{ m.name }}</span><span class="shrink-0 tabular-nums">{{ formatNumber(m.quantity) }} {{ m.unit }}</span></span><span v-if="Number(m.missing)" class="text-bad">{{ formatNumber(m.missing) }} missing</span><span v-else-if="m.taken === 'HAND' && Number(m.used) < Number(m.quantity)" class="text-quiet">{{ formatNumber(m.used) }} taken, by hand</span></li>
          </ul>
        </section>
      </div>
    </div>
    <ReportDialog v-if="reporting" :url="`/api/manufacturing/work/${id}/report`" :left="data.left" :unit="data.unit" :tracking="data.tracking" :lot="data.lot ?? ''" :last="data.last" :reasons="data.reasons" @close="reporting = false" />
    <ModalDialog v-if="adding" title="Add time" @close="adding = false">
      <form class="space-y-4" novalidate @submit.prevent="addTime">
        <FormField v-slot="x" label="Minutes you worked" :error="form.fields.value.minutes ?? (form.problem.value || undefined)"><input :id="x.id" v-model="minutes" class="input min-h-12 text-right text-xl tabular-nums" inputmode="decimal" :aria-invalid="x.invalid" :aria-describedby="x.describedby" /></FormField>
        <UButton type="submit" size="lg" block :loading="form.busy.value">Add</UButton>
      </form>
    </ModalDialog>
  </template>
</template>
