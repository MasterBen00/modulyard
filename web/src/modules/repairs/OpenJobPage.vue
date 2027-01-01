<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { useRoute } from 'vue-router'
import { get, post } from '../../core/api'
import { formatDate, formatMoment } from '../../core/format'
import PhotoButton from '../../core/ui/PhotoButton.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import EventList from './EventList.vue'
import { LOOK, MOMENTS, STEPS, stepOf, type Event, type Photo } from './kit'

/** One repair behind its own address: how far it is, the price with a yes or no, photos, messages and the bill. */
interface Line { id: string; kind: string; text: string; amount: string; quantity: string; free: boolean; optional: boolean; answer: string }
interface Job {
  company: string; number: string; device: string; kind: string; serial: string | null; state: string; outcome: string | null; problem: string; found: string | null; advice: string | null; things: string[]; checks: { text: string; before: string | null; after: string | null }[]; lines: Line[]; total: string | null; asks: boolean; quoteUntil: string | null; promisedAt: string | null; comesAt: string | null
  warrantyUntil: string | null; warranty: string; events: Event[]; photos: Photo[]; bill: { total: string; paid: string | null; left: string | null; now: string | null } | null; loan: string | null; loanDue: string | null; stars: number | null; terms: string | null
}
const route = useRoute()
const client = useQueryClient()
const path = `/api/open/repairs/${route.params.company as string}/job/${route.params.key as string}`
const { data: j, error } = useQuery({ queryKey: ['open-repair', path], queryFn: () => get<Job>(path), retry: false, refetchInterval: 60_000 })
const refresh = () => client.invalidateQueries({ queryKey: ['open-repair'] })
const now = computed(() => stepOf(j.value?.state ?? ''))
const headline = computed(() => {
  const s = j.value
  if (!s) return ''
  return { BOOKED: 'We wait for it', RECEIVED: 'It is in our shop', CHECKING: 'We look at it', QUOTED: 'May we repair it?', AGREED: 'It waits for its turn', PARTS: 'We wait for parts', WORKING: 'We repair it now', TESTING: 'We test it', READY: s.outcome === 'FIXED' ? 'It is ready for you' : 'You can collect it', RETURNED: s.outcome === 'KEPT' ? 'You left it with us' : 'You have it back', CANCELLED: 'This was cancelled' }[s.state] ?? ''
})
const extras = ref<string[]>([])
const name = ref('')
const agreed = ref(false)
const saysNo = ref(false)
const why = ref('')
const form = useForm()
const yes = () => form.submit(async () => { await post(`${path}/yes`, { extras: extras.value, name: name.value, agreed: agreed.value }); await refresh() })
const no = () => form.submit(async () => { await post(`${path}/no`, { name: name.value, why: why.value }); await refresh() })
const act = useForm()
const words = ref('')
const say = () => act.submit(async () => { await post(`${path}/say`, { text: words.value }); words.value = ''; await refresh() })
const photos = (files: File[]) => act.submit(async () => { for (const f of files) { const body = new FormData(); body.append('file', f); await post(`${path}/photos`, body) } await refresh() })
const pay = () => act.submit(async () => { location.assign((await post<{ address: string }>(`${path}/pay`)).address) })
const stars = ref(0)
const opinion = ref('')
const rate = () => act.submit(async () => { await post(`${path}/stars`, { stars: stars.value, text: opinion.value }); await refresh() })
</script>

<template>
  <main class="mx-auto min-h-dvh w-full max-w-2xl space-y-5 px-4 py-6 text-sm sm:py-10">
    <div v-if="error && !j" role="alert" class="panel p-6"><h1 class="text-lg font-semibold">We cannot find this page</h1><p class="mt-2 text-quiet">Open the link in our newest email again, or ask us for a new one.</p></div>
    <USkeleton v-else-if="!j" class="h-96 w-full rounded-xl" aria-label="Loading" />
    <template v-else>
      <header><p class="text-quiet">{{ j.company }}</p><h1 class="text-2xl font-semibold tracking-tight">{{ j.device }}</h1><p class="mt-1 text-quiet">{{ j.number }}{{ j.serial ? `, ${j.serial}` : '' }}</p></header>
      <section class="panel p-5" aria-label="How far it is"><h2 class="text-lg font-semibold">{{ headline }}</h2>
        <p v-if="j.promisedAt && now >= 0 && now < 4" class="mt-1">We want to be ready on {{ formatMoment(j.promisedAt) }}.</p><p v-if="j.state === 'BOOKED'" class="mt-1">{{ j.comesAt ? `You bring it on ${formatMoment(j.comesAt)}.` : 'Please bring it to our shop.' }} Tell us the number {{ j.number }}.</p><p v-if="j.outcome === 'NOT_FIXED'" class="mt-1">We are sorry, we could not repair it.</p><p v-if="j.warrantyUntil" class="mt-1">Our work has a warranty until {{ formatDate(j.warrantyUntil) }}.</p>
        <ol v-if="j.state !== 'CANCELLED'" class="mt-5 grid grid-cols-6 gap-1"><li v-for="(s, i) in STEPS" :key="s" class="text-center text-xs" :aria-current="i === now ? 'step' : undefined"><span class="block h-1.5 rounded-full" :class="i <= now ? 'bg-brand' : 'bg-line'" /><span class="mt-1.5 block" :class="i === now ? 'font-semibold' : i > now && 'text-quiet'">{{ s }}</span></li></ol>
      </section>

      <section v-if="j.found" class="panel p-5" aria-label="What we found"><h2 class="text-base font-semibold">What we found</h2><p class="mt-2 whitespace-pre-line">{{ j.found }}</p></section>
      <section v-if="j.lines.length" class="panel p-5" aria-label="Price"><h2 class="text-base font-semibold">{{ j.asks ? 'The price' : 'Work and parts' }}</h2>
        <ul class="mt-2 divide-y divide-line"><li v-for="l in j.lines.filter((x) => (j!.asks || x.answer !== 'NO') && !(x.optional && j!.asks))" :key="l.id" class="flex justify-between gap-3 py-2"><span>{{ Number(l.quantity) > 1 ? `${l.quantity} x ` : '' }}{{ l.text }}</span><span class="tabular-nums">{{ l.free ? 'Warranty' : l.amount }}</span></li></ul>
        <p class="flex justify-between gap-3 border-t border-line pt-3 text-base font-semibold"><span>{{ j.asks ? 'Together' : 'Total' }}</span><span>{{ j.total }}</span></p>
        <form v-if="j.asks" class="mt-5 space-y-4 border-t border-line pt-5" novalidate @submit.prevent="saysNo ? no() : yes()">
          <fieldset v-if="!saysNo && j.lines.some((l) => l.optional)"><legend class="mb-2 font-medium">Would you like this too?</legend><label v-for="l in j.lines.filter((x) => x.optional)" :key="l.id" class="flex cursor-pointer items-center gap-2 py-1.5"><input v-model="extras" type="checkbox" :value="l.id"><span class="flex-1">{{ l.text }}</span><span class="tabular-nums">+ {{ l.amount }}</span></label></fieldset>
          <p v-if="j.quoteUntil" class="text-quiet">This price is good until {{ formatDate(j.quoteUntil) }}.</p>
          <TextField v-model="name" label="Your name" :required="!saysNo" maxlength="200" autocomplete="name" :error="form.fields.value.name" />
          <template v-if="saysNo"><TextField v-model="why" label="Why not? You do not have to say it" maxlength="2000" /></template>
          <template v-else><details v-if="j.terms"><summary class="cursor-pointer">Our terms</summary><p class="mt-2 whitespace-pre-line text-quiet">{{ j.terms }}</p></details><label class="flex items-start gap-2"><input v-model="agreed" type="checkbox" class="mt-0.5"><span>You may repair it for this price{{ extras.length ? ', with the extras I chose' : '' }}</span></label><p v-if="form.fields.value.agreed" class="text-bad">{{ form.fields.value.agreed }}</p></template>
          <p v-if="form.problem.value" role="alert" class="text-bad">{{ form.problem.value }}</p>
          <div class="flex flex-wrap items-center gap-3"><UButton type="submit" size="lg" :color="saysNo ? 'neutral' : 'primary'" :loading="form.busy.value">{{ saysNo ? 'Do not repair it' : 'Yes, repair it' }}</UButton><button type="button" class="link" @click="saysNo = !saysNo">{{ saysNo ? 'Back to the price' : 'No, thank you' }}</button></div>
        </form>
        <div v-else-if="j.bill" class="mt-3 space-y-2"><p v-if="j.bill.paid">Paid: {{ j.bill.paid }}</p><p v-if="j.bill.left && !['BOOKED'].includes(j.state)" class="font-medium">To pay: {{ j.bill.left }}</p><p v-else-if="j.bill.paid" class="flex items-center gap-1.5 text-success"><UIcon name="i-lucide-check" class="size-4" />All paid</p><UButton v-if="j.bill.now" :loading="act.busy.value" @click="pay">Pay {{ j.bill.now }} now</UButton></div>
      </section>
      <section v-if="j.advice" class="panel p-5" aria-label="Our advice"><h2 class="text-base font-semibold">Our advice</h2><p class="mt-2 whitespace-pre-line">{{ j.advice }}</p></section>

      <section v-if="j.state === 'RETURNED' && j.outcome === 'FIXED'" class="panel p-5" aria-label="How did we do"><h2 class="text-base font-semibold">{{ j.stars ? 'Thank you for your stars' : 'How did we do?' }}</h2>
        <p v-if="j.stars" class="mt-2 flex gap-1" role="img" :aria-label="`${j.stars} of 5 stars`"><UIcon v-for="i in 5" :key="i" name="i-lucide-star" class="size-6" :class="i <= j.stars ? 'text-warning' : 'text-line'" /></p>
        <form v-else class="mt-3 space-y-3" @submit.prevent="rate"><div class="flex gap-1" role="radiogroup" aria-label="Stars"><label v-for="i in 5" :key="i" class="cursor-pointer rounded p-1 has-focus-visible:outline-2"><input v-model="stars" type="radio" :value="i" class="sr-only" :aria-label="`${i} of 5`"><UIcon name="i-lucide-star" class="size-8" :class="i <= stars ? 'text-warning' : 'text-quiet'" /></label></div><TextField v-if="stars" v-model="opinion" label="Tell us more" maxlength="2000" /><UButton v-if="stars" type="submit" :loading="act.busy.value">Send</UButton></form></section>

      <section class="panel space-y-4 p-5" aria-label="Messages"><h2 class="text-base font-semibold">Messages and steps</h2>
        <form class="space-y-2" @submit.prevent="say"><textarea v-model="words" class="input min-h-20" maxlength="4000" aria-label="Your message" placeholder="Ask us anything about this repair" /><div class="flex flex-wrap justify-between gap-2"><PhotoButton v-if="!['RETURNED', 'CANCELLED'].includes(j.state)" label="Send a photo" @photos="photos" /><UButton type="submit" class="ml-auto" :disabled="!words.trim()" :loading="act.busy.value">Send</UButton></div></form>
        <p v-if="act.problem.value" role="alert" class="text-bad">{{ act.problem.value }}</p>
        <EventList :events="j.events" customer />
      </section>
      <section v-if="j.photos.length" class="panel p-5" aria-label="Photos"><h2 class="text-base font-semibold">Photos</h2><ul class="mt-3 grid grid-cols-2 gap-3 sm:grid-cols-3"><li v-for="p in j.photos" :key="p.id"><a :href="`${path}/photo/${p.id}`" target="_blank" rel="noopener"><img :src="`${path}/photo/${p.id}`" :alt="p.moment === 'CUSTOMER' ? 'From you' : MOMENTS[p.moment]" class="aspect-square w-full rounded-md object-cover" loading="lazy"></a><span class="mt-1 block text-xs text-quiet">{{ p.moment === 'CUSTOMER' ? 'From you' : MOMENTS[p.moment] }}</span></li></ul></section>
      <section class="panel space-y-3 p-5" aria-label="What we wrote down"><h2 class="text-base font-semibold">What we wrote down</h2><p class="whitespace-pre-line">{{ j.problem }}</p><p v-if="j.things.length">With it came: {{ j.things.join(', ') }}</p><p v-if="j.loan">You have {{ j.loan }} from us{{ j.loanDue ? ` until ${formatDate(j.loanDue)}` : '' }}.</p>
        <ul v-if="j.checks.length" class="divide-y divide-line"><li v-for="c in j.checks" :key="c.text" class="flex justify-between gap-3 py-1.5"><span>{{ c.text }}</span><span class="text-quiet">{{ c.before ? LOOK[c.before] : '' }}{{ c.after ? `${c.before ? ', now ' : ''}${LOOK[c.after]!.toLowerCase()}` : '' }}</span></li></ul></section>
    </template>
  </main>
</template>
