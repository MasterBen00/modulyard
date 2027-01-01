<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, reactive, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { get, post } from '../../core/api'
import FormField from '../../core/ui/FormField.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { clock, dayAfter, dayName, moment, numberOf, time } from './kit'

/** A customer chooses the work, sees when a lift is free for that long, and books it. */
interface Work { id: string; kind: string; name: string; about: string | null; price: string | null; from: boolean; minutes: number | null }
interface Page { company: string; note: string | null; zone: string; offerCar: boolean; kinds: { id: string; name: string }[]; work: Work[] }
const route = useRoute()
const path = `/api/open/garage/${route.params.company as string}`
const { data: p, error } = useQuery({ queryKey: ['open-garage', path], retry: false, refetchOnWindowFocus: false, queryFn: async () => { const x = await get<Page>(path); document.title = `Book a visit, ${x.company}`; return x } })
const f = reactive({ kindId: '', faults: [] as string[], problem: '', at: '', plate: '', brand: '', model: '', year: '', meter: '', waits: false, car: false, name: '', email: '', phone: '', agreed: false, website: '' })
watch(p, (d) => { if (d?.kinds.length && !f.kindId) f.kindId = d.kinds[0]!.id }, { immediate: true })
watch(() => f.kindId, () => { f.faults = [] })
const work = computed(() => (p.value?.work ?? []).filter((w) => w.kind === f.kindId))
const from = ref('')
const asked = computed(() => `${path}/times?${new URLSearchParams([...(from.value ? [['from', from.value]] : []), ...f.faults.map((x) => ['faults', x])])}`)
const { data: days, isFetching, error: noTimes, refetch } = useQuery({ queryKey: computed(() => ['open-garage-times', asked.value]), queryFn: () => get<{ day: string; times: string[] }[]>(asked.value), enabled: computed(() => !!p.value?.kinds.length), placeholderData: (old) => old, retry: false })
const day = ref('')
// Another choice of work needs another length, so a time that does not fit any more is let go.
watch(days, (d) => { if (!d) return; if (!d.some((x) => x.day === day.value)) day.value = d[0]?.day ?? ''; if (!d.some((x) => x.times.includes(f.at))) f.at = '' }, { immediate: true })
const times = computed(() => days.value?.find((d) => d.day === day.value)?.times ?? [])
const form = useForm()
const e = computed(() => form.fields.value)
const done = ref<{ number: string; at: string; address: string | null; car: boolean } | null>(null)
async function book() {
  if (await form.submit(async () => { done.value = await post(`${path}/book`, { ...f, at: f.at || null, year: numberOf(f.year) || null, meter: numberOf(f.meter) || null }) })) window.scrollTo(0, 0)
  else if (form.fields.value.at) await refetch()
}
</script>

<template>
  <main class="mx-auto min-h-dvh w-full max-w-4xl space-y-6 px-4 py-8 text-sm sm:py-12">
    <div v-if="error && !p" role="alert" class="panel p-6"><h1 class="text-lg font-semibold">Nobody can book here now</h1><p class="mt-2 text-quiet">Please call the workshop.</p></div>
    <USkeleton v-else-if="!p" class="h-96 w-full rounded-xl" aria-label="Loading" />
    <template v-else>
      <header><p class="text-quiet">{{ p.company }}</p><h1 class="text-3xl font-semibold tracking-tight">Book a visit</h1><p v-if="p.note" class="mt-2 max-w-2xl text-base whitespace-pre-line">{{ p.note }}</p></header>
      <section v-if="done" class="panel space-y-3 p-6" role="status"><UIcon name="i-lucide-circle-check" class="size-8 text-success" /><h2 class="text-lg font-semibold">See you on {{ moment(done.at, p.zone) }}</h2><p>Your visit has the number {{ done.number }}. We sent you a mail with everything.</p><p v-if="f.car && !f.waits">{{ done.car ? 'One of our cars is ready for you. Please bring your driving licence.' : 'All our cars are promised for that day. We call you when one becomes free.' }}</p><UButton v-if="done.address" :to="done.address" external>Open the page of your car</UButton></section>
      <p v-else-if="!p.kinds.length" class="panel p-6">Online booking is not ready yet. Please call us.</p>
      <form v-else class="space-y-6" novalidate aria-label="Book a visit" @submit.prevent="book">
        <section class="panel space-y-4 p-5 sm:p-6"><h2 class="text-lg font-semibold">What can we do for you?</h2>
          <div v-if="p.kinds.length > 1" class="flex flex-wrap gap-2" role="radiogroup" aria-label="Kind"><label v-for="k in p.kinds" :key="k.id" class="cursor-pointer rounded-md border px-4 py-2.5" :class="f.kindId === k.id ? 'border-brand bg-brand/10 font-medium' : 'border-line'"><input v-model="f.kindId" type="radio" :value="k.id" class="sr-only">{{ k.name }}</label></div>
          <ul v-if="work.length" class="grid grid-cols-1 gap-2 sm:grid-cols-2"><li v-for="w in work" :key="w.id"><label class="flex h-full cursor-pointer items-start gap-3 rounded-lg border p-3" :class="f.faults.includes(w.id) ? 'border-brand bg-brand/10' : 'border-line'"><input v-model="f.faults" type="checkbox" :value="w.id" class="mt-0.5"><span class="min-w-0 flex-1"><span class="font-medium">{{ w.name }}</span><span v-if="w.about" class="block text-quiet">{{ w.about }}</span><span v-if="w.minutes" class="block text-quiet">About {{ time(w.minutes) }}</span></span><span class="text-right font-medium tabular-nums">{{ w.price ? `${w.from ? 'from ' : ''}${w.price}` : 'Ask us' }}</span></label></li></ul>
          <FormField v-slot="x" label="Anything else, or what is wrong" :error="e.problem"><textarea :id="x.id" v-model="f.problem" class="input min-h-20" maxlength="4000" /></FormField><p v-if="e.faults || e.kindId" role="alert" class="text-bad">{{ e.faults ?? e.kindId }}</p></section>
        <section class="panel space-y-4 p-5 sm:p-6" :aria-busy="isFetching"><h2 class="text-lg font-semibold">When?</h2>
          <p v-if="noTimes" role="alert" class="text-bad">{{ noTimes.message }}</p><p v-else-if="days && !days.length">There is no free time in these weeks. Please call us, or look later.</p>
          <template v-else-if="days"><div class="flex gap-2 overflow-x-auto pb-1" role="radiogroup" aria-label="Day"><button v-for="d in days" :key="d.day" type="button" role="radio" :aria-checked="day === d.day" class="shrink-0 rounded-md border px-3.5 py-2.5" :class="day === d.day ? 'border-brand bg-brand/10 font-medium' : 'border-line'" @click="day = d.day">{{ dayName(d.day) }}</button></div>
            <div class="grid grid-cols-3 gap-2 sm:grid-cols-6" role="radiogroup" aria-label="Time"><button v-for="t in times" :key="t" type="button" role="radio" :aria-checked="f.at === t" class="min-h-11 rounded-md border tabular-nums" :class="f.at === t ? 'border-brand bg-brand text-white dark:text-black' : 'border-line hover:border-brand'" @click="f.at = t">{{ clock(t, p.zone) }}</button></div>
            <p class="flex gap-4"><button v-if="from" type="button" class="link" @click="from = ''">First days</button><button type="button" class="link" @click="from = dayAfter(days.at(-1)!.day, 1)">Later days</button></p></template><p v-if="e.at" role="alert" class="text-bad">{{ e.at }}</p>
          <div class="space-y-2 border-t border-line pt-4"><label class="flex items-center gap-2"><input v-model="f.waits" type="checkbox">I wait at the workshop</label><label v-if="p.offerCar && !f.waits" class="flex items-center gap-2"><input v-model="f.car" type="checkbox">I need a car while mine is there</label></div></section>
        <section class="panel space-y-4 p-5 sm:p-6"><h2 class="text-lg font-semibold">Your car and you</h2>
          <div class="grid grid-cols-1 gap-4 sm:grid-cols-3"><TextField v-model="f.plate" label="Number plate" required maxlength="20" :error="e.plate" /><TextField v-model="f.brand" label="Brand" maxlength="100" /><TextField v-model="f.model" label="Model" maxlength="100" /><TextField v-model="f.year" label="Year" inputmode="numeric" maxlength="4" /><TextField v-model="f.meter" label="Distance on the meter" inputmode="numeric" maxlength="7" /></div>
          <div class="grid grid-cols-1 gap-4 sm:grid-cols-3"><TextField v-model="f.name" label="Your name" required maxlength="200" autocomplete="name" :error="e.name" /><TextField v-model="f.email" type="email" label="Email" required maxlength="200" autocomplete="email" :error="e.email" /><TextField v-model="f.phone" type="tel" label="Phone" maxlength="40" autocomplete="tel" :error="e.phone" /></div><input v-model="f.website" class="hidden" tabindex="-1" autocomplete="off" aria-hidden="true">
          <div><label class="flex items-start gap-2"><input v-model="f.agreed" type="checkbox" class="mt-0.5"><span>{{ p.company }} may keep these details for my visits.</span></label><p v-if="e.agreed" class="mt-1 text-bad">{{ e.agreed }}</p></div>
          <p v-if="form.problem.value && !Object.keys(e).length" role="alert" class="text-bad">{{ form.problem.value }}</p><p v-if="f.at" class="font-medium">{{ moment(f.at, p.zone) }}</p><UButton type="submit" size="lg" :loading="form.busy.value">Book the visit</UButton></section>
      </form>
    </template>
  </main>
</template>
