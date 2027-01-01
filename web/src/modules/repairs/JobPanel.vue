<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { get, post, put } from '../../core/api'
import { formatDate, formatMoment, formatMoney } from '../../core/format'
import { newWith, type Rec, type RecordType } from '../../core/records/types'
import { can } from '../../core/session'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import PhotoButton from '../../core/ui/PhotoButton.vue'
import SignaturePad from '../../core/ui/SignaturePad.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { attempt, toast } from '../../core/ui/toast'
import RunningBill from '../accounting/RunningBill.vue'
import EventList from './EventList.vue'
import { LOOKS, MOMENTS, OUTCOMES, STATES, fitting, many, plain, priceOf, time, type Event, type Photo, type Start } from './kit'

/** Everything about one repair beside its form: what comes next, the clock, tests, parts, messages, photos and the bill. */
const props = defineProps<{ type: RecordType; record: Rec }>()
interface Earlier { id: string; number: string; problem: string; state: string; outcome: string | null; at: string | null; warrantyUntil: string | null; total: string }
interface About {
  device: string; contact: string; phone: string | null; email: string | null; needsYes: boolean; code: string | null; asksCode: boolean; meter: string; distanceUnit: string; events: Event[]; unseen: number; photos: Photo[]; clocks: { id: string; person: string; name: string; startedAt: string }[]; minutes: number; planned: number
  parts: { item: string; name: string; wanted: string; taken: string; free: string | null; nextOn: string | null }[]; stock: boolean; earlier: Earlier[]; warranty: Earlier | null; loan: { id: string; name: string; dueOn: string | null } | null; page: string | null; left: string; warrantyDays: number; payFirst: boolean; service: boolean; canBench: boolean; canDesk: boolean; me: string
}
interface Line { id: string; text: string; quantity: string; price: string; optional: boolean; answer: string }
interface Check { text: string; before: string | null; after: string | null; note: string | null }
const client = useQueryClient()
const router = useRouter()
const path = `/api/repairs/jobs/${props.record.id}`
const { data: a } = useQuery({ queryKey: ['side', 'repairs', props.record.id], queryFn: () => get<About>(path), refetchInterval: 30_000 })
const v = computed(() => props.record.values)
const state = computed(() => String(v.value.state))
const active = computed(() => !props.record.archived && ['RECEIVED', 'CHECKING', 'QUOTED', 'AGREED', 'PARTS', 'WORKING', 'TESTING'].includes(state.value))
const may = computed(() => a.value?.canBench || a.value?.canDesk)
const lines = computed(() => (v.value.lines as unknown as Line[] | null) ?? [])
const extras = computed(() => lines.value.filter((l) => l.optional))
const checks = computed(() => (v.value.checks as unknown as Check[] | null) ?? [])
const refresh = () => Promise.all(['record', 'list', 'side', 'repairs'].map((k) => client.invalidateQueries({ queryKey: [k] })))
const act = (work: () => Promise<unknown>, done?: string) => attempt(async () => { await work(); await refresh() }, done)
const form = useForm()
const dialog = ref<'' | 'yes' | 'no' | 'ready' | 'back' | 'again' | 'faults' | 'loan'>('')
const open = (d: typeof dialog.value) => { form.problem.value = ''; form.fields.value = {}; dialog.value = d }
const send = async (work: () => Promise<unknown>, done: string) => { if (await form.submit(work)) { dialog.value = ''; toast(done); await refresh() } }

const move = (to: string) => act(() => post(`${path}/move`, { to }), STATES[to])
const mine = computed(() => a.value?.clocks.find((c) => c.person === a.value?.me))
const clockOn = () => act(() => post(`${path}/start`))
const clockOff = () => act(() => post('/api/repairs/clock/stop'))
const takeParts = () => act(async () => { const r = await post<{ complete: boolean }>(`${path}/parts`); toast(r.complete ? 'All parts are taken from the stock' : 'What was there is taken. Some parts are still missing.', !r.complete) })
const missing = computed(() => (a.value?.parts ?? []).filter((p) => Number(p.wanted) > Number(p.taken)))

const words = ref('')
const secret = ref(false)
async function say() { if (await act(() => post(`${path}/say`, { text: words.value, open: !secret.value }), secret.value ? 'Written down' : a.value?.email ? 'Sent' : 'Shown on the page of the repair')) words.value = '' }
const seen = () => act(() => post(`${path}/seen`))

const moment = ref(['RECEIVED', 'BOOKED', 'CHECKING', 'QUOTED'].includes(state.value) ? 'BEFORE' : 'AFTER')
const shown = ref(true)
const photos = (files: File[]) => act(async () => { for (const f of files) { const body = new FormData(); body.append('file', f); const file = (await post<{ id: string }>(`/api/files/of/repairs.job/${props.record.id}`, body)).id; await post(`${path}/photos`, { file, moment: moment.value, open: shown.value }) } })
const toggle = (p: Photo) => act(() => put(`${path}/photos/${p.id}`, { open: !p.open }), p.open ? 'Hidden from the customer' : 'The customer sees it')

const testing = ref(false)
const tests = reactive<Record<string, { after: string; note: string }>>({})
function test() { for (const c of checks.value) tests[c.text] = { after: c.after ?? '', note: c.note ?? '' }; testing.value = true }
const all = () => { for (const t of Object.values(tests)) t.after ||= 'GOOD' }
const saveTests = () => act(async () => { await post(`${path}/tests`, Object.entries(tests).map(([text, t]) => ({ text, after: t.after || null, note: t.note.trim() || null }))); testing.value = false }, 'Saved')
const look = (k: string | null) => LOOKS.find(([x]) => x === k)?.[1] ?? 'Not looked at'

const by = ref('')
const why = ref('')
const chosen = ref<string[]>([])
function agree() { chosen.value = extras.value.filter((l) => l.answer === 'YES').map((l) => l.id); by.value = a.value?.contact ?? ''; open('yes') }
const back = reactive({ to: '', signature: null as string | null, invoice: false, serviced: false, unpaid: false })
function giving() { Object.assign(back, { to: a.value?.contact ?? '', signature: null, invoice: can('repairs.money.record'), serviced: false, unpaid: false }); open('back') }
async function giveBack() { let invoice: string | null = null; if (!(await form.submit(async () => { invoice = (await post<{ invoice: string | null }>(`${path}/return`, back)).invoice }))) return; dialog.value = ''; toast(invoice ? 'Given back. The invoice is ready to be sent.' : 'Given back'); await refresh(); if (invoice) await router.push(`/r/accounting.invoice/${invoice}`) }
const problem = ref('')
async function again() { let id = ''; if (await form.submit(async () => { id = (await post<{ id: string }>(`${path}/again`, { problem: problem.value })).id })) { dialog.value = ''; await refresh(); await router.push(`/r/repairs.job/${id}`) } }
const { data: s } = useQuery({ queryKey: ['repairs', 'start'], queryFn: () => get<Start>('/api/repairs/start'), enabled: computed(() => dialog.value === 'faults'), staleTime: 60_000 })
const { data: device } = useQuery({ queryKey: computed(() => ['record', 'repairs.device', v.value.deviceId]), queryFn: () => get<{ record: Rec }>(`/api/records/repairs.device/${v.value.deviceId as string}`), enabled: computed(() => dialog.value === 'faults') })
const list = computed(() => (s.value && device.value ? fitting(s.value.faults, String(device.value.record.values.kindId), String(device.value.record.values.model ?? '')) : []))
const picks = ref<string[]>([])
const extra = ref(false)
const looked = ref('')
const damaged = ref(false)
const code = ref<string | null>(null)
const saveCode = () => act(async () => { await put(`${path}/code`, { code: code.value }); code.value = null }, 'Saved')
const copy = () => attempt(() => navigator.clipboard.writeText(a.value!.page!), 'Copied')
const renew = () => act(() => post(`${path}/new-page`), 'The old address does not work any more')
const keep = () => act(() => post(`${path}/keep`), 'It stays with us')
</script>

<template>
  <template v-if="a">
    <section class="panel space-y-3 p-4 text-sm" aria-label="What comes next">
      <div class="flex items-start justify-between gap-2"><div><h2 class="font-semibold">{{ STATES[state] }}{{ v.outcome ? `: ${OUTCOMES[String(v.outcome)]?.toLowerCase()}` : '' }}</h2><p class="text-quiet">{{ a.contact }}<template v-if="a.phone">, <a :href="`tel:${a.phone.replace(/[^+\d]/g, '')}`" class="link">{{ a.phone }}</a></template></p></div><UButton size="sm" color="neutral" variant="ghost" icon="i-lucide-qr-code" :to="`/repairs/label/${record.id}`">Label</UButton></div>
      <p v-if="a.warranty && v.warranty === 'NONE' && active" class="rounded-md bg-warning/10 p-3">We repaired this before, in <RouterLink :to="`/r/repairs.job/${a.warranty.id}`" class="link">{{ a.warranty.number }}</RouterLink>, with a warranty until {{ formatDate(a.warranty.warrantyUntil) }}. If it is the same fault, set Who pays to our warranty.</p>
      <p v-if="active && a.needsYes && state !== 'QUOTED'" class="rounded-md bg-warning/10 p-3">The customer has not agreed to {{ formatMoney(v.total as string) }} yet{{ v.agreed ? `, only to ${formatMoney(v.agreed as string)}` : '' }}.</p>
      <p v-if="active && !lines.length" class="text-quiet">Add the work and the parts with their prices.</p>
      <div v-if="may && !record.archived" class="flex flex-wrap gap-2">
        <UButton v-if="(active || state === 'BOOKED') && can('repairs.job.edit')" size="sm" color="neutral" variant="outline" icon="i-lucide-tags" @click="picks = []; extra = false; open('faults')">From the price list</UButton>
        <template v-if="active && a.canDesk && lines.length && (a.needsYes || state === 'QUOTED')"><UButton size="sm" icon="i-lucide-thumbs-up" @click="agree">Customer said yes</UButton><UButton size="sm" color="neutral" variant="outline" icon="i-lucide-thumbs-down" @click="by = a.contact; why = ''; open('no')">Customer said no</UButton></template>
        <UButton v-if="state === 'RECEIVED'" size="sm" color="neutral" variant="outline" @click="move('CHECKING')">We look at it</UButton>
        <template v-if="active && !a.needsYes && lines.length"><UButton v-if="!['WORKING', 'TESTING'].includes(state)" size="sm" color="neutral" variant="outline" @click="move('WORKING')">On the bench</UButton><UButton v-if="state !== 'PARTS' && missing.length" size="sm" color="neutral" variant="outline" @click="move('PARTS')">Waits for parts</UButton><UButton v-if="state === 'WORKING'" size="sm" color="neutral" variant="outline" @click="move('TESTING')">Test it</UButton></template>
        <UButton v-if="active && !a.needsYes" size="sm" icon="i-lucide-check" @click="open('ready')">It is ready</UButton>
        <template v-if="state === 'READY' && a.canDesk"><UButton size="sm" icon="i-lucide-hand" @click="giving">Give it back</UButton><UButton size="sm" color="neutral" variant="ghost" @click="keep">They leave it with us</UButton></template>
        <UButton v-if="state === 'RETURNED' && a.canDesk" size="sm" color="neutral" variant="outline" icon="i-lucide-undo-2" @click="problem = ''; open('again')">It came back</UButton>
      </div>
      <p v-if="state === 'RETURNED' && v.warrantyUntil" class="text-quiet">Warranty until {{ formatDate(v.warrantyUntil as string) }}</p>
      <p v-if="v.stars" class="flex items-center gap-1" role="img" :aria-label="`${v.stars} of 5 stars`"><UIcon v-for="i in 5" :key="i" name="i-lucide-star" class="size-4" :class="i <= Number(v.stars) ? 'text-warning' : 'text-line'" /></p>
    </section>

    <section v-if="a.canBench && (active || a.minutes)" class="panel space-y-3 p-4 text-sm" aria-label="At the bench">
      <div class="flex items-center justify-between gap-2"><h2 class="font-semibold">At the bench</h2><span class="text-quiet">{{ time(a.minutes) }}{{ a.planned ? ` of ${time(a.planned)} planned` : '' }}</span></div>
      <ul v-if="a.clocks.length"><li v-for="c in a.clocks" :key="c.id" class="flex items-center gap-1.5"><UIcon name="i-lucide-timer" class="size-4 text-success" />{{ c.name }} since {{ formatMoment(c.startedAt) }}</li></ul>
      <div v-if="active" class="flex flex-wrap items-center gap-2"><UButton v-if="mine" size="sm" color="neutral" variant="outline" icon="i-lucide-square" @click="clockOff">Stop the clock</UButton><UButton v-else size="sm" color="neutral" variant="outline" icon="i-lucide-play" @click="clockOn">Start the clock</UButton><RouterLink v-if="can('repairs.work.create')" :to="newWith('repairs.work', { jobId: record.id }, { jobId: String(v.number) })" class="link">Write down time</RouterLink></div>
      <div v-if="a.asksCode && active" class="flex items-center gap-2 border-t border-line pt-3"><template v-if="code === null"><span>Code to open it: <span v-if="a.code" class="font-mono font-medium">{{ a.code }}</span><span v-else class="text-quiet">none</span></span><button type="button" class="link" @click="code = a.code ?? ''">Change</button></template><form v-else class="flex w-full gap-2" @submit.prevent="saveCode"><input v-model="code" class="input" maxlength="100" autocomplete="off" aria-label="Code to open it"><UButton type="submit" size="sm">Save</UButton></form></div>
    </section>

    <section v-if="a.stock && a.parts.length" class="panel p-4 text-sm" aria-label="Parts">
      <div class="flex items-center justify-between gap-2"><h2 class="font-semibold">Parts</h2><UButton v-if="active && a.canBench && missing.length" size="sm" color="neutral" variant="outline" :disabled="a.needsYes" @click="takeParts">Take from the stock</UButton></div>
      <ul class="mt-2 divide-y divide-line"><li v-for="p in a.parts" :key="p.item" class="py-2"><RouterLink :to="`/r/catalogue.item/${p.item}`" class="link">{{ p.name }}</RouterLink><span class="block text-xs" :class="Number(p.wanted) - Number(p.taken) > Number(p.free ?? 0) ? 'text-bad' : 'text-quiet'">{{ plain(p.taken) }} of {{ plain(p.wanted) }} taken<template v-if="Number(p.wanted) > Number(p.taken)">, {{ plain(p.free) }} in the warehouse{{ p.nextOn ? `, more on ${formatDate(p.nextOn)}` : '' }}</template></span></li></ul>
    </section>

    <section v-if="checks.length" class="panel p-4 text-sm" aria-label="Tests">
      <div class="flex items-center justify-between gap-2"><h2 class="font-semibold">Before and after</h2><UButton v-if="a.canBench && !testing && (active || state === 'READY')" size="sm" color="neutral" variant="outline" @click="test">Write down tests</UButton></div>
      <form v-if="testing" class="mt-2 space-y-3" @submit.prevent="saveTests"><ul class="divide-y divide-line"><li v-for="c in checks" :key="c.text" class="space-y-1.5 py-2"><div class="flex items-center justify-between gap-2"><span>{{ c.text }}<span v-if="c.before" class="block text-xs text-quiet">Before: {{ look(c.before).toLowerCase() }}</span></span><select v-model="tests[c.text]!.after" class="input w-36" :aria-label="`${c.text}, after`"><option value="">Not tested</option><option v-for="[k, t] in LOOKS" :key="k" :value="k">{{ t }}</option></select></div><input v-model="tests[c.text]!.note" class="input" maxlength="300" placeholder="Note" :aria-label="`Note about ${c.text}`"></li></ul><div class="flex flex-wrap justify-between gap-2"><UButton type="button" size="sm" color="neutral" variant="outline" @click="all">The rest is good</UButton><span class="flex gap-2"><UButton size="sm" color="neutral" variant="ghost" @click="testing = false">Cancel</UButton><UButton type="submit" size="sm">Save</UButton></span></div></form>
      <ul v-else class="mt-2 divide-y divide-line"><li v-for="c in checks" :key="c.text" class="py-1.5"><div class="flex justify-between gap-2"><span>{{ c.text }}</span><span class="text-right text-quiet"><span :class="c.before === 'BAD' && 'text-bad'">{{ look(c.before) }}</span><template v-if="c.after"> → <span :class="c.after === 'BAD' ? 'text-bad' : c.after === 'GOOD' && 'text-success'">{{ look(c.after).toLowerCase() }}</span></template></span></div><p v-if="c.note" class="text-xs text-quiet">{{ c.note }}</p></li></ul>
    </section>

    <section class="panel space-y-3 p-4 text-sm" aria-label="Messages">
      <div class="flex items-center justify-between gap-2"><h2 class="font-semibold">Messages and steps</h2><UButton v-if="a.unseen && may" size="sm" color="neutral" variant="outline" @click="seen">I read {{ a.unseen === 1 ? 'it' : 'them' }}</UButton></div>
      <form v-if="may && !record.archived" class="space-y-2" @submit.prevent="say"><textarea v-model="words" class="input min-h-16" maxlength="4000" :aria-label="secret ? 'Note for us' : 'Message to the customer'" :placeholder="secret ? 'Only we read this' : `Write to ${a.contact}`" /><div class="flex flex-wrap items-center justify-between gap-2"><label class="flex items-center gap-2"><input v-model="secret" type="checkbox">Only for us</label><UButton type="submit" size="sm" :disabled="!words.trim()">{{ secret ? 'Write it down' : 'Send' }}</UButton></div></form>
      <EventList :events="a.events" />
    </section>

    <section class="panel space-y-3 p-4 text-sm" aria-label="Photos"><h2 class="font-semibold">Photos</h2>
      <ul v-if="a.photos.length" class="grid grid-cols-3 gap-2"><li v-for="p in a.photos" :key="p.id" class="text-xs"><a :href="`/api/files/${p.file}`" target="_blank" rel="noopener"><img :src="`/api/files/${p.file}`" :alt="MOMENTS[p.moment]" class="aspect-square w-full rounded-md border border-line bg-white object-cover"></a><span class="mt-1 block text-quiet">{{ MOMENTS[p.moment] }}</span><button v-if="may && !p.moment.startsWith('SIGNED')" type="button" class="link" @click="toggle(p)">{{ p.open ? 'Hide it' : 'Show it' }}</button></li></ul>
      <div v-if="may && !record.archived" class="flex flex-wrap items-center gap-3"><PhotoButton label="Add photos" @photos="photos" /><select v-model="moment" class="input w-28" aria-label="When"><option value="BEFORE">Before</option><option value="WORK">At work</option><option value="AFTER">After</option></select><label class="flex items-center gap-2"><input v-model="shown" type="checkbox">The customer sees them</label></div>
    </section>

    <RunningBill type="repairs.job" :id="record.id" title="Bill" empty="The price goes on the bill when the repair is ready. A payment ahead can be taken now." />

    <section class="panel space-y-3 p-4 text-sm" aria-label="More"><h2 class="font-semibold">More</h2>
      <p v-if="a.loan">The customer has <RouterLink :to="`/r/repairs.loan/${a.loan.id}`" class="link">{{ a.loan.name }}</RouterLink>{{ a.loan.dueOn ? ` until ${formatDate(a.loan.dueOn)}` : '' }}. <button v-if="a.canDesk" type="button" class="link" @click="looked = ''; damaged = false; open('loan')">Take it back</button></p>
      <UButton v-else-if="a.canDesk && active && can('repairs.loan.create')" size="sm" color="neutral" variant="outline" icon="i-lucide-arrow-left-right" :to="newWith('repairs.loan', { jobId: record.id }, { jobId: String(v.number) })">Lend something</UButton>
      <div v-if="a.page"><p>The customer follows the repair here, answers the price and pays, without a password.</p><p class="mt-2 rounded-md bg-canvas p-2 text-xs break-all"><a :href="a.page" target="_blank" rel="noopener" class="link">{{ a.page }}</a></p><div class="mt-2 flex gap-3"><button type="button" class="link" @click="copy">Copy</button><button v-if="a.canDesk" type="button" class="link" @click="renew">New address</button></div></div>
      <div v-if="a.earlier.length"><h3 class="font-medium">Here before</h3><ul class="mt-1 divide-y divide-line"><li v-for="e in a.earlier" :key="e.id" class="py-2"><RouterLink :to="`/r/repairs.job/${e.id}`" class="link">{{ e.number }}</RouterLink><span class="text-quiet">{{ e.at ? `, ${formatMoment(e.at)}` : '' }}</span><span class="block">{{ e.problem }}</span></li></ul></div>
    </section>

    <ModalDialog v-if="dialog === 'faults'" title="From the price list" @close="dialog = ''"><form class="space-y-4 text-sm" @submit.prevent="send(() => post(`${path}/faults`, { faults: picks, optional: extra }), 'Added')"><USkeleton v-if="!s || !device" class="h-40" /><p v-else-if="!list.length" class="text-quiet">There are no prices for this kind yet.</p><div v-else class="space-y-2"><label v-for="x in list" :key="x.id" class="flex cursor-pointer items-center gap-2 rounded-md border px-3 py-2" :class="picks.includes(x.id) ? 'border-brand bg-brand/10' : 'border-line'"><input v-model="picks" type="checkbox" :value="x.id"><span class="flex-1">{{ x.name }}{{ x.model ? `, ${x.model}` : '' }}</span><span class="tabular-nums">{{ formatMoney(Number(x.price) + Number(x.parts)) }}</span></label></div><label class="flex items-start gap-2"><input v-model="extra" type="checkbox" class="mt-0.5"><span>As an extra the customer may choose</span></label><p v-if="form.problem.value" role="alert" class="text-bad">{{ form.problem.value }}</p><div class="flex items-center justify-between gap-2"><span class="font-medium">{{ picks.length ? formatMoney(priceOf(list, picks)) : '' }}</span><UButton type="submit" :disabled="!picks.length" :loading="form.busy.value">Add</UButton></div></form></ModalDialog>
    <ModalDialog v-if="dialog === 'yes'" title="The customer said yes" @close="dialog = ''"><form class="space-y-4 text-sm" @submit.prevent="send(() => post(`${path}/yes`, { extras: chosen, by }), 'Written down')"><TextField v-model="by" label="Who said it, and how" maxlength="200" /><fieldset v-if="extras.length"><legend class="mb-2 font-medium">Extras they want</legend><label v-for="l in extras" :key="l.id" class="flex items-center gap-2 py-1"><input v-model="chosen" type="checkbox" :value="l.id"><span class="flex-1">{{ l.text }}</span><span class="tabular-nums">{{ formatMoney(Number(l.price) * Number(l.quantity)) }}</span></label></fieldset><p v-if="form.problem.value" role="alert" class="text-bad">{{ form.problem.value }}</p><div class="flex justify-end"><UButton type="submit" :loading="form.busy.value">They agree</UButton></div></form></ModalDialog>
    <ModalDialog v-if="dialog === 'no'" title="The customer said no" @close="dialog = ''"><form class="space-y-4 text-sm" @submit.prevent="send(() => post(`${path}/no`, { why, by }), 'Ready to be collected')"><p>The parts go back to the stock, and the customer hears that it can be collected. The fee from the settings goes on the bill.</p><TextField v-model="by" label="Who said it" maxlength="200" /><TextField v-model="why" label="Why" maxlength="500" /><p v-if="form.problem.value" role="alert" class="text-bad">{{ form.problem.value }}</p><div class="flex justify-end"><UButton type="submit" :loading="form.busy.value">No repair</UButton></div></form></ModalDialog>
    <ModalDialog v-if="dialog === 'ready'" title="How did it end?" @close="dialog = ''"><div class="space-y-4 text-sm"><p>{{ a.contact }} {{ a.email ? 'gets an email' : 'has no email address, so please call' }}. Parts that were not taken yet leave the stock, and the price goes on the bill.</p><p v-if="checks.some((c) => !c.after)" class="rounded-md bg-warning/10 p-3">{{ many(checks.filter((c) => !c.after).length, 'thing') }} not tested yet.</p><p v-if="form.problem.value" role="alert" class="text-bad">{{ form.problem.value }}</p><div class="flex flex-wrap gap-2"><UButton :loading="form.busy.value" @click="send(() => post(`${path}/ready`, { outcome: 'FIXED' }), 'Ready')">It is repaired</UButton><UButton color="neutral" variant="outline" @click="send(() => post(`${path}/ready`, { outcome: 'NOT_FIXED' }), 'Ready')">Could not be repaired</UButton></div></div></ModalDialog>
    <ModalDialog v-if="dialog === 'back'" title="Give it back" @close="dialog = ''"><form class="space-y-4 text-sm" @submit.prevent="giveBack">
      <p v-if="Number(a.left) > 0" class="rounded-md bg-warning/10 p-3">{{ formatMoney(a.left) }} still to pay. Take the payment under Bill first, or let them pay later.</p><p v-if="v.outcome === 'FIXED'">{{ a.warrantyDays ? `${many(a.warrantyDays, 'day')} of warranty begin today.` : 'No warranty.' }}</p>
      <TextField v-model="back.to" label="Given to" maxlength="200" /><label v-if="can('repairs.money.record')" class="flex items-center gap-2"><input v-model="back.invoice" type="checkbox">Make the invoice</label><label v-if="a.service" class="flex items-center gap-2"><input v-model="back.serviced" type="checkbox">This was the service. Plan the next one.</label><label v-if="a.payFirst && Number(a.left) > 0" class="flex items-center gap-2"><input v-model="back.unpaid" type="checkbox">They pay later</label>
      <FormField label="Signature"><SignaturePad v-model="back.signature" /></FormField><p v-if="form.problem.value" role="alert" class="text-bad">{{ form.problem.value }}</p><div class="flex justify-end"><UButton type="submit" :loading="form.busy.value">Given back</UButton></div></form></ModalDialog>
    <ModalDialog v-if="dialog === 'again'" title="It came back" @close="dialog = ''"><form class="space-y-4 text-sm" @submit.prevent="again"><p>This makes a new repair of the same thing. {{ v.warrantyUntil ? `Our warranty runs until ${formatDate(v.warrantyUntil as string)}. While it runs, the customer does not pay.` : 'There is no warranty on it.' }}</p><TextField v-model="problem" label="What is wrong now" maxlength="1000" /><p v-if="form.problem.value" role="alert" class="text-bad">{{ form.problem.value }}</p><div class="flex justify-end"><UButton type="submit" :loading="form.busy.value">Take it in</UButton></div></form></ModalDialog>
    <ModalDialog v-if="dialog === 'loan' && a.loan" :title="`${a.loan.name} comes back`" @close="dialog = ''"><form class="space-y-4 text-sm" @submit.prevent="send(() => post(`/api/repairs/loans/${a!.loan!.id}/back`, { looked, damaged }), 'It is free again')"><TextField v-model="looked" label="How it looks" maxlength="300" /><label class="flex items-center gap-2"><input v-model="damaged" type="checkbox">It is damaged. Nobody gets it until it is repaired.</label><p v-if="form.problem.value" role="alert" class="text-bad">{{ form.problem.value }}</p><div class="flex justify-end"><UButton type="submit" :loading="form.busy.value">It is here</UButton></div></form></ModalDialog>
  </template>
</template>
