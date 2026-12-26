<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { get, post } from '../../core/api'
import { useForm } from '../../core/ui/form'

/** The page behind the link a customer got. It knows only this one parcel. */
interface Tracked {
  company: string; number: string; kind: 'DELIVER' | 'COLLECT'; state: string; day: string; window: string; expected: string | null; late: boolean; driver: string | null; parcels: number; cash: string | null; code: boolean; because: string | null; receivedBy: string | null
  steps: { text: string; at: string }[]; days: { date: string; text: string; windows: string[] }[]; canNote: boolean; note: string | null
}
const path = `/api/open/delivery/${encodeURIComponent(useRoute().params.token as string)}`
const { data, error } = useQuery({ queryKey: ['open', path], queryFn: () => get<Tracked>(path), retry: false, refetchInterval: 60_000 })
watch(data, (d) => { if (d) document.title = `${d.number}, ${d.company}` }, { immediate: true })
const robots = Object.assign(document.createElement('meta'), { name: 'robots', content: 'noindex, nofollow' })
onMounted(() => document.head.append(robots))
onBeforeUnmount(() => robots.remove())

const client = useQueryClient()
const form = useForm()
const changing = ref(false)
const said = ref('')
const wish = ref({ date: '', window: '', note: '' })
const day = computed(() => data.value?.days.find((d) => d.date === wish.value.date))
function change() { wish.value = { date: '', window: '', note: data.value?.note ?? '' }; said.value = ''; changing.value = true }
async function send() {
  const w = wish.value
  if (!(await form.submit(async () => client.setQueryData(['open', path], await post<Tracked>(`${path}/wish`, { date: w.date || null, window: day.value?.windows.length ? w.window : null, note: w.note }))))) return
  said.value = w.date ? 'Thank you. We come on the new day.' : 'Thank you. The driver will read this.'
  changing.value = false
}
const collects = computed(() => data.value?.kind === 'COLLECT')
const headline = computed(() => {
  const d = data.value!
  switch (d.state) {
    case 'OUT': return `${d.driver ?? 'The driver'} is on the way`
    case 'DONE': return collects.value ? 'Collected' : 'Delivered'
    case 'FAILED': return 'It did not work'
    case 'RETURNED': return 'It went back to the sender'
    case 'CANCELLED': return 'Cancelled'
    case 'PLANNED': return collects.value ? 'We are coming to collect it' : 'Your delivery is planned'
    default: return 'We have your order'
  }
})
const steps = [['i-lucide-package', 'Ready'], ['i-lucide-calendar-check', 'Planned'], ['i-lucide-truck', 'On the way'], ['i-lucide-check', 'Done']] as const
const reached = computed(() => ({ NEW: 0, PLANNED: 1, OUT: 2, DONE: 3 })[data.value!.state] ?? -1)
</script>

<template>
  <main class="mx-auto min-h-dvh w-full max-w-xl px-4 py-8 sm:py-14">
    <div v-if="error && !data" role="alert" class="panel p-6"><h1 class="text-lg font-semibold">This link does not work</h1><p class="mt-2 text-sm text-quiet">It may be an older one. Use the link in our newest message, or contact us.</p></div>
    <USkeleton v-else-if="!data" class="h-80 w-full rounded-xl" aria-label="Loading" />
    <template v-else>
      <p class="mb-4 text-sm text-quiet">{{ data.company }}</p>
      <section class="panel p-5 sm:p-6" aria-label="Your parcel">
        <h1 class="text-2xl font-semibold tracking-tight">{{ headline }}</h1>
        <p v-if="data.expected" class="mt-1 text-lg">around <span class="font-semibold tabular-nums">{{ data.expected }}</span></p>
        <p v-else-if="['NEW', 'PLANNED'].includes(data.state)" class="mt-1">{{ data.day }} {{ data.window }}</p>
        <p v-if="data.late" class="mt-2 text-sm text-warning">This is later than we promised. We are sorry.</p>
        <p v-if="data.because" class="mt-2">{{ data.because }}. We will contact you about what happens next.</p>
        <p v-if="data.receivedBy" class="mt-2 text-sm text-quiet">Received by {{ data.receivedBy }}</p>
        <ol v-if="reached >= 0" class="mt-6 grid grid-cols-4" aria-label="Progress">
          <li v-for="([icon, title], i) in steps" :key="title" class="relative flex flex-col items-center gap-1.5 text-center text-xs" :class="i <= reached ? 'font-medium' : 'text-quiet'" :aria-current="i === reached ? 'step' : undefined">
            <span v-if="i" class="absolute top-4.5 right-1/2 h-0.5 w-full" :class="i <= reached ? 'bg-brand' : 'bg-line'" /><span class="relative z-10 grid size-9 place-items-center rounded-full" :class="i <= reached ? 'bg-yard-600 text-white' : 'border border-line bg-panel'"><UIcon :name="icon" class="size-4.5" /></span>{{ title }}
          </li>
        </ol>
        <p v-if="data.cash" class="mt-6 flex items-center gap-2 rounded-lg bg-raised px-3 py-2.5 text-sm font-medium"><UIcon name="i-lucide-banknote" class="size-5 shrink-0" />Please have {{ data.cash }} in cash ready.</p>
        <p v-if="data.code" class="mt-3 text-sm text-quiet">When the driver leaves, we send you a code of 4 numbers. Tell it to the driver only when you have the parcel.</p>
        <dl class="mt-5 grid grid-cols-[auto_minmax(0,1fr)] gap-x-6 gap-y-1.5 border-t border-line pt-4 text-sm"><dt class="text-quiet">Number</dt><dd>{{ data.number }}</dd><dt class="text-quiet">Parcels</dt><dd>{{ data.parcels }}</dd></dl>
      </section>
      <p v-if="said" role="status" class="panel mt-4 p-4 text-sm font-medium text-success">{{ said }}</p>
      <section v-if="data.canNote" class="panel mt-4 p-5 sm:p-6" aria-label="Your wishes">
        <template v-if="!changing">
          <p v-if="data.note" class="mb-3 text-sm"><span class="text-quiet">You told the driver:</span> {{ data.note }}</p>
          <UButton color="neutral" variant="outline" class="min-h-11" icon="i-lucide-calendar-clock" @click="change">{{ data.days.length ? 'Choose another day, or tell the driver something' : 'Tell the driver something' }}</UButton>
        </template>
        <form v-else class="space-y-4" novalidate @submit.prevent="send">
          <div v-if="data.days.length"><label for="wish-day" class="text-sm font-medium">Another day</label><select id="wish-day" v-model="wish.date" class="input mt-1.5 min-h-11" @change="wish.window = ''"><option value="">Keep {{ data.day }} {{ data.window }}</option><option v-for="d in data.days" :key="d.date" :value="d.date">{{ d.text }}</option></select></div>
          <div v-if="day?.windows.length"><label for="wish-time" class="text-sm font-medium">Time</label><select id="wish-time" v-model="wish.window" class="input mt-1.5 min-h-11" :aria-invalid="!!form.fields.value.window"><option value="" disabled>Choose a time</option><option v-for="w in day.windows" :key="w">{{ w }}</option></select></div>
          <div><label for="wish-note" class="text-sm font-medium">For the driver</label><textarea id="wish-note" v-model="wish.note" class="input mt-1.5 min-h-20" maxlength="500" placeholder="Such as: leave it with the guard at the gate" /></div>
          <p v-if="form.problem.value" role="alert" class="text-sm text-bad">{{ form.fields.value.window ?? form.problem.value }}</p>
          <div class="flex gap-2"><UButton type="submit" class="min-h-11" :loading="form.busy.value">Save</UButton><UButton color="neutral" variant="ghost" class="min-h-11" @click="changing = false">Cancel</UButton></div>
        </form>
      </section>
      <section v-if="data.steps.length" class="panel mt-4 p-5 sm:p-6" aria-label="What happened"><ol class="space-y-3 text-sm"><li v-for="s in data.steps" :key="s.at + s.text" class="flex justify-between gap-4"><span>{{ s.text }}</span><span class="shrink-0 text-quiet tabular-nums">{{ s.at }}</span></li></ol></section>
    </template>
  </main>
</template>
