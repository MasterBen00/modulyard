<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { useRoute } from 'vue-router'
import { get, post } from '../../core/api'
import { formatDate, formatMoney } from '../../core/format'
import PhotoButton from '../../core/ui/PhotoButton.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { together } from './kit'

/** An estimate, a variation, a question or a defect behind its own address, for a client, an architect or a subcontractor. */
interface Line { id: string; code: string | null; name: string; unit: string | null; quantity: string; price: string; amount: string; optional: boolean; chosen: boolean; value: string }
interface Page {
  kind: 'ESTIMATE' | 'QUESTION' | 'VARIATION' | 'DEFECT'; company: string; project: string | null; number: string; name: string; state: string; asks: boolean; text: string | null; address: string | null; parts: { name: string; lines: Line[]; total: string }[]; total: string | null; value: string | null; currency: string; until: string | null; over: boolean; days: number | null; terms: string | null
  answer: string | null; answeredBy: string | null; place: string | null; urgent: boolean; drawing: { code: string; name: string; revision: string; file: boolean; pdf: boolean; x: string | null; y: string | null } | null; photo: boolean; fixedPhoto: boolean
}
const route = useRoute()
const client = useQueryClient()
const path = `/api/open/construction/${route.params.company as string}/${route.params.key as string}`
const { data: p, error } = useQuery({ queryKey: ['open-build', path], queryFn: () => get<Page>(path), retry: false })
const name = ref('')
const agreed = ref(false)
const saysNo = ref(false)
const text = ref('')
const days = ref('')
const cost = ref(false)
const photo = ref<File | null>(null)
const ticked = ref<string[]>([])
const extras = computed(() => (p.value?.parts ?? []).flatMap((x) => x.lines).map((l) => ({ id: l.id, value: Number(l.value), optional: l.optional })))
const sum = computed(() => (p.value?.asks && p.value.kind === 'ESTIMATE' ? formatMoney(together(Number(p.value.value), extras.value, ticked.value), p.value.currency) : p.value?.total))
const form = useForm()
const send = (what: string, body: unknown) => form.submit(async () => { await post(`${path}/${what}`, body); await client.invalidateQueries({ queryKey: ['open-build'] }) })
const answer = () => {
  if (p.value?.kind === 'QUESTION') return send('answer', { name: name.value, text: text.value, extraDays: Number(days.value) || null, changesCost: cost.value })
  if (p.value?.kind === 'DEFECT') { const body = new FormData(); body.append('name', name.value); if (text.value) body.append('note', text.value); if (photo.value) body.append('file', photo.value); return send('fixed', body) }
  return saysNo.value ? send('no', { name: name.value, why: text.value }) : send('yes', { name: name.value, agreed: agreed.value, chosen: ticked.value })
}
const headline = computed(() => {
  const x = p.value
  if (!x) return ''
  if (x.over && x.kind === 'ESTIMATE') return 'This price is not valid any more'
  return { ESTIMATE: { DRAFT: 'We are working on this price', SENT: 'Our price for you', WON: 'Thank you, you said yes', LOST: 'You said no to this price' }, VARIATION: { DRAFT: 'We are working on this', SENT: 'May we change this?', AGREED: 'Thank you, this is agreed', REFUSED: 'You did not agree to this' }, QUESTION: { DRAFT: 'Our question', SENT: 'We need an answer from you', ANSWERED: 'Thank you for your answer', CLOSED: 'This question is closed' }, DEFECT: { OPEN: 'Please repair this', FIXED: 'Thank you, we will look at it', DONE: 'This is good now' } }[x.kind][x.state as 'SENT'] ?? ''
})
const bad = computed(() => form.problem.value && !Object.keys(form.fields.value).length)
</script>

<template>
  <main class="mx-auto min-h-dvh w-full max-w-3xl space-y-5 px-4 py-6 text-sm sm:py-10">
    <div v-if="error && !p" role="alert" class="panel p-6"><h1 class="text-lg font-semibold">We cannot find this page</h1><p class="mt-2 text-quiet">Open the link in our newest email again, or ask us for a new one.</p></div>
    <USkeleton v-else-if="!p" class="h-96 w-full rounded-xl" aria-label="Loading" />
    <template v-else>
      <header><p class="text-quiet">{{ p.company }}</p><h1 class="text-2xl font-semibold tracking-tight">{{ p.name }}</h1><p class="mt-1 text-quiet">{{ [p.number, p.project, p.address].filter(Boolean).join(', ') }}</p></header>
      <section class="panel space-y-3 p-5" aria-label="What it is about"><h2 class="text-lg font-semibold">{{ headline }}</h2>
        <p v-if="p.kind === 'ESTIMATE' && p.asks && p.until">It is valid until {{ formatDate(p.until) }}.</p><p v-if="p.kind === 'ESTIMATE' && p.over">Please ask us for a new one.</p>
        <p v-if="p.kind === 'QUESTION' && p.asks && p.until">Please answer by {{ formatDate(p.until) }}, so the work can go on.</p>
        <p v-if="p.kind === 'DEFECT' && p.state === 'OPEN' && p.until" :class="(p.over || p.urgent) && 'font-medium text-bad'">{{ p.over ? 'This was due on' : p.urgent ? 'It is urgent. Please do it by' : 'Please do it by' }} {{ formatDate(p.until) }}.</p>
        <p v-if="p.place" class="font-medium">{{ p.place }}</p><p v-if="p.text" class="whitespace-pre-line">{{ p.text }}</p>
        <p v-if="p.kind === 'VARIATION' && p.days">{{ p.days > 0 ? `The work takes ${p.days} days longer.` : `The work is ready ${-p.days} days earlier.` }}</p>
        <div v-if="p.photo || p.fixedPhoto" class="grid grid-cols-1 gap-3 sm:grid-cols-2"><a v-if="p.photo" :href="`${path}/file/photo`" target="_blank" rel="noopener"><img :src="`${path}/file/photo`" alt="What is wrong" class="w-full rounded-md"></a><a v-if="p.fixedPhoto" :href="`${path}/file/fixed`" target="_blank" rel="noopener"><img :src="`${path}/file/fixed`" alt="After the repair" class="w-full rounded-md"></a></div>
      </section>
      <section v-if="p.drawing" class="panel p-5" aria-label="Drawing"><h2 class="text-base font-semibold">Drawing {{ p.drawing.code }}, {{ p.drawing.name }}</h2><p class="text-quiet">Revision {{ p.drawing.revision }}</p><a v-if="p.drawing.file" :href="`${path}/file/drawing`" target="_blank" rel="noopener" class="mt-3 block"><span v-if="p.drawing.pdf" class="link">Open the drawing</span><span v-else class="relative block overflow-hidden rounded-md border border-line bg-white"><img :src="`${path}/file/drawing`" :alt="`Drawing ${p.drawing.code}`" class="block w-full"><span v-if="p.drawing.x !== null && p.drawing.y !== null" class="absolute size-6 -translate-x-1/2 -translate-y-1/2 rounded-full border-4 border-(--ui-error) bg-white/60" :style="{ left: `${Number(p.drawing.x) * 100}%`, top: `${Number(p.drawing.y) * 100}%` }" /></span></a></section>
      <section v-if="p.parts.length" class="panel p-5" aria-label="Price"><template v-for="part in p.parts" :key="part.name"><h2 v-if="part.name" class="mt-4 flex justify-between gap-3 text-base font-semibold first:mt-0"><span>{{ part.name }}</span><span class="tabular-nums">{{ part.total }}</span></h2>
          <ul class="divide-y divide-line"><li v-for="l in part.lines" :key="l.id" class="flex justify-between gap-3 py-2.5"><component :is="l.optional && p.asks ? 'label' : 'span'" class="flex min-w-0 items-start gap-2"><input v-if="l.optional && p.asks" v-model="ticked" type="checkbox" :value="l.id" class="mt-0.5"><span>{{ l.name }}<span class="block text-xs text-quiet">{{ l.quantity }} {{ l.unit }} at {{ l.price }}{{ l.optional ? (p.asks ? '. An extra, if you like' : l.chosen ? '. An extra you chose' : '. An extra, not chosen') : '' }}</span></span></component><span class="shrink-0 tabular-nums" :class="l.optional && !l.chosen && !ticked.includes(l.id) && 'text-quiet'">{{ l.amount }}</span></li></ul></template>
        <p class="mt-3 flex justify-between gap-3 border-t border-line pt-3 text-base font-semibold" aria-live="polite"><span>{{ p.kind === 'VARIATION' ? 'The price changes by, without tax' : 'Together, without tax' }}</span><span class="tabular-nums">{{ sum }}</span></p></section>
      <section v-if="p.answer || (p.answeredBy && !p.asks)" class="panel p-5" aria-label="Answer"><h2 class="text-base font-semibold">{{ p.kind === 'DEFECT' ? 'What was repaired' : p.answeredBy ? `Answered by ${p.answeredBy}` : 'Answer' }}</h2><p v-if="p.answer" class="mt-2 whitespace-pre-line">{{ p.answer }}</p></section>
      <form v-if="p.asks" class="panel space-y-4 p-5" novalidate @submit.prevent="answer"><h2 class="text-base font-semibold">{{ { ESTIMATE: 'Your answer', VARIATION: 'Your answer', QUESTION: 'Your answer', DEFECT: 'It is repaired' }[p.kind] }}</h2>
        <div v-if="p.kind === 'QUESTION' || p.kind === 'DEFECT' || saysNo"><label for="answer" class="mb-1.5 block font-medium">{{ p.kind === 'QUESTION' ? 'Answer' : p.kind === 'DEFECT' ? 'What did you do?' : 'Why not? You do not have to say it' }}</label><textarea id="answer" v-model="text" class="input min-h-28" maxlength="4000" /><p v-if="form.fields.value.text" class="mt-1 text-bad">{{ form.fields.value.text }}</p></div>
        <template v-if="p.kind === 'QUESTION'"><TextField v-model="days" label="Does it take longer? Days" inputmode="numeric" :error="form.fields.value.extraDays" /><label class="flex items-center gap-2"><input v-model="cost" type="checkbox">It changes the cost</label></template>
        <p v-if="p.kind === 'DEFECT'" class="flex items-center gap-3"><PhotoButton label="Photo after the repair" @photos="photo = $event[0] ?? null" /><span v-if="photo" class="break-all text-quiet">{{ photo.name }}</span></p>
        <TextField v-model="name" label="Your name" required maxlength="200" autocomplete="name" :error="form.fields.value.name" />
        <template v-if="(p.kind === 'ESTIMATE' || p.kind === 'VARIATION') && !saysNo"><details v-if="p.terms"><summary class="cursor-pointer">Our terms</summary><p class="mt-2 whitespace-pre-line text-quiet">{{ p.terms }}</p></details><label class="flex items-start gap-2"><input v-model="agreed" type="checkbox" class="mt-0.5"><span>{{ p.kind === 'ESTIMATE' ? 'You may do the work for this price' : 'I agree to this change and its price' }}</span></label><p v-if="form.fields.value.agreed" class="text-bad">{{ form.fields.value.agreed }}</p></template>
        <p v-if="bad" role="alert" class="text-bad">{{ form.problem.value }}</p>
        <div class="flex flex-wrap items-center gap-3"><UButton type="submit" size="lg" class="min-h-11" :color="saysNo ? 'neutral' : 'primary'" :loading="form.busy.value">{{ p.kind === 'QUESTION' ? 'Send the answer' : p.kind === 'DEFECT' ? 'It is repaired' : saysNo ? 'Send my no' : p.kind === 'ESTIMATE' ? `Yes, for ${sum}` : 'Yes, I agree' }}</UButton><button v-if="p.kind === 'ESTIMATE' || p.kind === 'VARIATION'" type="button" class="link" @click="saysNo = !saysNo">{{ saysNo ? 'Back' : 'No, thank you' }}</button></div>
      </form>
    </template>
  </main>
</template>
