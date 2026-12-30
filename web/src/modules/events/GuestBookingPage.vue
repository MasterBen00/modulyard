<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { get, post } from '../../core/api'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import PrintTickets from './PrintTickets.vue'
import TicketCard from './TicketCard.vue'
import { clock, many, span } from './kit'
import { usePrint } from './print'

/** What somebody bought: paying, the tickets, giving one to a friend, cancelling, and stars afterwards. */
interface Ticket { id: string; code: string | null; name: string; email: string | null; kind: string; area: string | null; seat: string | null; state: string }
interface Booking {
  company: string; zone: string; number: string; state: string; channel: string; holdUntil: string | null; event: string; name: string; eventState: string; startsAt: string; endsAt: string; doorsAt: string | null; place: string | null; directions: string | null; rules: string | null; onlineLink: string | null
  buyer: string; tickets: Ticket[]; total: string; fee: string | null; saved: string | null; paid: string | null; left: string | null; canPay: boolean; paying: boolean; howToPay: string | null; canCancel: boolean; cancelUntil: string | null; canGive: boolean; canRate: boolean; stars: number | null
}
const route = useRoute()
const router = useRouter()
const company = route.params.company as string
const path = `/api/open/events/${company}/booking/${route.params.key as string}`
const { data: b, error, refetch } = useQuery({
  queryKey: ['open-booking', path], retry: false, refetchInterval: (q) => (q.state.data && ['HELD', 'RESERVED'].includes(q.state.data.state) ? 5_000 : false),
  queryFn: async () => { const x = await get<Booking>(path); document.title = `Your tickets, ${x.name}`; return x },
})
const waits = computed(() => b.value?.state === 'HELD' || b.value?.state === 'RESERVED')
const until = (at: string) => new Intl.DateTimeFormat('en-GB', { timeZone: b.value!.zone, weekday: 'long', day: 'numeric', month: 'long', hour: '2-digit', minute: '2-digit', hourCycle: 'h23' }).format(new Date(at))
const form = useForm()
const pay = () => form.submit(async () => { location.assign((await post<{ address: string }>(`${path}/pay`)).address) })
const take = () => form.submit(async () => { await post(`${path}/take`); await refetch() })
onMounted(async () => {
  // Straight from choosing tickets to paying, once. Going back in the browser shows this page.
  if (route.query.buy) { await router.replace({ path: route.path }); await pay(); await refetch() }
})
const sure = ref(false)
const cancel = async () => { if (await form.submit(() => post(`${path}/cancel`))) sure.value = false; await refetch() }
const giving = ref<Ticket | null>(null)
const g = ref({ name: '', email: '' })
const gives = useForm()
const give = async () => { if (await gives.submit(() => post(`${path}/give`, { ticket: giving.value!.id, name: g.value.name, email: g.value.email.trim() || null }))) { giving.value = null; await refetch() } }
const stars = ref(0)
const words = ref('')
const rate = async () => { if (await form.submit(() => post(`${path}/stars`, { stars: stars.value, text: words.value.trim() || null }))) await refetch() }
const good = computed(() => (b.value?.tickets ?? []).filter((t): t is Ticket & { code: string } => !!t.code && t.state !== 'CANCELLED'))
const base = `${location.origin}/pass/${company}`
const { printing, print } = usePrint<'tickets'>()
</script>

<template>
  <main class="mx-auto min-h-dvh w-full max-w-2xl space-y-5 px-4 py-6 text-sm sm:py-10">
    <div v-if="error && !b" role="alert" class="panel p-6"><h1 class="text-lg font-semibold">We cannot find this booking</h1><p class="mt-2 text-quiet">Open the link in our mail again.</p></div>
    <USkeleton v-else-if="!b" class="h-96 w-full rounded-xl" aria-label="Loading" />
    <template v-else>
      <header><p class="text-quiet">{{ b.company }}, {{ b.number }}</p><h1 class="text-2xl font-semibold tracking-tight break-words">{{ b.name }}</h1><p class="mt-2 text-base">{{ span(b.startsAt, b.endsAt, b.zone) }}</p><p v-if="b.doorsAt" class="text-quiet">Doors open at {{ clock(b.doorsAt, b.zone) }}</p><p v-if="b.place">{{ b.place }}</p></header>
      <p v-if="b.eventState === 'CANCELLED'" class="panel p-5 text-base font-medium">This event does not take place. What you paid goes back to you.</p>
      <p v-else-if="b.state === 'CANCELLED'" class="panel p-5">This booking was cancelled, or the time to pay was over. <RouterLink :to="`/show/${company}/${b.event}`" class="link">Look at the event again</RouterLink></p>
      <section v-if="waits" class="panel space-y-3 p-5" aria-label="Payment">
        <template v-if="b.paying || route.query.paid === 'yes'"><h2 class="text-lg font-semibold">We are waiting for your payment</h2><p>This takes a moment. Your places are kept, and this page changes by itself.</p></template>
        <template v-else><h2 class="text-lg font-semibold">{{ b.channel === 'WAITING' ? 'Places are free for you' : 'Your places are kept' }}</h2><p v-if="b.holdUntil">Until {{ until(b.holdUntil) }}.</p></template>
        <p v-if="route.query.paid === 'no' && !b.paying" role="alert" class="rounded-md bg-warning/10 p-3">The payment did not go through. You can try again.</p>
        <p v-if="b.left" class="text-base font-medium">{{ b.left }} to pay</p>
        <UButton v-if="b.canPay" size="lg" :loading="form.busy.value" @click="pay">{{ b.paying ? 'Open the payment page again' : 'Pay now' }}</UButton><UButton v-else-if="!b.left" size="lg" :loading="form.busy.value" @click="take">Take these places</UButton>
        <div v-if="b.howToPay && b.state === 'RESERVED'"><h3 class="font-medium">{{ b.canPay ? 'Or pay like this' : 'How to pay' }}</h3><p class="whitespace-pre-line">{{ b.howToPay }}</p><p class="text-quiet">Please write {{ b.number }} with it.</p></div>
      </section>
      <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="rounded-md bg-error/10 p-3 text-bad">{{ form.problem.value }}</p>
      <section v-if="b.canRate" class="panel space-y-3 p-5" aria-label="How was it?"><h2 class="text-lg font-semibold">How was it?</h2><p v-if="b.stars">Thank you for your {{ many(b.stars, 'star') }}.</p>
        <form v-else class="space-y-3" @submit.prevent="rate"><div class="flex gap-1" role="radiogroup" aria-label="Stars"><button v-for="n in 5" :key="n" type="button" role="radio" :aria-checked="stars === n" :aria-label="many(n, 'star')" class="p-1" @click="stars = n"><UIcon name="i-lucide-star" class="size-8" :class="n <= stars ? 'text-brand' : 'text-quiet'" /></button></div><textarea v-model="words" class="input min-h-20" maxlength="2000" aria-label="A few words" placeholder="A few words, if you like" /><UButton type="submit" :disabled="!stars" :loading="form.busy.value">Send</UButton></form></section>
      <a v-if="b.onlineLink && b.eventState !== 'CANCELLED'" :href="b.onlineLink" target="_blank" rel="noopener noreferrer" class="panel link block p-5 text-base">Join online</a>
      <section v-if="b.tickets.length" class="panel p-5" aria-label="Tickets"><div class="flex flex-wrap items-center justify-between gap-3"><h2 class="text-lg font-semibold">{{ many(b.tickets.length, 'ticket') }}</h2><UButton v-if="good.length" color="neutral" variant="outline" icon="i-lucide-printer" @click="print('tickets')">Print</UButton></div>
        <ul class="divide-y divide-line"><li v-for="t in b.tickets" :key="t.id" class="py-6 last:pb-1"><TicketCard :ticket="t" :address="`${base}/${t.code}`" /><p v-if="b.canGive && t.state === 'VALID'" class="mt-2 text-center"><button type="button" class="link" :aria-label="`Give the ticket of ${t.name} to somebody`" @click="gives.problem.value = ''; gives.fields.value = {}; g = { name: '', email: '' }; giving = t">Give it to somebody</button></p></li></ul></section>
      <section class="panel space-y-3 p-5" aria-label="Your booking"><dl class="space-y-1"><div v-if="b.saved" class="flex justify-between"><dt class="text-quiet">Saved with the code</dt><dd>{{ b.saved }}</dd></div><div v-if="b.fee" class="flex justify-between"><dt class="text-quiet">Booking fee in it</dt><dd>{{ b.fee }}</dd></div><div class="flex justify-between font-medium"><dt>Together</dt><dd>{{ b.total }}</dd></div><div v-if="b.paid" class="flex justify-between"><dt class="text-quiet">Paid</dt><dd>{{ b.paid }}</dd></div></dl>
        <p v-if="b.state !== 'CANCELLED'"><a :href="`/api/open/events/${company}/show/${b.event}/calendar`" class="link">Put it in my calendar</a></p>
        <div v-if="b.canCancel" class="border-t border-line pt-3"><UButton v-if="!sure" color="neutral" variant="outline" @click="sure = true">{{ waits ? 'I do not want these places' : 'I cannot come' }}</UButton><div v-else class="space-y-2"><p>{{ b.paid ? 'All tickets of this booking stop working, and you get your money back.' : 'All places of this booking are free for others again.' }}</p><p class="flex flex-wrap gap-2"><UButton color="error" :loading="form.busy.value" @click="cancel">Yes, cancel</UButton><UButton color="neutral" variant="outline" @click="sure = false">No</UButton></p></div><p v-if="b.cancelUntil && !waits" class="mt-2 text-quiet">You can cancel until {{ until(b.cancelUntil) }}.</p></div></section>
      <section v-if="b.directions || b.rules" class="space-y-3 px-1" aria-label="Good to know"><p v-if="b.directions" class="whitespace-pre-line">{{ b.directions }}</p><p v-if="b.rules" class="whitespace-pre-line">{{ b.rules }}</p></section>
      <PrintTickets v-if="printing" :kind="printing" :company="b.company" :event="b.name" :when="span(b.startsAt, b.endsAt, b.zone)" :place="b.place" :rules="b.rules" :base :tickets="good" />
      <ModalDialog v-if="giving" title="Give this ticket to somebody" @close="giving = null"><form class="space-y-4 text-sm" novalidate @submit.prevent="give"><p>The ticket gets a new code, and the old one does not work any more. With an address, we send it to them.</p><TextField v-model="g.name" label="Their name" required maxlength="200" :error="gives.fields.value.name" /><TextField v-model="g.email" type="email" label="Their email" maxlength="200" :error="gives.fields.value.email" /><p v-if="gives.problem.value && !Object.keys(gives.fields.value).length" role="alert" class="text-bad">{{ gives.problem.value }}</p><div class="flex justify-end"><UButton type="submit" :loading="gives.busy.value">Give it</UButton></div></form></ModalDialog>
    </template>
  </main>
</template>
