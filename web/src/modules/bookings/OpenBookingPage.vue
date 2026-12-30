<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { get, post } from '../../core/api'
import FormField from '../../core/ui/FormField.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import DetailFields from './DetailFields.vue'
import OpenVisit from './OpenVisit.vue'
import TimePicker from './TimePicker.vue'
import { addDays, longDay, nowIn, type ClassDate, type Free } from './times'

/** Customers choose a service and a time, and fill in who they are while the place is kept. */
interface Service { id: string; name: string; about: string | null; kind: 'ONE' | 'GROUP' | 'CLASS'; capacity: number; minutes: number; price: string | null; perPerson: boolean; deposit: string | null; rule: string | null; place: string | null }
interface Held { hold: string; until: string; when: string; price: string | null; deposit: string | null; fee: string | null }
const base = `/api/open/bookings/page/${encodeURIComponent(useRoute().params.code as string)}`
const client = useQueryClient()
const { data, error } = useQuery({ queryKey: ['open', base], queryFn: () => get<{ company: string; title: string; intro: string | null; services: Service[] }>(base), retry: false, refetchOnWindowFocus: false })
watch(data, (d) => { if (d) document.title = `${d.title}, ${d.company}` }, { immediate: true })

// Inside another website, that page makes room for all of this one, so nothing scrolls inside it.
const inside = window.parent !== window
const whole = ref<HTMLElement>()
const room = new ResizeObserver(() => window.parent.postMessage({ bookingHeight: Math.ceil(whole.value!.getBoundingClientRect().height) }, '*'))
onMounted(() => { if (inside) room.observe(whole.value!) })
onBeforeUnmount(() => room.disconnect())

const step = ref<'visit' | 'service' | 'time' | 'details' | 'wait' | 'done'>('service')
const service = ref<Service | null>(null)
const people = ref(1)
const held = ref<Held | null>(null)
const waitFor = ref<ClassDate | null>(null)
const over = ref('')
const done = ref<{ title: string; text: string; number?: string; when?: string }>({ title: '', text: '' })
const person = ref({ name: '', email: '', phone: '', website: '' })
const note = ref('')
const agreed = ref(false)
const today = nowIn(Intl.DateTimeFormat().resolvedOptions().timeZone).day
const from = ref(today)
const to = ref(addDays(today, 14))
const form = useForm()
const heading = ref<HTMLElement>()
const most = computed(() => Math.min(service.value?.capacity ?? 1, 50))

async function show(next: typeof step.value) {
  step.value = next
  form.problem.value = ''
  form.fields.value = {}
  // Someone who cannot see the page hears where they are now.
  await nextTick()
  heading.value?.focus()
  if (!inside) scrollTo({ top: 0 })
}
function choose(s: Service) {
  service.value = s
  people.value = 1
  over.value = ''
  void show('time')
}
const load = (day: string) => get<Free>(`${base}/free?service=${service.value!.id}&from=${day}`)
const hold = async (choice: object) => {
  over.value = ''
  const worked = await form.submit(async () => { held.value = await post<Held>(`${base}/hold`, { service: service.value!.id, people: people.value, before: held.value?.hold, ...choice }) })
  agreed.value = false
  if (worked) return void show('details')
  held.value = null
  await client.invalidateQueries({ queryKey: ['bookings', 'free'] })
}
const pick = (date: string, time: string) => hold({ date, time })
const pickClass = (s: ClassDate) => hold({ session: s.id })
async function again(message = '') {
  const kept = held.value?.hold
  held.value = null
  over.value = message
  if (kept && !message) await post(`${base}/release`, { hold: kept }).catch(() => {})
  await client.invalidateQueries({ queryKey: ['bookings', 'free'] })
  await show('time')
}

const left = ref(0)
const timer = setInterval(() => {
  if (step.value !== 'details' || !held.value) return
  left.value = Math.round((Date.parse(held.value.until) - Date.now()) / 1000)
  if (left.value <= 0 && !form.busy.value) void again('The time we kept for you is over. Please choose a time again.')
}, 500)
watch(held, (h) => { if (h) left.value = Math.round((Date.parse(h.until) - Date.now()) / 1000) })
onBeforeUnmount(() => clearInterval(timer))
const remaining = computed(() => `${Math.floor(Math.max(left.value, 0) / 60)}:${String(Math.max(left.value, 0) % 60).padStart(2, '0')}`)

async function book() {
  const worked = await form.submit(async () => {
    const made = await post<{ number: string; when: string; email: string }>(`${base}/book`, { ...person.value, note: note.value, hold: held.value!.hold, agreed: agreed.value })
    done.value = { title: 'Your booking is confirmed', text: `We sent an email to ${made.email}. It has a private link to move or cancel your booking.`, number: made.number, when: made.when }
  })
  if (!worked) return
  held.value = null
  await show('done')
}
function wait(s?: ClassDate) {
  waitFor.value = s ?? null
  void show('wait')
}
async function join() {
  const worked = await form.submit(() => post(`${base}/wait`, { ...person.value, service: service.value!.id, session: waitFor.value?.id, from: waitFor.value ? null : from.value, to: waitFor.value ? null : to.value, people: people.value }))
  if (!worked) return
  done.value = { title: 'You are on the waiting list', text: `When a place is free, we send an email to ${person.value.email} and keep it for you for a while.` }
  await show('done')
}
const places = computed(() => [...new Set((data.value?.services ?? []).flatMap((s) => (s.place ? [s.place] : [])))])
const place = ref('')
const offered = computed(() => (data.value?.services ?? []).filter((s) => !place.value || !s.place || s.place === place.value))
const combined = computed(() => offered.value.filter((s) => s.kind !== 'CLASS'))
async function visited(made: { number: string; when: string; email: string }) {
  service.value = null
  done.value = { title: 'Your visit is confirmed', text: `We sent an email to ${made.email}. It has a private link for each service, to move or cancel it.`, number: made.number, when: made.when }
  await show('done')
}
const length = (m: number) => (m < 60 ? `${m} minutes` : `${Math.floor(m / 60)} ${m < 120 ? 'hour' : 'hours'}${m % 60 ? ` ${m % 60} minutes` : ''}`)
</script>

<template>
  <main ref="whole" class="mx-auto w-full max-w-2xl px-4" :class="inside ? 'py-4' : 'min-h-dvh py-8 sm:py-14'">
    <div v-if="error" role="alert" class="panel p-6"><h1 class="text-lg font-semibold">This page is not available</h1><p class="mt-2 text-sm text-quiet">{{ error.message }}</p></div>
    <USkeleton v-else-if="!data" class="h-[32rem] w-full rounded-xl" aria-label="Loading" />
    <template v-else>
      <header class="mb-6"><p class="text-sm text-quiet">{{ data.company }}</p><h1 class="text-2xl font-semibold tracking-tight break-words">{{ data.title }}</h1><p v-if="data.intro && step === 'service'" class="mt-2 text-sm whitespace-pre-wrap break-words text-quiet">{{ data.intro }}</p></header>

      <section v-if="step === 'service'" aria-label="Services" class="space-y-3">
        <FormField v-if="places.length > 1" v-slot="x" label="Where would you like to come?"><select :id="x.id" v-model="place" class="input"><option value="">Anywhere</option><option v-for="p in places" :key="p">{{ p }}</option></select></FormField>
        <button v-for="s in offered" :key="s.id" type="button" class="panel group flex w-full items-center gap-4 p-5 text-left transition-colors hover:border-brand" @click="choose(s)">
          <span class="min-w-0 flex-1"><span class="block font-semibold break-words">{{ s.name }}</span><span class="mt-0.5 block text-sm text-quiet">{{ length(s.minutes) }}<template v-if="s.kind === 'GROUP'">, up to {{ s.capacity }} people</template><template v-if="s.kind === 'CLASS'">, class</template><template v-if="s.price">, {{ s.price }}{{ s.perPerson ? ' each' : '' }}</template><template v-if="s.place && places.length > 1">, {{ s.place }}</template></span><span v-if="s.about" class="mt-2 block text-sm whitespace-pre-wrap break-words">{{ s.about }}</span></span>
          <UIcon name="i-lucide-chevron-right" class="size-5 shrink-0 text-quiet group-hover:text-brand" />
        </button>
        <button v-if="combined.length > 1" type="button" class="link text-sm" @click="show('visit')">Book several services in one visit</button>
        <p v-if="!data.services.length" class="panel p-6 text-quiet">Nothing can be booked online at the moment. Please contact us.</p>
      </section>

      <OpenVisit v-else-if="step === 'visit'" :base="base" :today="today" :services="combined" @back="show('service')" @done="visited" />

      <div v-else-if="step === 'done'" role="status" class="panel p-6">
        <UIcon name="i-lucide-circle-check" class="mb-3 size-8 text-success" />
        <h2 ref="heading" tabindex="-1" class="text-lg font-semibold outline-none">{{ done.title }}</h2>
        <p v-if="done.when" class="mt-2"><span class="block font-medium">{{ service?.name }}</span><span class="block">{{ done.when }}</span><span class="block text-sm text-quiet">{{ service ? 'Booking' : 'Visit' }} number {{ done.number }}</span></p>
        <p class="mt-3 text-sm break-words text-quiet">{{ done.text }}</p>
        <UButton class="mt-5" color="neutral" variant="outline" @click="show('service')">Book something else</UButton>
      </div>

      <section v-else-if="service" class="panel p-5 sm:p-6">
        <button type="button" class="mb-3 inline-flex min-h-8 items-center gap-1 text-sm text-quiet hover:text-ink" @click="step === 'time' ? show('service') : step === 'wait' ? show('time') : again()"><UIcon name="i-lucide-arrow-left" class="size-4" />{{ step === 'time' ? 'All services' : 'Choose another time' }}</button>
        <h2 ref="heading" tabindex="-1" class="text-lg font-semibold break-words outline-none">{{ step === 'details' ? 'Your details' : step === 'wait' ? 'Waiting list' : service.name }}</h2>

        <template v-if="step === 'time'">
          <p class="mt-1 mb-5 text-sm text-quiet">{{ length(service.minutes) }}<template v-if="service.price">, {{ service.price }}{{ service.perPerson ? ' each' : '' }}</template></p>
          <p v-if="over || form.problem.value" role="alert" class="mb-4 text-sm text-bad">{{ over || form.problem.value }}</p>
          <FormField v-if="service.kind !== 'ONE'" v-slot="x" label="How many people?" class="mb-5" :error="form.fields.value.people"><select :id="x.id" v-model.number="people" class="input max-w-28"><option v-for="n in most" :key="n" :value="n">{{ n }}</option></select></FormField>
          <TimePicker :key="service.id" :name="service.id" :load="load" :start="today" :people="people" :is-class="service.kind === 'CLASS'" :busy="form.busy.value" @pick="pick" @session="pickClass" @full="wait" />
          <p v-if="service.kind !== 'CLASS'" class="mt-5 border-t border-line pt-4 text-sm text-quiet">No time that suits you? <button type="button" class="link" @click="wait()">Join the waiting list</button></p>
        </template>

        <form v-else-if="step === 'details' && held" class="mt-4 space-y-4" novalidate @submit.prevent="book">
          <div class="rounded-lg bg-raised p-4 text-sm">
            <p class="font-medium break-words">{{ service.name }}</p><p>{{ held.when }}<template v-if="service.place">, {{ service.place }}</template></p><p v-if="people > 1">{{ people }} people</p>
            <p v-if="held.price">Price: {{ held.price }}</p><p v-if="held.deposit">Deposit: {{ held.deposit }}. You find how to pay it in the email we send you.</p>
            <p class="mt-2 text-quiet">We keep this time for you for <span class="font-medium tabular-nums" :class="left < 60 && 'text-bad'">{{ remaining }}</span> minutes.</p>
          </div>
          <DetailFields v-model="person" :fields="form.fields.value" />
          <FormField v-slot="x" label="Anything we should know?" :error="form.fields.value.note"><textarea :id="x.id" v-model="note" class="input min-h-20" maxlength="2000" /></FormField>
          <p v-if="service.rule" class="text-sm text-quiet">{{ service.rule }}</p>
          <div v-if="held.fee" class="rounded-lg border border-line p-4 text-sm">
            <label class="flex items-start gap-2.5"><input v-model="agreed" type="checkbox" class="mt-0.5" :aria-invalid="!!form.fields.value.agreed" aria-describedby="agreed-note" /><span class="font-medium">I pay {{ held.fee }} if I do not come and do not cancel before.</span></label>
            <p id="agreed-note" class="mt-1 pl-6" :role="form.fields.value.agreed ? 'alert' : undefined" :class="form.fields.value.agreed ? 'text-bad' : 'text-quiet'">{{ form.fields.value.agreed ?? 'If you cancel before it starts, you do not pay this.' }}</p>
          </div>
          <p v-if="form.problem.value && !form.fields.value.agreed" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
          <UButton type="submit" size="lg" :loading="form.busy.value">Book now</UButton>
        </form>

        <form v-else class="mt-1 space-y-4" novalidate @submit.prevent="join">
          <p class="text-sm text-quiet">{{ waitFor ? `${service.name}, ${longDay(waitFor.date)}, ${waitFor.time}.` : `${service.name}. Between which days would you like to come?` }} When a place is free, we write to you and keep it for you.</p>
          <div v-if="!waitFor" class="grid gap-4 sm:grid-cols-2"><TextField v-model="from" type="date" label="First day" :min="today" :error="form.fields.value.from" /><TextField v-model="to" type="date" label="Last day" :min="from" :error="form.fields.value.to" /></div>
          <DetailFields v-model="person" :fields="form.fields.value" />
          <p v-if="form.problem.value" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
          <UButton type="submit" size="lg" :loading="form.busy.value">Join the waiting list</UButton>
        </form>
      </section>
    </template>
  </main>
</template>
