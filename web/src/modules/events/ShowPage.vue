<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { get, post } from '../../core/api'
import { formatMoney } from '../../core/format'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import AskQuestions from './AskQuestions.vue'
import PickTickets from './PickTickets.vue'
import { clock, day, inOrder, many, price, span, type Area, type Kind, type Pick, type Question, type Reply } from './kit'

/** One event: what it is, and buying tickets for it. */
interface Offer extends Kind { was: string | null; money: string }
interface Point { at: string; title: string; who: string | null; room: string | null; about: string | null }
interface Show {
  company: string; zone: string; id: string; name: string; category: string | null; state: string; startsAt: string; endsAt: string; doorsAt: string | null; place: string | null; directions: string | null; about: string | null; rules: string | null; picture: boolean
  kinds: Offer[]; areas: Area[]; programme: Point[]; questions: Question[]; fee: string; most: number; selling: boolean; payNow: boolean; payLater: boolean; payDays: number; cancelDays: number | null; codeProblem: string | null; currency: string
}
const route = useRoute()
const router = useRouter()
const company = route.params.company as string
const path = `/api/open/events/${company}/show/${route.params.id as string}`
const code = ref(String(route.query.code ?? ''))
const typed = ref(code.value)
const { data: e, error, refetch } = useQuery({
  queryKey: computed(() => ['open-event', path, code.value]), retry: false, placeholderData: (before: Show | undefined) => before,
  queryFn: async () => { const s = await get<Show>(`${path}${code.value ? `?code=${encodeURIComponent(code.value)}` : ''}`); document.title = `${s.name}, ${s.company}`; return s },
})
const money = (n: number | string) => formatMoney(n, e.value!.currency)
const kinds = computed(() => (e.value?.kinds ?? []).map((k) => ({ ...k, wasMoney: k.was ? money(k.was) : null })))
const picks = ref<Pick[]>([])
const answers = ref<Reply[]>([])
const names = computed(() => inOrder(kinds.value, picks.value))
const sum = computed(() => price(kinds.value, picks.value, e.value?.fee ?? 0))
watch(names, (now) => { answers.value = answers.value.filter((a) => a.ticket === null || a.ticket < now.length) })
// A kind that only a code opened is not there any more without it.
watch(kinds, (now) => { if (picks.value.some((p) => !now.some((k) => k.id === p.kind))) picks.value = picks.value.filter((p) => now.some((k) => k.id === p.kind)) })
const days = computed(() => { const by = new Map<string, Point[]>(); for (const p of e.value?.programme ?? []) { const d = day(p.at, e.value!.zone); by.set(d, [...(by.get(d) ?? []), p]) } return [...by] })

const v = ref({ name: '', email: '', phone: '', agreed: false, website: '' })
const how = ref('')
const later = computed(() => !!e.value?.payLater && (!e.value.payNow || how.value === 'LATER'))
const form = useForm()
async function buy() {
  let key = ''
  const ok = await form.submit(async () => { key = (await post<{ key: string }>(`${path}/buy`, { ...v.value, phone: v.value.phone.trim() || null, code: code.value || null, picks: picks.value, answers: answers.value, later: later.value })).key })
  if (!ok) { await refetch(); return }
  await router.push({ path: `/tickets/${company}/${key}`, query: sum.value.total && !later.value ? { buy: '1' } : {} })
}
const waiting = ref<Kind | null>(null)
const w = ref({ places: '1' })
const waits = useForm()
const listed = ref(false)
async function wait() {
  if (await waits.submit(() => post(`${path}/wait`, { ...v.value, phone: v.value.phone.trim() || null, kind: waiting.value!.id, places: Number(w.value.places) || 0 }))) { listed.value = true; waiting.value = null }
}
</script>

<template>
  <main class="mx-auto min-h-dvh w-full max-w-5xl px-4 py-6 text-sm sm:py-10">
    <div v-if="error && !e" role="alert" class="panel p-6"><h1 class="text-lg font-semibold">We cannot find this event</h1><p class="mt-2 text-quiet">It may be over, or not on sale yet.</p></div>
    <USkeleton v-else-if="!e" class="h-96 w-full rounded-xl" aria-label="Loading" />
    <div v-else class="grid grid-cols-1 items-start gap-6 lg:grid-cols-[minmax(0,1fr)_24rem]">
      <div class="space-y-6">
        <header><p class="text-quiet">{{ e.company }}<template v-if="e.category">, {{ e.category }}</template></p><h1 class="text-3xl font-semibold tracking-tight break-words">{{ e.name }}</h1>
          <dl class="mt-4 space-y-2 text-base"><div class="flex gap-3"><dt><UIcon name="i-lucide-calendar" class="mt-1 size-4 text-quiet" /><span class="sr-only">When</span></dt><dd>{{ span(e.startsAt, e.endsAt, e.zone) }}<span v-if="e.doorsAt" class="block text-sm text-quiet">Doors open at {{ clock(e.doorsAt, e.zone) }}</span></dd></div><div v-if="e.place" class="flex gap-3"><dt><UIcon name="i-lucide-map-pin" class="mt-1 size-4 text-quiet" /><span class="sr-only">Where</span></dt><dd class="whitespace-pre-line">{{ e.place }}</dd></div></dl></header>
        <img v-if="e.picture" :src="`${path}/picture`" alt="" class="max-h-96 w-full rounded-xl object-cover">
        <p v-if="e.about" class="max-w-prose text-base leading-relaxed whitespace-pre-line">{{ e.about }}</p>
        <section v-if="days.length" aria-label="Programme"><h2 class="text-lg font-semibold">Programme</h2><div v-for="[d, points] in days" :key="d"><h3 v-if="days.length > 1" class="mt-4 font-medium">{{ d }}</h3><ul class="mt-2 divide-y divide-line"><li v-for="p in points" :key="p.at + p.title" class="flex gap-4 py-2.5"><span class="w-12 shrink-0 tabular-nums text-quiet">{{ clock(p.at, e.zone) }}</span><div><p class="font-medium">{{ p.title }}</p><p v-if="p.who || p.room" class="text-quiet">{{ [p.who, p.room].filter(Boolean).join(', ') }}</p><p v-if="p.about" class="mt-1">{{ p.about }}</p></div></li></ul></div></section>
        <section v-if="e.directions" aria-label="How to get there"><h2 class="text-lg font-semibold">How to get there</h2><p class="mt-1 max-w-prose whitespace-pre-line">{{ e.directions }}</p></section>
        <section v-if="e.rules || e.cancelDays !== null" aria-label="Good to know"><h2 class="text-lg font-semibold">Good to know</h2><p v-if="e.rules" class="mt-1 max-w-prose whitespace-pre-line">{{ e.rules }}</p><p v-if="e.cancelDays !== null" class="mt-1">You can cancel yourself {{ e.cancelDays ? `until ${many(e.cancelDays, 'day')} before` : 'until it starts' }}, and get your money back.</p></section>
      </div>
      <p v-if="e.state === 'CANCELLED'" class="panel p-5 text-base font-medium">This event does not take place.</p>
      <p v-else-if="!e.selling" class="panel p-5">Tickets are not sold here any more.</p>
      <form v-else class="panel space-y-5 p-5" novalidate @submit.prevent="buy">
        <h2 class="text-lg font-semibold">Tickets</h2>
        <p v-if="listed" role="status" class="rounded-md bg-success/10 p-3">You are on the waiting list. We write to you as soon as places are free.</p>
        <PickTickets v-model="picks" :kinds :areas="e.areas" :most="e.most"><template #full="{ kind: k }"><template v-if="k.closed">{{ k.closed }}</template><button v-else type="button" class="link" @click="waits.problem.value = ''; waiting = k">Sold out. Tell me when places are free</button></template></PickTickets>
        <p v-if="form.fields.value.picks" role="alert" class="text-bad">{{ form.fields.value.picks }}</p>
        <div class="flex items-end gap-2 border-t border-line pt-4"><TextField v-model="typed" class="min-w-0 flex-1" label="Code" maxlength="40" autocapitalize="characters" :error="e.codeProblem ?? form.fields.value.code" @keydown.enter.prevent="code = typed.trim()" /><UButton color="neutral" variant="outline" class="min-h-9" :class="(e.codeProblem || form.fields.value.code) && 'mb-6'" @click="code = typed.trim()">Use it</UButton></div>
        <template v-if="names.length">
          <div v-if="e.questions.length" class="space-y-5 border-t border-line pt-4"><AskQuestions v-model="answers" :questions="e.questions" :tickets="names" /><p v-if="form.fields.value.answers" role="alert" class="text-bad">{{ form.fields.value.answers }}</p></div>
          <div class="space-y-4 border-t border-line pt-4"><TextField v-model="v.name" label="Your name" required maxlength="200" autocomplete="name" :error="form.fields.value.name" /><TextField v-model="v.email" type="email" label="Email" required maxlength="200" autocomplete="email" help="Your tickets are sent here." :error="form.fields.value.email" /><TextField v-model="v.phone" type="tel" label="Phone, if you like" maxlength="40" autocomplete="tel" :error="form.fields.value.phone" /><input v-model="v.website" class="hidden" tabindex="-1" autocomplete="off" aria-hidden="true">
            <div><label class="flex items-start gap-2"><input v-model="v.agreed" type="checkbox" class="mt-0.5"><span>{{ e.company }} may keep these details for my tickets.</span></label><p v-if="form.fields.value.agreed" class="mt-1 text-bad">{{ form.fields.value.agreed }}</p></div></div>
          <fieldset v-if="sum.total && e.payNow && e.payLater" class="space-y-2 border-t border-line pt-4"><legend class="sr-only">Payment</legend><label class="flex items-center gap-2"><input v-model="how" type="radio" value="">Pay now</label><label class="flex items-center gap-2"><input v-model="how" type="radio" value="LATER">Pay within {{ many(e.payDays, 'day') }}</label></fieldset>
          <dl class="space-y-1 border-t border-line pt-4"><div v-if="sum.fee" class="flex justify-between"><dt class="text-quiet">Booking fee</dt><dd class="tabular-nums">{{ money(sum.fee) }}</dd></div><div class="flex justify-between text-base font-semibold"><dt>Together</dt><dd class="tabular-nums">{{ sum.total ? money(sum.total) : 'Free' }}</dd></div></dl>
        </template>
        <p v-if="sum.total && !e.payNow && !e.payLater" class="rounded-md bg-warning/10 p-3">Tickets cannot be paid here at the moment. Please contact us.</p>
        <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-bad">{{ form.problem.value }}</p>
        <UButton type="submit" size="lg" block :loading="form.busy.value" :disabled="!names.length || (!!sum.total && !e.payNow && !e.payLater)">{{ !names.length ? 'Choose your tickets' : !sum.total ? 'Get my tickets' : later ? 'Reserve' : 'Go on to pay' }}</UButton>
      </form>
    </div>
    <ModalDialog v-if="waiting && e" title="Waiting list" @close="waiting = null"><form class="space-y-4 text-sm" novalidate @submit.prevent="wait"><p>For {{ waiting.name }}. When places are free, we keep them for you for a while and send you a mail.</p><TextField v-model="w.places" label="How many places" inputmode="numeric" :error="waits.fields.value.places" /><TextField v-model="v.name" label="Your name" required maxlength="200" autocomplete="name" :error="waits.fields.value.name" /><TextField v-model="v.email" type="email" label="Email" required maxlength="200" autocomplete="email" :error="waits.fields.value.email" />
      <div><label class="flex items-start gap-2"><input v-model="v.agreed" type="checkbox" class="mt-0.5"><span>{{ e.company }} may keep these details for the waiting list.</span></label><p v-if="waits.fields.value.agreed" class="mt-1 text-bad">{{ waits.fields.value.agreed }}</p></div><p v-if="waits.problem.value && !Object.keys(waits.fields.value).length" role="alert" class="text-bad">{{ waits.problem.value }}</p><div class="flex justify-end"><UButton type="submit" :loading="waits.busy.value">Put me on the list</UButton></div></form></ModalDialog>
  </main>
</template>
