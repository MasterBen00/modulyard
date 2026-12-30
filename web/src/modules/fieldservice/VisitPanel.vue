<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { useRouter } from 'vue-router'
import { get, post, put } from '../../core/api'
import { formatDate, formatMoment, formatMoney } from '../../core/format'
import type { Rec, RecordType } from '../../core/records/types'
import { can } from '../../core/session'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import PhotoButton from '../../core/ui/PhotoButton.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { attempt, toast } from '../../core/ui/toast'
import RunningBill from '../accounting/RunningBill.vue'
import EventList from './EventList.vue'
import PlanDialog from './PlanDialog.vue'
import { MOMENTS, OPEN, OUTCOMES, STATES, plain, time, wayTo, type About, type Photo } from './kit'

/** Everything about one visit beside its form: what comes next, messages, photos, parts and the bill. */
const props = defineProps<{ type: RecordType; record: Rec }>()
const client = useQueryClient()
const router = useRouter()
const path = `/api/fieldservice/visits/${props.record.id}`
const { data: a } = useQuery({ queryKey: ['side', 'fieldservice', props.record.id], queryFn: () => get<About>(path), refetchInterval: 30_000 })
const v = computed(() => props.record.values)
const state = computed(() => String(v.value.state))
const active = computed(() => !props.record.archived && OPEN.includes(state.value))
const refresh = () => Promise.all(['record', 'list', 'side', 'fieldservice'].map((k) => client.invalidateQueries({ queryKey: [k] })))
const act = (work: () => Promise<unknown>, done?: string) => attempt(async () => { await work(); await refresh() }, done)
const form = useForm()
const dialog = ref<'' | 'plan' | 'yes' | 'no' | 'cancel' | 'again'>('')
const text = ref('')
const by = ref('')
const show = (d: typeof dialog.value) => { form.problem.value = ''; form.fields.value = {}; text.value = ''; by.value = a.value?.contact ?? ''; dialog.value = d }
const send = async (work: () => Promise<unknown>, done: string) => { if (await form.submit(work)) { dialog.value = ''; toast(done); await refresh() } }
async function again() { let id = ''; if (await form.submit(async () => { id = (await post<{ id: string }>(`${path}/again`, { text: text.value })).id })) { dialog.value = ''; await refresh(); await router.push(`/r/fieldservice.visit/${id}`) } }
async function invoice() { let id = ''; if (await act(async () => { id = (await post<{ id: string }>(`${path}/invoice`)).id }, 'The invoice is ready to be sent')) await router.push(`/r/accounting.invoice/${id}`) }
const words = ref('')
const secret = ref(false)
async function say() { if (await act(() => post(`${path}/say`, { text: words.value, open: !secret.value }), secret.value ? 'Written down' : a.value?.email ? 'Sent' : 'Shown on the page of the visit')) words.value = '' }
const moment = ref('BEFORE')
const shown = ref(true)
const photos = (files: File[]) => act(async () => { for (const f of files) { const body = new FormData(); body.append('file', f); const file = (await post<{ id: string }>(`/api/files/of/fieldservice.visit/${props.record.id}`, body)).id; await post(`${path}/photos`, { file, moment: moment.value, open: shown.value }) } })
const toggle = (p: Photo) => act(() => put(`${path}/photos/${p.id}`, { open: !p.open }), p.open ? 'Hidden from the customer' : 'The customer sees it')
const copy = () => attempt(() => navigator.clipboard.writeText(a.value!.page!), 'Copied')
const renew = () => act(() => post(`${path}/new-page`), 'The old address does not work any more')
const outcome = computed(() => OUTCOMES.find(([k]) => k === v.value.outcome)?.[1])
</script>

<template>
  <template v-if="a">
    <section class="panel space-y-3 p-4 text-sm" aria-label="What comes next">
      <div><h2 class="font-semibold">{{ STATES[state] }}{{ outcome ? `: ${outcome.toLowerCase()}` : '' }}</h2><p v-if="a.worker && v.startsAt">{{ a.worker }}, {{ formatMoment(v.startsAt as string) }}</p><p class="text-quiet">{{ a.person || a.contact }}<template v-if="a.phone">, <a :href="`tel:${a.phone.replace(/[^+\d]/g, '')}`" class="link">{{ a.phone }}</a></template></p><p v-if="a.address" class="text-quiet">{{ a.address }}<template v-if="wayTo(a)">. <a :href="wayTo(a)!" target="_blank" rel="noopener" class="link">The way there</a></template></p></div>
      <p v-if="active && a.needsYes" class="rounded-md bg-warning/10 p-3">The customer has not agreed to {{ formatMoney(v.total as string) }} yet{{ v.quotedAt ? `. The price was sent ${formatMoment(v.quotedAt as string)}` : '' }}.</p>
      <p v-if="a.equipmentWarranty && active" class="text-quiet">Warranty of the maker until {{ formatDate(a.equipmentWarranty) }}</p>
      <div v-if="!record.archived" class="flex flex-wrap gap-2">
        <UButton v-if="a.canPlan && ['ASKED', 'PLANNED'].includes(state)" size="sm" icon="i-lucide-calendar-plus" @click="show('plan')">{{ state === 'ASKED' ? 'Plan it' : 'Another time' }}</UButton>
        <UButton v-if="a.canWork && ['PLANNED', 'ON_WAY', 'WORKING'].includes(state)" size="sm" :color="a.mine ? 'primary' : 'neutral'" :variant="a.mine ? 'solid' : 'outline'" icon="i-lucide-hard-hat" :to="`/fieldservice/visit/${record.id}`">Do the visit</UButton>
        <template v-if="active && a.needsYes && (a.canPlan || a.mine)"><UButton size="sm" color="neutral" variant="outline" icon="i-lucide-thumbs-up" @click="show('yes')">Customer said yes</UButton><UButton v-if="v.quotedAt" size="sm" color="neutral" variant="outline" icon="i-lucide-thumbs-down" @click="show('no')">Customer said no</UButton></template>
        <UButton v-if="state === 'DONE' && can('fieldservice.money.record') && Number(v.total)" size="sm" icon="i-lucide-receipt" @click="invoice">Make the invoice</UButton>
        <UButton v-if="state === 'DONE' && a.canPlan" size="sm" color="neutral" variant="outline" icon="i-lucide-undo-2" @click="show('again')">The fault is back</UButton>
        <UButton v-if="a.canPlan && ['ASKED', 'PLANNED', 'ON_WAY'].includes(state)" size="sm" color="neutral" variant="ghost" @click="show('cancel')">Cancel the visit</UButton>
      </div>
      <p v-if="state === 'DONE'" class="text-quiet">{{ time(Number(v.worked ?? 0)) }} of work{{ v.signedBy ? `, signed by ${v.signedBy}` : '' }}{{ v.warrantyUntil ? `, warranty until ${formatDate(v.warrantyUntil as string)}` : '' }}</p>
      <p v-if="v.stars" class="flex items-center gap-1" :aria-label="`${v.stars} of 5 stars`"><UIcon v-for="i in 5" :key="i" name="i-lucide-star" class="size-4" :class="i <= Number(v.stars) ? 'text-warning' : 'text-line'" /></p>
    </section>

    <section v-if="a.access || a.equipment" class="panel space-y-2 p-4 text-sm" aria-label="Good to know"><h2 class="font-semibold">Good to know</h2><p v-if="a.access" class="flex items-start gap-1.5 whitespace-pre-line"><UIcon name="i-lucide-key-round" class="mt-0.5 size-4 shrink-0 text-quiet" />{{ a.access }}</p><p v-if="a.equipment">{{ a.equipment }}<span class="block text-quiet">{{ [a.equipmentSpot, a.equipmentSerial].filter(Boolean).join(', ') }}</span></p></section>

    <section v-if="a.stock && a.parts.length" class="panel p-4 text-sm" aria-label="Parts"><h2 class="font-semibold">Parts</h2><ul class="mt-2 divide-y divide-line"><li v-for="p in a.parts" :key="p.item" class="py-2"><RouterLink :to="`/r/catalogue.item/${p.item}`" class="link">{{ p.name }}</RouterLink><span class="block text-xs" :class="Number(p.wanted) - Number(p.taken) > Number(p.free ?? 0) ? 'text-bad' : 'text-quiet'">{{ Number(p.taken) ? `${plain(p.taken)} taken from the stock` : `${plain(p.wanted)} needed, ${plain(p.free)} in the van` }}</span></li></ul></section>

    <section class="panel space-y-3 p-4 text-sm" aria-label="Messages">
      <div class="flex items-center justify-between gap-2"><h2 class="font-semibold">Messages and steps</h2><UButton v-if="a.unseen && (a.canPlan || a.canWork)" size="sm" color="neutral" variant="outline" @click="act(() => post(`${path}/seen`))">I read {{ a.unseen === 1 ? 'it' : 'them' }}</UButton></div>
      <form v-if="(a.canPlan || a.canWork) && !record.archived" class="space-y-2" @submit.prevent="say"><textarea v-model="words" class="input min-h-16" maxlength="4000" :aria-label="secret ? 'Note for us' : 'Message to the customer'" :placeholder="secret ? 'Only we read this' : `Write to ${a.contact}`" /><div class="flex flex-wrap items-center justify-between gap-2"><label class="flex items-center gap-2"><input v-model="secret" type="checkbox">Only for us</label><UButton type="submit" size="sm" :disabled="!words.trim()">{{ secret ? 'Write it down' : 'Send' }}</UButton></div></form>
      <EventList :events="a.events" />
    </section>

    <section class="panel space-y-3 p-4 text-sm" aria-label="Photos"><h2 class="font-semibold">Photos</h2>
      <ul v-if="a.photos.length" class="grid grid-cols-3 gap-2"><li v-for="p in a.photos" :key="p.id" class="text-xs"><a :href="`/api/files/${p.file}`" target="_blank" rel="noopener"><img :src="`/api/files/${p.file}`" :alt="MOMENTS[p.moment]" class="aspect-square w-full rounded-md border border-line bg-white object-cover"></a><span class="mt-1 block text-quiet">{{ MOMENTS[p.moment] }}</span><button v-if="(a.canPlan || a.canWork) && p.moment !== 'SIGNED'" type="button" class="link" @click="toggle(p)">{{ p.open ? 'Hide it' : 'Show it' }}</button></li></ul>
      <div v-if="(a.canPlan || a.canWork) && !record.archived" class="flex flex-wrap items-center gap-3"><PhotoButton label="Add photos" @photos="photos" /><select v-model="moment" class="input w-28" aria-label="When"><option value="BEFORE">Before</option><option value="WORK">At work</option><option value="AFTER">After</option></select><label class="flex items-center gap-2"><input v-model="shown" type="checkbox">The customer sees them</label></div>
    </section>

    <RunningBill type="fieldservice.visit" :id="record.id" title="Bill" empty="The price goes on the bill when the visit is done. A payment ahead can be taken now." />

    <section v-if="a.page || a.earlier.length" class="panel space-y-3 p-4 text-sm" aria-label="More"><h2 class="font-semibold">More</h2>
      <div v-if="a.page"><p>The customer follows the visit here, answers the price and pays, without a password.</p><p class="mt-2 rounded-md bg-canvas p-2 text-xs break-all"><a :href="a.page" target="_blank" rel="noopener" class="link">{{ a.page }}</a></p><div class="mt-2 flex gap-3"><button type="button" class="link" @click="copy">Copy</button><button v-if="a.canPlan" type="button" class="link" @click="renew">New address</button></div></div>
      <div v-if="a.earlier.length"><h3 class="font-medium">Other visits to this place</h3><ul class="mt-1 divide-y divide-line"><li v-for="e in a.earlier" :key="e.id" class="py-2"><RouterLink :to="`/r/fieldservice.visit/${e.id}`" class="link">{{ e.number }}</RouterLink><span class="text-quiet">, {{ STATES[e.state]?.toLowerCase() }}{{ e.at ? `, ${formatMoment(e.at)}` : '' }}</span><span class="block">{{ e.found ?? e.kind }}</span></li></ul></div>
    </section>

    <PlanDialog v-if="dialog === 'plan'" :visit="{ id: record.id, number: String(v.number), minutes: Number(v.minutes), worker: (v.workerId as string) ?? null, startsAt: (v.startsAt as string) ?? null, wishOn: (v.wishOn as string) ?? null, wishPart: (v.wishPart as string) ?? null }" @close="dialog = ''" @done="dialog = ''; refresh()" />
    <ModalDialog v-if="dialog === 'yes'" title="The customer said yes" @close="dialog = ''"><form class="space-y-4 text-sm" @submit.prevent="send(() => post(`${path}/yes`, { by }), 'Written down')"><p>They agree to {{ formatMoney(v.total as string) }}{{ a.hourPrice ? `, and ${formatMoney(a.hourPrice)} for each hour` : '' }}.</p><TextField v-model="by" label="Who said it, and how" maxlength="200" :error="form.fields.value.by" /><p v-if="form.problem.value && !form.fields.value.by" role="alert" class="text-bad">{{ form.problem.value }}</p><div class="flex justify-end"><UButton type="submit" :loading="form.busy.value">They agree</UButton></div></form></ModalDialog>
    <ModalDialog v-if="dialog === 'no'" title="The customer said no" @close="dialog = ''"><form class="space-y-4 text-sm" @submit.prevent="send(() => post(`${path}/no`, { by, why: text }), 'Written down')"><p>The visit stays open. Change the price, or cancel the visit.</p><TextField v-model="by" label="Who said it" maxlength="200" /><TextField v-model="text" label="Why" maxlength="500" /><p v-if="form.problem.value" role="alert" class="text-bad">{{ form.problem.value }}</p><div class="flex justify-end"><UButton type="submit" :loading="form.busy.value">Write it down</UButton></div></form></ModalDialog>
    <ModalDialog v-if="dialog === 'cancel'" title="Cancel the visit" @close="dialog = ''"><form class="space-y-4 text-sm" @submit.prevent="send(() => post(`${path}/cancel`, { text }), 'Cancelled')"><p>Nobody goes there. You can plan it again later.</p><TextField v-model="text" label="Why" maxlength="500" /><p v-if="form.problem.value" role="alert" class="text-bad">{{ form.problem.value }}</p><div class="flex justify-end"><UButton type="submit" color="error" :loading="form.busy.value">Cancel the visit</UButton></div></form></ModalDialog>
    <ModalDialog v-if="dialog === 'again'" title="The fault is back" @close="dialog = ''"><form class="space-y-4 text-sm" @submit.prevent="again"><p>This makes a new visit. {{ v.warrantyUntil ? `Our warranty runs until ${formatDate(v.warrantyUntil as string)}. While it runs, the customer does not pay.` : 'There is no warranty on this one.' }}</p><TextField v-model="text" label="What is wrong now" maxlength="1000" :error="form.fields.value.text" /><p v-if="form.problem.value && !form.fields.value.text" role="alert" class="text-bad">{{ form.problem.value }}</p><div class="flex justify-end"><UButton type="submit" :loading="form.busy.value">Make the visit</UButton></div></form></ModalDialog>
  </template>
</template>
