<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { get, post } from '../../core/api'
import { formatDate, formatNumber } from '../../core/format'
import FormField from '../../core/ui/FormField.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { BOARDS, many, nights as count, plus } from './kit'

/** Where guests find a room and book it. Nobody signs in here. */
interface Choice { plan: string; name: string; about: string | null; board: string; total: string; night: string; amount: string; cancel: string; deposit: string | null }
interface Kind { type: string; name: string; about: string | null; beds: string | null; size: string | null; things: string[]; most: number; left: number; photos: number[]; choices: Choice[]; why: string | null }
interface Page { company: string; note: string | null; terms: string | null; comes: string; leaves: string; today: string; last: string; mostRooms: number; currency: string; tax: string | null; codes: boolean; extras: { id: string; name: string; about: string | null; price: string; amount: string; per: string }[]; rooms: Kind[] }
const PER: Record<string, string> = { STAY: 'for the stay', NIGHT: 'each night', PERSON: 'each person', PERSON_NIGHT: 'each person and night' }
const route = useRoute()
const router = useRouter()
const path = `/api/open/hotel/${route.params.company as string}`
const isDay = (s: unknown) => typeof s === 'string' && /^\d{4}-\d{2}-\d{2}$/.test(s)
const number = (s: unknown, least: number, normal: number) => (/^\d{1,2}$/.test(String(s ?? '')) && Number(s) >= least ? Number(s) : normal)
const find = reactive({ arrival: isDay(route.query.arrival) ? String(route.query.arrival) : '', departure: isDay(route.query.departure) ? String(route.query.departure) : '', adults: number(route.query.adults, 1, 2), children: number(route.query.children, 0, 0), code: String(route.query.code ?? '') })
const asked = computed(() => (isDay(route.query.arrival) && isDay(route.query.departure) ? new URLSearchParams({ arrival: String(route.query.arrival), departure: String(route.query.departure), adults: String(number(route.query.adults, 1, 2)), children: String(number(route.query.children, 0, 0)), ...(route.query.code ? { code: String(route.query.code) } : {}) }).toString() : ''))
const { data, error, isFetching, refetch } = useQuery({ queryKey: computed(() => ['open-rooms', path, asked.value]), queryFn: () => get<Page>(asked.value ? `${path}?${asked.value}` : path), retry: false, refetchOnWindowFocus: false, placeholderData: (d) => d })
watch(data, (d) => { if (d && !find.arrival) { find.arrival = d.today; find.departure = plus(d.today, 1) } }, { immediate: true })
function later() { if (find.arrival && find.departure <= find.arrival) find.departure = plus(find.arrival, 1) }
interface Pick { kind: Kind; choice: Choice; adults: number; children: number }
const picked = ref<Pick[]>([])
function search() { picked.value = []; void router.replace({ query: { arrival: find.arrival, departure: find.departure, adults: String(find.adults), children: String(find.children), ...(find.code.trim() ? { code: find.code.trim() } : {}) } }) }
const stay = computed(() => ({ arrival: String(route.query.arrival ?? ''), departure: String(route.query.departure ?? ''), adults: number(route.query.adults, 1, 2), children: number(route.query.children, 0, 0) }))
const nights = computed(() => (asked.value ? count(stay.value.arrival, stay.value.departure) : 0))
const left = (k: Kind) => k.left - picked.value.filter((p) => p.kind.type === k.type).length
function add(kind: Kind, choice: Choice) { picked.value.push({ kind, choice, adults: stay.value.adults, children: stay.value.children }) }

const booking = ref(false)
const extras = reactive<Record<string, number>>({})
const v = reactive({ name: '', email: '', phone: '', comesAt: '', wishes: '', agreed: false, website: '' })
const people = computed(() => picked.value[0] ? picked.value[0].adults + picked.value[0].children : 0)
const extraCost = (e: Page['extras'][number]) => Number(e.amount) * (extras[e.id] ?? 0) * (e.per === 'NIGHT' ? nights.value : e.per === 'PERSON' ? people.value : e.per === 'PERSON_NIGHT' ? people.value * nights.value : 1)
const total = computed(() => picked.value.reduce((sum, p) => sum + Number(p.choice.amount), 0) + (data.value?.extras.reduce((sum, e) => sum + extraCost(e), 0) ?? 0))
const form = useForm()
const done = ref<{ number: string; total: string | null; deposit: string | null; stays: string[] } | null>(null)
async function send() {
  const ok = await form.submit(async () => {
    done.value = await post(path, {
      arrival: stay.value.arrival, departure: stay.value.departure, code: String(route.query.code ?? '') || null, rooms: picked.value.map((p) => ({ type: p.kind.type, plan: p.choice.plan, adults: p.adults, children: p.children })),
      extras: Object.entries(extras).filter(([, n]) => n > 0).map(([id, quantity]) => ({ id, quantity })), ...v, comesAt: v.comesAt || null,
    })
  })
  if (ok) window.scrollTo({ top: 0 }); else await refetch()
}
const local = (address: string) => new URL(address).pathname
</script>

<template>
  <main class="mx-auto min-h-dvh w-full max-w-5xl space-y-6 px-4 py-8 sm:py-12">
    <div v-if="error && !data" role="alert" class="panel p-6"><h1 class="text-lg font-semibold">This page is not open</h1><p class="mt-2 text-sm text-quiet">Check the address, or call the hotel.</p></div>
    <USkeleton v-else-if="!data" class="h-96 w-full rounded-xl" aria-label="Loading" />
    <template v-else>
      <header><p class="text-sm text-quiet">{{ data.company }}</p><h1 class="text-3xl font-semibold tracking-tight">Find your room</h1><p v-if="data.note" class="mt-2 max-w-2xl break-words whitespace-pre-line">{{ data.note }}</p></header>
      <section v-if="done" class="panel max-w-2xl p-6" role="status">
        <h2 class="text-xl font-semibold">Your {{ done.stays.length > 1 ? 'rooms are' : 'room is' }} booked</h2>
        <p class="mt-2">{{ formatDate(stay.arrival) }} to {{ formatDate(stay.departure) }}<template v-if="done.total">, {{ done.total }}</template>. We sent it to {{ v.email }}.</p>
        <p v-if="done.number" class="mt-1 text-sm text-quiet">Your number is {{ done.number }}.</p>
        <p v-if="done.deposit" class="mt-3 rounded-md border border-warning bg-warning/10 p-3 text-sm">We ask a deposit of {{ done.deposit }}. You can pay it on the page of your stay.</p>
        <div class="mt-4 flex flex-wrap gap-2"><UButton v-for="(s, i) in done.stays" :key="s" :to="local(s)">{{ done.stays.length > 1 ? `Room ${i + 1}` : 'See my stay' }}</UButton></div>
      </section>
      <template v-else>
        <form class="panel grid grid-cols-2 items-end gap-3 p-4 sm:p-5 lg:grid-cols-6" novalidate aria-label="When you come" @submit.prevent="search">
          <TextField v-model="find.arrival" label="Arrival" type="date" :min="data.today" :max="data.last" @change="later" /><TextField v-model="find.departure" label="Departure" type="date" :min="plus(find.arrival || data.today, 1)" />
          <FormField v-slot="x" label="Adults"><select :id="x.id" v-model.number="find.adults" class="input"><option v-for="n in 10" :key="n" :value="n">{{ n }}</option></select></FormField>
          <FormField v-slot="x" label="Children"><select :id="x.id" v-model.number="find.children" class="input"><option v-for="n in 9" :key="n" :value="n - 1">{{ n - 1 }}</option></select></FormField>
          <TextField v-if="data.codes" v-model="find.code" label="Code" maxlength="40" /><UButton type="submit" size="lg" class="col-span-2 justify-center lg:col-span-1" :loading="isFetching">Search</UButton>
        </form>
        <p v-if="error" role="alert" class="text-bad">{{ error.message }}</p>
        <div v-else-if="asked" class="grid grid-cols-1 items-start gap-6" :class="picked.length > 0 && 'lg:grid-cols-[1fr_20rem]'">
          <section v-if="!booking" class="space-y-4" aria-label="Rooms">
            <p class="text-sm text-quiet">{{ many(nights, 'night') }}, {{ many(stay.adults, 'adult') }}{{ stay.children ? `, ${many(stay.children, 'child', 'children')}` : '' }} in a room</p>
            <article v-for="k in data.rooms" :key="k.type" class="panel overflow-hidden" :aria-label="k.name">
              <div class="grid grid-cols-1" :class="k.photos.length > 0 && 'md:grid-cols-[18rem_1fr]'">
                <div v-if="k.photos.length" class="flex snap-x snap-mandatory overflow-x-auto bg-quiet/10"><img v-for="p in k.photos" :key="p" :src="`${path}/photos/${k.type}/${p}`" :alt="`${k.name}, picture ${p + 1}`" class="aspect-[4/3] w-full shrink-0 snap-center object-cover" loading="lazy"></div>
                <div class="space-y-3 p-4 sm:p-5">
                  <div class="flex flex-wrap items-baseline justify-between gap-2"><h2 class="text-lg font-semibold">{{ k.name }}</h2><p v-if="k.choices.length && left(k) <= 3" class="text-xs font-medium text-warning">{{ left(k) > 0 ? `Only ${left(k)} left` : 'You chose the last one' }}</p></div>
                  <p class="text-sm text-quiet">{{ [k.beds, k.size ? `${formatNumber(k.size)} m²` : null, `up to ${many(k.most, 'person', 'people')}`].filter(Boolean).join(', ') }}</p>
                  <p v-if="k.about" class="text-sm break-words">{{ k.about }}</p>
                  <ul v-if="k.things.length" class="flex flex-wrap gap-1.5 text-xs"><li v-for="t in k.things" :key="t" class="rounded-full bg-quiet/10 px-2.5 py-1">{{ t }}</li></ul>
                  <p v-if="k.why && !k.choices.length" class="text-sm text-warning">{{ k.why }}</p>
                  <ul class="space-y-2"><li v-for="c in k.choices" :key="c.plan" class="flex flex-wrap items-center justify-between gap-x-4 gap-y-2 rounded-lg border border-line p-3 text-sm">
                    <div class="min-w-0 flex-1 basis-52"><p class="font-medium">{{ c.name }}</p><p v-if="c.about" class="text-xs text-quiet">{{ c.about }}</p><p class="text-xs text-quiet">{{ BOARDS[c.board] }}</p><p class="text-xs" :class="c.cancel.startsWith('Cancel free') ? 'text-success' : 'text-quiet'">{{ c.cancel }}{{ c.deposit ? `, ${c.deposit}` : '' }}</p></div>
                    <div class="text-right"><p class="text-lg font-semibold tabular-nums">{{ c.total }}</p><p v-if="nights > 1" class="text-xs text-quiet">{{ c.night }} a night</p></div>
                    <UButton :disabled="left(k) < 1 || picked.length >= data.mostRooms" :aria-label="`Choose ${k.name}, ${c.name}`" @click="add(k, c)">Choose</UButton>
                  </li></ul>
                </div>
              </div>
            </article>
            <p v-if="data.tax" class="text-xs text-quiet">Not in the prices: {{ data.tax }}.</p>
          </section>
          <form v-else class="space-y-5" novalidate @submit.prevent="send">
            <section v-if="data.extras.length" class="panel p-4 sm:p-5" aria-label="Extras"><h2 class="font-semibold">Would you like anything else?</h2>
              <ul class="mt-3 divide-y divide-line text-sm"><li v-for="e in data.extras" :key="e.id" class="flex flex-wrap items-center gap-x-4 gap-y-2 py-2.5"><div class="min-w-0 flex-1 basis-48"><p class="font-medium">{{ e.name }}</p><p class="text-xs text-quiet">{{ [e.about, `${e.price} ${PER[e.per]}`].filter(Boolean).join('. ') }}</p></div><select v-model.number="extras[e.id]" class="input w-20" :aria-label="`How many: ${e.name}`"><option :value="undefined">0</option><option v-for="n in 9" :key="n" :value="n">{{ n }}</option></select></li></ul>
            </section>
            <section class="panel space-y-4 p-4 sm:p-5" aria-label="About you"><h2 class="font-semibold">About you</h2>
              <div class="grid grid-cols-1 gap-4 sm:grid-cols-2"><TextField v-model="v.name" label="Your name" required maxlength="200" autocomplete="name" :error="form.fields.value.name" /><TextField v-model="v.email" label="Email" type="email" required maxlength="200" autocomplete="email" :error="form.fields.value.email" /><TextField v-model="v.phone" label="Phone" type="tel" maxlength="40" autocomplete="tel" /><TextField v-model="v.comesAt" label="When you will be here" type="time" :help="`Rooms are ready from ${data.comes}.`" :error="form.fields.value.comesAt" /></div>
              <FormField v-slot="x" label="Wishes"><textarea :id="x.id" v-model="v.wishes" class="input min-h-20" maxlength="1000" placeholder="Such as a quiet room or a baby bed. We try, but cannot promise it." /></FormField>
              <div class="hidden" aria-hidden="true"><input v-model="v.website" tabindex="-1" autocomplete="off" aria-label="Leave this empty" /></div>
              <div v-if="data.terms" class="text-sm"><details class="rounded-md border border-line p-3"><summary class="cursor-pointer font-medium">Our terms</summary><p class="mt-2 max-h-60 overflow-y-auto break-words whitespace-pre-line">{{ data.terms }}</p></details><label class="mt-3 flex items-start gap-2"><input v-model="v.agreed" type="checkbox" class="mt-0.5">I read the terms and accept them</label><p v-if="form.fields.value.agreed" role="alert" class="mt-1 text-bad">{{ form.fields.value.agreed }}</p></div>
              <p v-if="form.problem.value && !['name', 'email', 'comesAt', 'agreed'].some((k) => form.fields.value[k])" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
              <div class="flex flex-wrap gap-2"><UButton type="submit" size="lg" :loading="form.busy.value">Book now</UButton><UButton type="button" size="lg" color="neutral" variant="outline" @click="booking = false">Back to the rooms</UButton></div>
            </section>
          </form>
          <aside v-if="picked.length" class="panel space-y-3 p-4 text-sm lg:sticky lg:top-6" aria-label="Your choice">
            <h2 class="font-semibold">Your choice</h2><p class="text-quiet">{{ formatDate(stay.arrival) }} from {{ data.comes }} to {{ formatDate(stay.departure) }} until {{ data.leaves }}</p>
            <ul class="divide-y divide-line"><li v-for="(p, i) in picked" :key="i" class="flex items-start justify-between gap-2 py-2"><span class="min-w-0">{{ p.kind.name }}<span class="block text-xs text-quiet">{{ p.choice.name }}</span></span><span class="flex items-center gap-1 tabular-nums">{{ p.choice.total }}<UButton size="xs" color="neutral" variant="ghost" icon="i-lucide-x" :aria-label="`Take away ${p.kind.name}`" @click="picked.splice(i, 1); picked.length || (booking = false)" /></span></li><li v-for="e in data.extras.filter((e) => extras[e.id])" :key="e.id" class="flex justify-between gap-2 py-2"><span>{{ extras[e.id] }} × {{ e.name }}</span><span class="tabular-nums">{{ data.currency }} {{ formatNumber(extraCost(e), 2) }}</span></li></ul>
            <p class="flex justify-between text-base font-semibold"><span>Total</span><span class="tabular-nums">{{ data.currency }} {{ formatNumber(total, 2) }}</span></p>
            <p v-if="data.tax" class="text-xs text-quiet">Not in the total: {{ data.tax }}.</p>
            <template v-if="!booking"><UButton block size="lg" @click="booking = true">Continue</UButton><p v-if="picked.length < data.mostRooms" class="text-xs text-quiet">Or choose another room for more people.</p></template>
          </aside>
        </div>
      </template>
    </template>
  </main>
</template>
