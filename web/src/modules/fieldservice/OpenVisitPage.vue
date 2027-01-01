<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, reactive, ref } from 'vue'
import { useRoute } from 'vue-router'
import { get, post } from '../../core/api'
import { formatDate, formatMoment } from '../../core/format'
import FormField from '../../core/ui/FormField.vue'
import PhotoButton from '../../core/ui/PhotoButton.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import EventList from './EventList.vue'
import { MOMENTS, PARTS, STEPS, stepOf, type Event, type Photo } from './kit'

/** One visit behind its own address: when we come, the price with a yes or no, the report, photos, messages and the bill. */
interface Visit {
  company: string; number: string; kind: string; state: string; outcome: string | null; site: string; address: string | null; equipment: string | null; problem: string | null; startsAt: string | null; minutes: number; wishOn: string | null; wishPart: string | null; worker: string | null; found: string | null; advice: string | null; checks: { text: string; result: string; note: string | null }[]
  lines: { text: string; quantity: string; amount: string; free: boolean }[]; total: string | null; hour: string | null; asks: boolean; signedBy: string | null; warrantyUntil: string | null; events: Event[]; photos: Photo[]; bill: { total: string; paid: string | null; left: string | null; now: string | null } | null; stars: number | null; terms: string | null; canChange: boolean
}
const route = useRoute()
const client = useQueryClient()
const path = `/api/open/fieldservice/${route.params.company as string}/visit/${route.params.key as string}`
const { data: j, error } = useQuery({ queryKey: ['open-visit', path], queryFn: () => get<Visit>(path), retry: false, refetchInterval: 60_000 })
const refresh = () => client.invalidateQueries({ queryKey: ['open-visit'] })
const now = computed(() => stepOf(j.value?.state ?? ''))
const headline = computed(() => {
  const s = j.value
  if (!s) return ''
  if (s.asks) return 'May we do it for this price?'
  return { ASKED: 'We look for a time', PLANNED: s.startsAt ? `We come on ${formatMoment(s.startsAt)}` : 'It is planned', ON_WAY: 'We are on the way', WORKING: 'We are at work', DONE: { AGAIN: 'We come again', NOT_FIXED: 'We could not do it', NOBODY: 'We missed you' }[s.outcome ?? ''] ?? 'It is done', CANCELLED: 'This was cancelled' }[s.state] ?? ''
})
const name = ref('')
const agreed = ref(false)
const saysNo = ref(false)
const why = ref('')
const form = useForm()
const yes = () => form.submit(async () => { await post(`${path}/yes`, { name: name.value, agreed: agreed.value }); await refresh() })
const no = () => form.submit(async () => { await post(`${path}/no`, { name: name.value, why: why.value }); saysNo.value = false; await refresh() })
const changing = ref<'' | 'TIME' | 'CANCEL'>('')
const other = reactive({ wishOn: '', wishPart: 'ANY', text: '' })
const change = useForm()
const move = () => change.submit(async () => { await post(`${path}/other`, { ...other, wishOn: other.wishOn || null }); changing.value = ''; await refresh() })
const cancel = () => change.submit(async () => { await post(`${path}/cancel`, { text: other.text }); changing.value = ''; await refresh() })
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
      <header><p class="text-quiet">{{ j.company }}</p><h1 class="text-2xl font-semibold tracking-tight">{{ j.kind }}</h1><p class="mt-1 text-quiet">{{ j.number }}, {{ j.address ?? j.site }}</p></header>
      <section class="panel p-5" aria-label="How far it is"><h2 class="text-lg font-semibold">{{ headline }}</h2>
        <p v-if="j.worker && ['PLANNED', 'ON_WAY', 'WORKING'].includes(j.state)" class="mt-1">{{ j.worker }} comes to you.</p><p v-if="j.state === 'ASKED' && j.wishOn" class="mt-1">You would like {{ formatDate(j.wishOn) }}, {{ PARTS[j.wishPart ?? 'ANY'] }}.</p><p v-if="j.warrantyUntil" class="mt-1">Our work has a warranty until {{ formatDate(j.warrantyUntil) }}.</p>
        <ol v-if="j.state !== 'CANCELLED'" class="mt-5 grid grid-cols-5 gap-1"><li v-for="(s, i) in STEPS" :key="s" class="text-center text-xs" :aria-current="i === now ? 'step' : undefined"><span class="block h-1.5 rounded-full" :class="i <= now ? 'bg-brand' : 'bg-line'" /><span class="mt-1.5 block" :class="i === now ? 'font-semibold' : i > now && 'text-quiet'">{{ s }}</span></li></ol>
        <div v-if="j.canChange" class="mt-5 border-t border-line pt-4"><div v-if="!changing" class="flex gap-4"><button type="button" class="link" @click="changing = 'TIME'">Another day suits me better</button><button type="button" class="link" @click="changing = 'CANCEL'">Cancel the visit</button></div>
          <form v-else class="space-y-4" novalidate @submit.prevent="changing === 'TIME' ? move() : cancel()"><div v-if="changing === 'TIME'" class="grid grid-cols-1 gap-4 sm:grid-cols-2"><TextField v-model="other.wishOn" type="date" label="Which day?" :error="change.fields.value.wishOn" /><FormField v-slot="x" label="Time of the day"><select :id="x.id" v-model="other.wishPart" class="input"><option value="ANY">Any time</option><option value="MORNING">Morning</option><option value="AFTERNOON">Afternoon</option></select></FormField></div><TextField v-model="other.text" :label="changing === 'TIME' ? 'Anything else?' : 'Why? You do not have to say it'" maxlength="500" /><p v-if="change.problem.value && !change.fields.value.wishOn" role="alert" class="text-bad">{{ change.problem.value }}</p><div class="flex items-center gap-3"><UButton type="submit" :color="changing === 'TIME' ? 'primary' : 'error'" :loading="change.busy.value">{{ changing === 'TIME' ? 'Ask for this day' : 'Cancel the visit' }}</UButton><button type="button" class="link" @click="changing = ''">Back</button></div></form></div>
      </section>

      <section v-if="j.found" class="panel p-5" aria-label="What we found and did"><h2 class="text-base font-semibold">What we found and did</h2><p class="mt-2 whitespace-pre-line">{{ j.found }}</p><ul v-if="j.checks.length" class="mt-3 divide-y divide-line border-t border-line"><li v-for="c in j.checks" :key="c.text" class="py-1.5"><span class="flex justify-between gap-3"><span>{{ c.text }}</span><span :class="c.result === 'BAD' ? 'text-bad' : 'text-success'">{{ c.result === 'BAD' ? 'Not good' : 'Good' }}</span></span><span v-if="c.note" class="text-xs text-quiet">{{ c.note }}</span></li></ul><p v-if="j.signedBy" class="mt-3 text-quiet">Signed by {{ j.signedBy }}</p></section>
      <section v-if="j.advice" class="panel p-5" aria-label="Our advice"><h2 class="text-base font-semibold">Our advice</h2><p class="mt-2 whitespace-pre-line">{{ j.advice }}</p></section>
      <section v-if="j.total && (j.lines.length || j.asks)" class="panel p-5" aria-label="Price"><h2 class="text-base font-semibold">{{ j.asks ? 'The price' : 'Work and parts' }}</h2>
        <ul class="mt-2 divide-y divide-line"><li v-for="(l, i) in j.lines" :key="i" class="flex justify-between gap-3 py-2"><span>{{ l.quantity !== '1' ? `${l.quantity} x ` : '' }}{{ l.text }}</span><span class="tabular-nums">{{ l.free ? 'Nothing to pay' : l.amount }}</span></li></ul>
        <p class="flex justify-between gap-3 border-t border-line pt-3 text-base font-semibold"><span>Together</span><span>{{ j.total }}</span></p><p v-if="j.hour" class="mt-1 text-quiet">And {{ j.hour }} for each hour of work.</p>
        <form v-if="j.asks" class="mt-5 space-y-4 border-t border-line pt-5" novalidate @submit.prevent="saysNo ? no() : yes()">
          <TextField v-model="name" label="Your name" :required="!saysNo" maxlength="200" autocomplete="name" :error="form.fields.value.name" /><TextField v-if="saysNo" v-model="why" label="Why not? You do not have to say it" maxlength="2000" />
          <template v-else><details v-if="j.terms"><summary class="cursor-pointer">Our terms</summary><p class="mt-2 whitespace-pre-line text-quiet">{{ j.terms }}</p></details><label class="flex items-start gap-2"><input v-model="agreed" type="checkbox" class="mt-0.5"><span>You may do the work for this price</span></label><p v-if="form.fields.value.agreed" class="text-bad">{{ form.fields.value.agreed }}</p></template>
          <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-bad">{{ form.problem.value }}</p>
          <div class="flex flex-wrap items-center gap-3"><UButton type="submit" size="lg" :color="saysNo ? 'neutral' : 'primary'" :loading="form.busy.value">{{ saysNo ? 'Do not do it' : 'Yes, do it' }}</UButton><button type="button" class="link" @click="saysNo = !saysNo">{{ saysNo ? 'Back to the price' : 'No, thank you' }}</button></div>
        </form>
        <div v-else-if="j.bill" class="mt-3 space-y-2"><p v-if="j.bill.paid">Paid: {{ j.bill.paid }}</p><p v-if="j.bill.left && j.state === 'DONE'" class="font-medium">To pay: {{ j.bill.left }}</p><p v-else-if="j.bill.paid && !j.bill.left" class="flex items-center gap-1.5 text-success"><UIcon name="i-lucide-check" class="size-4" />All paid</p><UButton v-if="j.bill.now" :loading="act.busy.value" @click="pay">Pay {{ j.bill.now }} now</UButton></div>
      </section>

      <section v-if="j.state === 'DONE' && j.outcome !== 'NOBODY'" class="panel p-5" aria-label="How did we do"><h2 class="text-base font-semibold">{{ j.stars ? 'Thank you for your stars' : 'How did we do?' }}</h2>
        <p v-if="j.stars" class="mt-2 flex gap-1" role="img" :aria-label="`${j.stars} of 5 stars`"><UIcon v-for="i in 5" :key="i" name="i-lucide-star" class="size-6" :class="i <= j.stars ? 'text-warning' : 'text-line'" /></p>
        <form v-else class="mt-3 space-y-3" @submit.prevent="rate"><div class="flex gap-1" role="radiogroup" aria-label="Stars"><label v-for="i in 5" :key="i" class="cursor-pointer rounded p-1 has-focus-visible:outline-2"><input v-model="stars" type="radio" :value="i" class="sr-only" :aria-label="`${i} of 5`"><UIcon name="i-lucide-star" class="size-8" :class="i <= stars ? 'text-warning' : 'text-quiet'" /></label></div><TextField v-if="stars" v-model="opinion" label="Tell us more" maxlength="2000" /><UButton v-if="stars" type="submit" :loading="act.busy.value">Send</UButton></form></section>

      <section class="panel space-y-4 p-5" aria-label="Messages"><h2 class="text-base font-semibold">Messages and steps</h2>
        <form class="space-y-2" @submit.prevent="say"><textarea v-model="words" class="input min-h-20" maxlength="4000" aria-label="Your message" placeholder="Ask us anything about this visit" /><div class="flex flex-wrap justify-between gap-2"><PhotoButton v-if="!['DONE', 'CANCELLED'].includes(j.state)" label="Send a photo" @photos="photos" /><UButton type="submit" class="ml-auto" :disabled="!words.trim()" :loading="act.busy.value">Send</UButton></div></form>
        <p v-if="act.problem.value" role="alert" class="text-bad">{{ act.problem.value }}</p>
        <EventList :events="j.events" customer />
      </section>
      <section v-if="j.photos.length" class="panel p-5" aria-label="Photos"><h2 class="text-base font-semibold">Photos</h2><ul class="mt-3 grid grid-cols-2 gap-3 sm:grid-cols-3"><li v-for="p in j.photos" :key="p.id"><a :href="`${path}/photo/${p.id}`" target="_blank" rel="noopener"><img :src="`${path}/photo/${p.id}`" :alt="p.moment === 'CUSTOMER' ? 'From you' : MOMENTS[p.moment]" class="aspect-square w-full rounded-md object-cover" loading="lazy"></a><span class="mt-1 block text-xs text-quiet">{{ p.moment === 'CUSTOMER' ? 'From you' : MOMENTS[p.moment] }}</span></li></ul></section>
      <section v-if="j.problem || j.equipment" class="panel space-y-2 p-5" aria-label="What we wrote down"><h2 class="text-base font-semibold">What we wrote down</h2><p v-if="j.problem" class="whitespace-pre-line">{{ j.problem }}</p><p v-if="j.equipment" class="text-quiet">{{ j.equipment }}</p></section>
    </template>
  </main>
</template>
