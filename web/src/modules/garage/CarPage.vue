<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { useRoute } from 'vue-router'
import { get, post } from '../../core/api'
import { formatMoney } from '../../core/format'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import CheckPrint from './CheckPrint.vue'
import Dot from './Dot.vue'
import { ANSWERS, DOTS, JOBS, SEASONS, agreed, areas, day, found, moment, type DateLine, type Later, type TyreSet, type Visit } from './kit'
import { usePrint } from './print'

/** Everything about one car for its owner: the check with photos and their answers, what is due, and what was done. */
interface Line { id: string; area: string | null; text: string; value: string | null; colour: string; note: string | null; price: string | null; answer: string | null; photos: string[] }
interface Page { company: string; zone: string; currency: string; car: string; meter: number | null; distanceUnit: string; now: { number: string; state: string; problem: string; at: string | null; address: string } | null; check: { id: string; number: string; state: string; at: string; text: string | null; answeredBy: string | null; lines: Line[] } | null; dates: DateLine[]; later: Later[]; tyres: TyreSet[]; visits: Visit[]; book: string | null }
const route = useRoute()
const path = `/api/open/garage/${route.params.company as string}/car/${route.params.key as string}`
const { data: p, error, refetch } = useQuery({ queryKey: ['open-car', path], retry: false, queryFn: async () => { const x = await get<Page>(path); document.title = `${x.car}, ${x.company}`; return x } })
const money = (n: string | number) => formatMoney(n, p.value!.currency)
const open = computed(() => p.value?.check?.state === 'SENT')
const bad = computed(() => (p.value?.check?.lines ?? []).filter(found).sort((a, b) => Number(b.colour === 'RED') - Number(a.colour === 'RED')))
const priced = computed(() => bad.value.filter((l) => l.price !== null))
const good = computed(() => (p.value?.check?.lines ?? []).filter((l) => !found(l)))
const answers = ref<Record<string, string>>({})
const sum = computed(() => agreed(priced.value, answers.value))
const left = computed(() => priced.value.filter((l) => !answers.value[l.id]).length)
const v = ref({ name: '', agreed: false })
const form = useForm()
const send = () => form.submit(async () => { await post(`${path}/answer`, { answers: answers.value, ...v.value }); await refetch() })
const { printing, print } = usePrint<boolean>()
const distance = (n: number) => `${new Intl.NumberFormat('en-GB').format(n)} ${p.value!.distanceUnit.toLowerCase()}`
</script>

<template>
  <main class="mx-auto min-h-dvh w-full max-w-3xl space-y-6 px-4 py-8 text-sm sm:py-12">
    <div v-if="error && !p" role="alert" class="panel p-6"><h1 class="text-lg font-semibold">We cannot find this car</h1><p class="mt-2 text-quiet">The link may be old. Please ask the workshop for a new one.</p></div>
    <USkeleton v-else-if="!p" class="h-96 w-full rounded-xl" aria-label="Loading" />
    <template v-else>
      <header class="flex flex-wrap items-end justify-between gap-3"><div class="min-w-0"><p class="text-quiet">{{ p.company }}</p><h1 class="text-3xl font-semibold tracking-tight break-words">{{ p.car }}</h1><p class="mt-1 text-base">{{ p.meter ? distance(p.meter) : '' }}</p></div><UButton v-if="p.book && !p.now" :to="p.book" external>Book a visit</UButton></header>
      <section v-if="p.now" class="panel flex flex-wrap items-center justify-between gap-3 p-5" aria-label="Your visit"><div class="min-w-0"><h2 class="text-base font-semibold">Your visit {{ p.now.number }}: {{ JOBS[p.now.state]?.toLowerCase() }}</h2><p class="break-words">{{ p.now.problem }}</p><p v-if="p.now.at" class="text-quiet">{{ moment(p.now.at, p.zone) }}</p></div><UButton color="neutral" variant="outline" :to="p.now.address" external>Follow the repair</UButton></section>
      <section v-if="p.check" class="space-y-4" aria-label="What we found"><div class="flex flex-wrap items-baseline justify-between gap-3"><h2 class="text-xl font-semibold">What we found</h2><button type="button" class="link" @click="print(true)">Print it</button></div><p v-if="p.check.text" class="text-base whitespace-pre-line">{{ p.check.text }}</p><p v-if="!bad.length" class="panel p-5 text-base">Everything we looked at is in order.</p>
        <form novalidate class="space-y-4" aria-label="Your answers" @submit.prevent="send">
          <article v-for="l in bad" :key="l.id" class="panel space-y-3 border-l-4 p-5" :class="l.colour === 'RED' ? 'border-l-(--ui-error)' : 'border-l-(--ui-warning)'" :aria-label="l.text"><div class="flex justify-between gap-3"><div class="min-w-0"><h3 class="text-base font-semibold break-words">{{ l.text }}</h3><p class="flex flex-wrap items-center gap-x-3 text-quiet"><span class="inline-flex items-center gap-1.5"><span class="size-3 rounded-full" :class="DOTS[l.colour]" aria-hidden="true" />{{ l.colour === 'RED' ? 'Needs work now' : 'Needs work soon' }}</span><span v-if="l.value">{{ l.value }}</span></p></div><p v-if="l.price" class="shrink-0 text-base font-semibold tabular-nums">{{ money(l.price) }}</p></div><p v-if="l.note" class="whitespace-pre-line">{{ l.note }}</p>
            <div v-if="l.photos.length" class="grid grid-cols-2 gap-2 sm:grid-cols-3"><a v-for="f in l.photos" :key="f" :href="`${path}/photo/${f}`" target="_blank" rel="noopener"><img :src="`${path}/photo/${f}`" :alt="`Photo: ${l.text}`" class="aspect-[4/3] w-full rounded-md border border-line object-cover" loading="lazy"></a></div>
            <div v-if="open && l.price" class="grid grid-cols-1 gap-2 sm:grid-cols-3" role="radiogroup" :aria-label="`Your answer for ${l.text}`"><label v-for="(t, k) in ANSWERS" :key="k" class="flex min-h-11 cursor-pointer items-center justify-center rounded-md border px-3 text-center" :class="answers[l.id] === k ? 'border-brand bg-brand/10 font-medium' : 'border-line'"><input v-model="answers[l.id]" type="radio" :name="l.id" :value="k" class="sr-only">{{ t }}</label></div><p v-else-if="l.answer" class="font-medium" :class="l.answer === 'YES' && 'text-success'">{{ ANSWERS[l.answer] }}</p></article>
          <section v-if="open && priced.length" class="panel space-y-4 p-5" aria-label="Send your answer"><p class="flex justify-between gap-3 text-base">You say yes to<b class="tabular-nums">{{ money(sum) }}</b></p><TextField v-model="v.name" label="Your name" required maxlength="200" autocomplete="name" :error="form.fields.value.name" /><div><label class="flex items-start gap-2"><input v-model="v.agreed" type="checkbox" class="mt-0.5"><span>I may decide about this car{{ sum ? `, and I agree to pay ${money(sum)} for this work` : '' }}.</span></label><p v-if="form.fields.value.agreed" class="mt-1 text-bad">{{ form.fields.value.agreed }}</p></div><p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-bad">{{ form.problem.value }}</p><UButton type="submit" size="lg" :disabled="left > 0" :loading="form.busy.value">{{ left ? `Choose for ${left} more` : 'Send my answer' }}</UButton></section>
        </form>
        <p v-if="p.check.answeredBy" role="status" class="rounded-md bg-success/10 p-4">Answered by {{ p.check.answeredBy }}. Thank you!</p>
        <details v-if="good.length" class="panel p-5"><summary class="cursor-pointer font-medium">{{ good.length }} things are in order</summary><div v-for="a in areas(good)" :key="a.name" class="mt-4"><h3 class="font-medium">{{ a.name }}</h3><ul class="divide-y divide-line"><li v-for="l in a.lines" :key="l.id" class="flex justify-between gap-3 py-1.5"><span>{{ l.text }}</span><span class="flex shrink-0 gap-3"><span v-if="l.value" class="text-quiet tabular-nums">{{ l.value }}</span><Dot :colour="l.colour" /></span></li></ul></div></details></section>
      <div class="grid grid-cols-1 items-start gap-6 sm:grid-cols-2">
        <section v-if="p.dates.length" class="panel p-5" aria-label="Next"><h2 class="text-base font-semibold">Next</h2><ul class="mt-2 divide-y divide-line"><li v-for="d in p.dates" :key="d.id" class="py-2"><p class="font-medium">{{ d.text }}</p><p :class="d.late ? 'text-bad' : d.soon ? 'text-warning' : 'text-quiet'">{{ [d.onDate && day(d.onDate), d.atMeter && `at ${distance(d.atMeter)}`].filter(Boolean).join(', ') }}</p></li></ul></section>
        <section v-if="p.later.length" class="panel p-5" aria-label="For later"><h2 class="text-base font-semibold">For later</h2><ul class="mt-2 divide-y divide-line"><li v-for="l in p.later" :key="l.id" class="flex justify-between gap-3 py-2"><span class="min-w-0"><span class="font-medium break-words">{{ l.text }}</span><span class="block text-quiet">seen on {{ day(l.foundOn) }}</span></span><Dot :colour="l.colour" class="shrink-0" /></li></ul></section>
        <section v-if="p.tyres.length" class="panel p-5" aria-label="Your tyres"><h2 class="text-base font-semibold">Your tyres</h2><ul class="mt-2 divide-y divide-line"><li v-for="t in p.tyres" :key="t.id" class="flex justify-between gap-3 py-2"><span class="min-w-0"><span class="font-medium">{{ SEASONS[t.season] }}</span><span class="block break-words text-quiet">{{ [t.brand, t.size].filter(Boolean).join(', ') }}</span></span><span class="shrink-0 text-right">{{ t.state === 'STORED' ? 'We keep them' : 'On the car' }}<span v-if="t.least" class="block tabular-nums">{{ Number(t.least) }} mm</span></span></li></ul></section>
        <section v-if="p.visits.length" class="panel p-5" aria-label="What was done"><h2 class="text-base font-semibold">What was done</h2><ul class="mt-2 divide-y divide-line"><li v-for="x in p.visits" :key="x.id" class="py-2"><p class="font-medium break-words">{{ x.problem }}</p><p class="text-quiet">{{ day(x.at.slice(0, 10)) }}{{ x.meter ? `, ${distance(x.meter)}` : '' }}</p></li></ul></section>
      </div>
      <CheckPrint v-if="printing && p.check" :company="p.company" :number="p.check.number" :car="p.car" :text="p.check.text" :lines="p.check.lines.map((l) => ({ ...l, price: l.price ? money(l.price) : null }))" />
    </template>
  </main>
</template>
