<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, reactive, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { get, post } from '../../core/api'
import { formatDate } from '../../core/format'
import FormField from '../../core/ui/FormField.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { many } from './kit'

/** Everything a guest needs before and during the stay, behind the address in their email. */
interface Stay {
  company: string; number: string; guest: string; state: string; arrival: string; departure: string; nights: number; people: number; room: string | null; type: string; plan: string | null; comes: string; leaves: string; houseRules: string | null; comesAt: string | null; car: string | null
  register: boolean; registered: boolean; guests: { id: string; name: string; complete: boolean }[]; total: string; charges: { text: string; on: string; amount: string }[]; paid: string; left: string | null; payNow: string | null; freeUntil: string | null; cancelCosts: string | null; canCancel: boolean; here: boolean; doNotDisturb: boolean
  requests: { name: string; date: string; time: string | null; done: boolean }[]
}
const route = useRoute()
const client = useQueryClient()
const path = `/api/open/hotel/${route.params.company as string}/stay/${route.params.key as string}`
const key = ['open-stay', path]
const { data: s, error } = useQuery({ queryKey: key, queryFn: () => get<Stay>(path), retry: false, refetchOnWindowFocus: false })
const put = (stay: Stay) => client.setQueryData(key, stay)
const words = computed(() => ({ OFFER: 'This is an offer. Call us to accept it.', BOOKED: 'We look forward to seeing you.', IN_HOUSE: 'Welcome. We hope you have a good time.', OUT: 'Thank you for staying with us.', NO_SHOW: 'You did not come to this stay.', CANCELLED: 'This stay is cancelled.' })[s.value?.state ?? ''] ?? '')

const fresh = () => ({ name: '', born: '', nationality: '', document: '', documentNumber: '', documentEnds: '', address: '', purpose: '' })
const cards = ref([fresh()])
const about = reactive({ comesAt: '', car: '', agreed: false })
const missing = computed(() => (s.value ? s.value.people - s.value.guests.length : 0))
watch(s, (d, old) => { if (d && !old) { about.comesAt = d.comesAt ?? ''; about.car = d.car ?? ''; if (!d.guests.length) cards.value[0]!.name = d.guest } }, { immediate: true })
const more = ref(false)
const checkIn = useForm()
async function register() {
  const ok = await checkIn.submit(async () => { put(await post<Stay>(`${path}/check-in`, { ...about, comesAt: about.comesAt || null, guests: missing.value ? cards.value.map((c) => ({ ...c, born: c.born || null, documentEnds: c.documentEnds || null, document: c.document || null, purpose: c.purpose || null })) : [] })) })
  if (ok) { more.value = false; about.agreed = false; cards.value = [fresh()] }
}
const KINDS: Record<string, string> = { THING: 'Something for the room', CLEANING: 'Cleaning', WAKE_UP: 'Wake-up call', TAXI: 'Taxi', REPAIR: 'Something is broken', COMPLAINT: 'Something is not right', OTHER: 'Something else' }
const ask = reactive({ kind: 'THING', text: '', date: '', time: '' })
const asking = useForm()
async function request() { if (await asking.submit(async () => { put(await post<Stay>(`${path}/requests`, { ...ask, date: ask.date || null, time: ask.time || null })) })) { ask.text = ''; ask.time = '' } }
const act = useForm()
const quiet = (on: boolean) => act.submit(async () => { put(await post<Stay>(`${path}/quiet`, { on })) })
const cancelling = ref(false)
async function cancel() { if (await act.submit(async () => { put(await post<Stay>(`${path}/cancel`)) })) cancelling.value = false }
const pay = () => act.submit(async () => { location.assign((await post<{ address: string }>(`${path}/pay`)).address) })
</script>

<template>
  <main class="mx-auto min-h-dvh w-full max-w-2xl space-y-5 px-4 py-8 sm:py-12">
    <div v-if="error && !s" role="alert" class="panel p-6"><h1 class="text-lg font-semibold">We cannot find this stay</h1><p class="mt-2 text-sm text-quiet">Open the link in our newest email again, or call the hotel.</p></div>
    <USkeleton v-else-if="!s" class="h-96 w-full rounded-xl" aria-label="Loading" />
    <template v-else>
      <header><p class="text-sm text-quiet">{{ s.company }}</p><h1 class="text-2xl font-semibold tracking-tight">Your stay, {{ s.guest }}</h1><p class="mt-1">{{ words }}</p></header>
      <section class="panel p-5 text-sm" aria-label="Your stay">
        <dl class="grid grid-cols-2 gap-4">
          <div><dt class="text-xs text-quiet">Arrival</dt><dd class="text-base font-semibold">{{ formatDate(s.arrival) }}</dd><dd class="text-quiet">from {{ s.comes }}</dd></div><div><dt class="text-xs text-quiet">Departure</dt><dd class="text-base font-semibold">{{ formatDate(s.departure) }}</dd><dd class="text-quiet">until {{ s.leaves }}</dd></div>
          <div><dt class="text-xs text-quiet">Room</dt><dd class="font-medium">{{ s.room ? `${s.room}, ${s.type}` : s.type }}</dd><dd v-if="s.plan" class="text-quiet">{{ s.plan }}</dd></div><div><dt class="text-xs text-quiet">Number</dt><dd class="font-medium">{{ s.number }}</dd><dd class="text-quiet">{{ many(s.nights, 'night') }}, {{ many(s.people, 'person', 'people') }}</dd></div>
        </dl>
        <div v-if="s.here" class="mt-4 border-t border-line pt-4"><UButton :icon="s.doNotDisturb ? 'i-lucide-bell' : 'i-lucide-bell-off'" color="neutral" :variant="s.doNotDisturb ? 'solid' : 'outline'" :aria-pressed="s.doNotDisturb" :loading="act.busy.value" @click="quiet(!s.doNotDisturb)">{{ s.doNotDisturb ? 'Do not disturb is on' : 'Do not disturb' }}</UButton></div>
      </section>
      <section v-if="s.register" class="panel p-5 text-sm" aria-label="Check in from home">
        <div class="flex items-start justify-between gap-3"><h2 class="text-base font-semibold">Check in from home</h2><span v-if="s.registered" class="flex items-center gap-1 text-success"><UIcon name="i-lucide-check" class="size-4" />Done</span></div>
        <ul v-if="s.guests.length" class="mt-2 space-y-1"><li v-for="g in s.guests" :key="g.id" class="flex items-center gap-1.5"><UIcon :name="g.complete ? 'i-lucide-check' : 'i-lucide-user'" class="size-4 shrink-0 text-quiet" />{{ g.name }}</li></ul>
        <p v-if="s.registered && !more && missing > 0" class="mt-3">{{ many(missing, 'person', 'people') }} not entered yet. <button type="button" class="link" @click="more = true">Add them</button></p>
        <template v-if="!s.registered || more">
          <p v-if="!s.registered" class="mt-1 text-quiet">Hotels must write down who stays. Do it now, and you only show your document at the desk.</p>
          <form class="mt-4 space-y-5" novalidate @submit.prevent="register">
            <template v-if="missing > 0"><fieldset v-for="(c, i) in cards" :key="i" class="space-y-4 rounded-lg border border-line p-4"><legend class="px-1 font-medium">Guest {{ s.guests.length + i + 1 }}</legend>
              <div class="grid grid-cols-1 gap-4 sm:grid-cols-2">
                <TextField v-model="c.name" label="Full name" required maxlength="200" :error="i === cards.length - 1 ? checkIn.fields.value.name : undefined" /><TextField v-model="c.born" label="Born on" type="date" /><TextField v-model="c.nationality" label="Nationality" maxlength="100" />
                <FormField v-slot="x" label="Document"><select :id="x.id" v-model="c.document" class="input"><option value="">Choose one</option><option value="PASSPORT">Passport</option><option value="ID">Identity card</option><option value="LICENCE">Driving licence</option><option value="OTHER">Other</option></select></FormField>
                <TextField v-model="c.documentNumber" label="Its number" maxlength="50" autocomplete="off" /><TextField v-model="c.documentEnds" label="Valid until" type="date" />
                <FormField v-slot="x" label="Why you travel"><select :id="x.id" v-model="c.purpose" class="input"><option value="">Choose one</option><option value="HOLIDAY">Holiday</option><option value="WORK">Work</option><option value="OTHER">Other</option></select></FormField><TextField v-model="c.address" label="Address at home" maxlength="500" />
              </div>
              <UButton v-if="cards.length > 1" type="button" size="sm" color="neutral" variant="ghost" @click="cards.splice(i, 1)">Leave out this guest</UButton>
            </fieldset><UButton v-if="cards.length < missing" type="button" color="neutral" variant="outline" icon="i-lucide-plus" @click="cards.push(fresh())">Add another guest</UButton></template>
            <div class="grid grid-cols-1 gap-4 sm:grid-cols-2"><TextField v-model="about.comesAt" label="When you will be here" type="time" :error="checkIn.fields.value.comesAt" /><TextField v-model="about.car" label="Number plate of your car" maxlength="30" /></div>
            <label class="flex items-start gap-2"><input v-model="about.agreed" type="checkbox" class="mt-0.5">What I entered is right</label>
            <p v-if="checkIn.problem.value" role="alert" class="text-bad">{{ checkIn.fields.value.agreed || checkIn.fields.value.guests || checkIn.problem.value }}</p>
            <UButton type="submit" :loading="checkIn.busy.value">Check in</UButton>
          </form>
        </template>
      </section>
      <section class="panel p-5 text-sm" aria-label="Your bill">
        <h2 class="text-base font-semibold">Your bill</h2>
        <ul v-if="s.charges.length" class="mt-2 divide-y divide-line"><li v-for="(c, i) in s.charges" :key="i" class="flex justify-between gap-3 py-1.5"><span>{{ c.text }}<span class="block text-xs text-quiet">{{ formatDate(c.on) }}</span></span><span class="tabular-nums">{{ c.amount }}</span></li></ul>
        <dl class="mt-3 space-y-1"><div class="flex justify-between"><dt class="text-quiet">The whole stay</dt><dd class="font-medium tabular-nums">{{ s.total }}</dd></div><div class="flex justify-between"><dt class="text-quiet">Paid</dt><dd class="tabular-nums">{{ s.paid }}</dd></div><div v-if="s.left" class="flex justify-between text-base font-semibold"><dt>Still to pay</dt><dd class="tabular-nums">{{ s.left }}</dd></div></dl>
        <UButton v-if="s.payNow" class="mt-4" :loading="act.busy.value" @click="pay">Pay {{ s.payNow }} now</UButton>
      </section>
      <section v-if="['BOOKED', 'IN_HOUSE'].includes(s.state)" class="panel p-5 text-sm" aria-label="Ask us for something">
        <h2 class="text-base font-semibold">Ask us for something</h2>
        <ul v-if="s.requests.length" class="mt-2 space-y-1"><li v-for="(r, i) in s.requests" :key="i" class="flex items-center gap-1.5" :class="r.done && 'text-quiet'"><UIcon :name="r.done ? 'i-lucide-check' : 'i-lucide-clock'" class="size-4 shrink-0" />{{ r.name }}, {{ formatDate(r.date) }}{{ r.time ? ` at ${r.time}` : '' }}{{ r.done ? ', done' : '' }}</li></ul>
        <form class="mt-3 space-y-4" novalidate @submit.prevent="request">
          <div class="grid grid-cols-1 gap-4 sm:grid-cols-3"><FormField v-slot="x" label="What" :error="asking.fields.value.kind"><select :id="x.id" v-model="ask.kind" class="input"><option v-for="(t, k) in KINDS" :key="k" :value="k">{{ t }}</option></select></FormField><TextField v-model="ask.date" label="Day" type="date" :max="s.departure" :error="asking.fields.value.date" /><TextField v-model="ask.time" label="Time" type="time" :error="asking.fields.value.time" /></div>
          <TextField v-model="ask.text" label="Tell us more" maxlength="500" placeholder="Such as: two more towels, please" :error="asking.fields.value.text" />
          <p v-if="asking.problem.value && !Object.keys(asking.fields.value).length" role="alert" class="text-bad">{{ asking.problem.value }}</p><UButton type="submit" color="neutral" variant="outline" :loading="asking.busy.value">Send</UButton>
        </form>
      </section>
      <section v-if="s.houseRules" class="panel p-5 text-sm" aria-label="House rules"><h2 class="text-base font-semibold">House rules</h2><p class="mt-2 break-words whitespace-pre-line">{{ s.houseRules }}</p></section>
      <section v-if="s.canCancel" class="panel p-5 text-sm" aria-label="Plans changed?">
        <h2 class="text-base font-semibold">Plans changed?</h2>
        <p class="mt-1">{{ s.cancelCosts ? `Cancelling now costs ${s.cancelCosts}.` : s.freeUntil ? `You can cancel free until ${formatDate(s.freeUntil)}.` : 'You can cancel free.' }}</p>
        <div class="mt-3 flex flex-wrap gap-2"><UButton v-if="!cancelling" color="neutral" variant="outline" @click="cancelling = true">Cancel my stay</UButton><template v-else><UButton color="error" :loading="act.busy.value" @click="cancel">Yes, cancel it{{ s.cancelCosts ? ` for ${s.cancelCosts}` : '' }}</UButton><UButton color="neutral" variant="outline" @click="cancelling = false">Keep it</UButton></template></div>
      </section>
      <p v-if="act.problem.value" role="alert" class="text-sm text-bad">{{ act.problem.value }}</p>
    </template>
  </main>
</template>
