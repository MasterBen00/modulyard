<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { get, post, put } from '../../core/api'
import { formatMoment, formatMoney } from '../../core/format'
import LinkInput from '../../core/records/LinkInput.vue'
import type { Rec } from '../../core/records/types'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import PageHeader from '../../core/ui/PageHeader.vue'
import PhotoButton from '../../core/ui/PhotoButton.vue'
import SignaturePad from '../../core/ui/SignaturePad.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { attempt, toast } from '../../core/ui/toast'
import { MOMENTS, OUTCOMES, RESULTS, STATES, open, plain, time, wayTo, type About, type Check, type Line } from './kit'

/** One visit in the hand of whoever is there: the way, the clock, the checklist, parts, photos, the yes of the customer and the end. */
const route = useRoute()
const router = useRouter()
const client = useQueryClient()
const id = route.params.id as string
const path = `/api/fieldservice/visits/${id}`
const { data: r, error } = useQuery({ queryKey: ['record', 'fieldservice.visit', id], queryFn: () => get<{ record: Rec }>(`/api/records/fieldservice.visit/${id}`) })
const { data: a } = useQuery({ queryKey: ['side', 'fieldservice', id], queryFn: () => get<About>(path), refetchInterval: 30_000 })
const v = computed(() => r.value?.record.values ?? {})
const state = computed(() => String(v.value.state ?? ''))
const checks = computed(() => (v.value.checks as unknown as Check[] | null) ?? [])
const lines = computed(() => (v.value.lines as unknown as Line[] | null) ?? [])
const refresh = () => Promise.all(['record', 'list', 'side', 'fieldservice'].map((k) => client.invalidateQueries({ queryKey: [k] })))
const act = (work: () => Promise<unknown>, done?: string) => attempt(async () => { await work(); await refresh() }, done)
const work = computed(() => Math.max(0, (a.value?.clock ?? 0) - Number(v.value.pauseMinutes ?? 0)))

const away = ref('20')
const check = (i: number, result: string | null, note: string | null) => act(() => put(`${path}/checks/${i}`, { result, note }))
const part = reactive({ item: null as string | null, text: '', quantity: '1', price: '', lots: '', other: false })
const form = useForm()
const dialog = ref<'' | 'part' | 'yes' | 'end'>('')
const show = (d: typeof dialog.value) => { form.problem.value = ''; form.fields.value = {}; dialog.value = d }
function addPart() { Object.assign(part, { item: null, text: '', quantity: '1', price: '', lots: '', other: false }); show('part') }
const number = (s: string) => (s.trim() ? s.trim().replace(',', '.') : null)
async function use() { if (await form.submit(() => post(`${path}/used`, { itemId: part.other ? null : part.item, text: part.text, quantity: number(part.quantity), price: part.other ? number(part.price) ?? 0 : null, lots: part.lots.split(',').map((x) => x.trim()).filter(Boolean) }))) { dialog.value = ''; await refresh() } }
const moment = ref('BEFORE')
watch(state, (s) => { if (s === 'WORKING') moment.value = 'AFTER' })
const photos = (files: File[]) => act(async () => { for (const f of files) { const body = new FormData(); body.append('file', f); const file = (await post<{ id: string }>(`/api/files/of/fieldservice.visit/${id}`, body)).id; await post(`${path}/photos`, { file, moment: moment.value, open: true }) } }, 'Saved')
const by = ref('')
const signature = ref<string | null>(null)
function agree() { by.value = a.value?.person || a.value?.contact || ''; signature.value = null; show('yes') }
async function yes() { if (await form.submit(() => post(`${path}/yes`, { by: by.value, signature: signature.value }))) { dialog.value = ''; toast('Agreed'); await refresh() } }
const pause = ref('')
const end = reactive({ outcome: 'FIXED', found: '', advice: '', next: '', signedBy: '', signature: null as string | null, worked: '' })
function finish() { Object.assign(end, { outcome: state.value === 'WORKING' ? 'FIXED' : 'NOBODY', found: String(v.value.found ?? ''), advice: String(v.value.advice ?? ''), next: '', signedBy: a.value?.person || a.value?.contact || '', signature: null, worked: String(work.value) }); show('end') }
async function finished() {
  const nobody = end.outcome === 'NOBODY'
  if (!(await form.submit(() => post(`${path}/finish`, { ...end, signedBy: end.signature ? end.signedBy : null, worked: nobody ? null : /^\d{1,4}$/.test(end.worked.trim()) ? Number(end.worked) : -1 })))) return
  toast(end.outcome === 'AGAIN' || nobody ? 'Done. A new visit waits to be planned.' : 'Done')
  await refresh()
  await router.push('/fieldservice/day')
}
const left = computed(() => open(checks.value))
</script>

<template>
  <PageHeader :title="a ? a.site : 'Visit'" :note="v.number ? `${v.number}, ${STATES[state]?.toLowerCase()}` : undefined"><UButton color="neutral" variant="ghost" :to="`/r/fieldservice.visit/${id}`">Everything about it</UButton></PageHeader>
  <p v-if="error" role="alert" class="text-bad">{{ error.message }}</p>
  <USkeleton v-else-if="!a || !r" class="h-96 max-w-2xl rounded-xl" aria-label="Loading" />
  <div v-else class="max-w-2xl space-y-4 pb-24 text-sm">
    <section class="panel space-y-3 p-4" aria-label="Where and what"><p class="text-base font-semibold">{{ a.kind }}</p><p v-if="v.startsAt">{{ formatMoment(v.startsAt as string) }}, {{ time(Number(v.minutes)) }}</p><p v-if="v.problem" class="whitespace-pre-line">{{ v.problem }}</p><p v-if="a.address">{{ a.address }}</p><p v-if="a.access" class="flex items-start gap-1.5 rounded-md bg-canvas p-3 whitespace-pre-line"><UIcon name="i-lucide-key-round" class="mt-0.5 size-4 shrink-0 text-quiet" />{{ a.access }}</p><p v-if="a.equipment">{{ a.equipment }}<span class="block text-quiet">{{ [a.equipmentSpot, a.equipmentSerial].filter(Boolean).join(', ') }}</span></p>
      <div class="grid grid-cols-2 gap-2"><UButton v-if="wayTo(a)" color="neutral" variant="outline" icon="i-lucide-navigation" class="min-h-11 justify-center" :to="wayTo(a)!" target="_blank">The way</UButton><UButton v-if="a.phone" color="neutral" variant="outline" icon="i-lucide-phone" class="min-h-11 justify-center" :to="`tel:${a.phone.replace(/[^+\d]/g, '')}`" external>Call {{ a.person || '' }}</UButton></div>
    </section>

    <section v-if="a.canWork && ['PLANNED', 'ON_WAY'].includes(state)" class="panel space-y-3 p-4" aria-label="Begin">
      <form v-if="state === 'PLANNED'" class="flex items-end gap-2" @submit.prevent="act(() => post(`${path}/way`, { minutes: /^\d+$/.test(away) ? Number(away) : null }), 'The customer knows that you are coming')"><TextField v-model="away" class="w-32" label="Minutes to drive" inputmode="numeric" /><UButton type="submit" class="min-h-11 flex-1 justify-center" color="neutral" variant="outline" icon="i-lucide-van">I am on my way</UButton></form>
      <UButton class="min-h-12 w-full justify-center" size="lg" icon="i-lucide-play" @click="act(() => post(`${path}/arrive`), 'The clock runs')">I am there</UButton><button type="button" class="link" @click="finish">Nobody opens the door</button>
    </section>
    <section v-else-if="state === 'WORKING'" class="panel flex flex-wrap items-end justify-between gap-3 p-4" aria-label="Clock"><p><span class="flex items-center gap-1.5 text-base font-semibold"><UIcon name="i-lucide-timer" class="size-5 text-success" />{{ time(work) }}</span><span class="text-quiet">since {{ formatMoment(v.arrivedAt as string) }}{{ Number(v.pauseMinutes) ? `, without ${time(Number(v.pauseMinutes))} of pause` : '' }}</span></p><form v-if="a.canWork" class="flex items-end gap-2" @submit.prevent="act(() => post(`${path}/pause`, { minutes: Number(pause) || 0 }), 'Saved')"><TextField v-model="pause" class="w-28" label="Pause, minutes" inputmode="numeric" /><UButton type="submit" color="neutral" variant="outline">Save</UButton></form></section>
    <p v-else-if="state === 'DONE'" class="panel flex items-center gap-2 p-4"><UIcon name="i-lucide-circle-check" class="size-5 text-success" />This visit is done.</p>

    <section v-if="checks.length" class="panel p-4" aria-label="Checklist"><h2 class="text-base font-semibold">Checklist</h2><p v-if="left.length && state === 'WORKING'" class="text-quiet">{{ left.length }} still to answer</p>
      <ul class="mt-2 divide-y divide-line"><li v-for="(c, i) in checks" :key="i" class="space-y-2 py-3"><p>{{ c.text }}<span v-if="c.must" class="text-bad" title="Must be answered" aria-label="must be answered"> *</span></p>
        <div class="grid grid-cols-3 gap-2" role="radiogroup" :aria-label="c.text"><button v-for="[k, t] in RESULTS" :key="k" type="button" role="radio" :aria-checked="c.result === k" :disabled="state !== 'WORKING' || !a.canWork" class="min-h-11 rounded-md border px-2 disabled:opacity-70" :class="c.result === k ? (k === 'BAD' ? 'border-(--ui-error) bg-error/10 font-medium' : k === 'GOOD' ? 'border-(--ui-success) bg-success/10 font-medium' : 'border-brand bg-brand/10 font-medium') : 'border-line'" @click="check(i, c.result === k ? null : k, c.note)">{{ t }}</button></div>
        <input v-if="state === 'WORKING' && a.canWork" class="input" maxlength="300" :value="c.note ?? ''" placeholder="Note" :aria-label="`Note about ${c.text}`" @change="check(i, c.result, ($event.target as HTMLInputElement).value)"><p v-else-if="c.note" class="text-quiet">{{ c.note }}</p></li></ul>
    </section>

    <section class="panel space-y-3 p-4" aria-label="Work and parts"><div class="flex items-center justify-between gap-2"><h2 class="text-base font-semibold">Work and parts</h2><UButton v-if="state === 'WORKING' && a.canWork" color="neutral" variant="outline" icon="i-lucide-plus" @click="addPart">Used something</UButton></div>
      <ul class="divide-y divide-line"><li v-for="(l, i) in lines" :key="l.id" class="flex items-center justify-between gap-3 py-2"><span>{{ Number(l.quantity) !== 1 ? `${plain(l.quantity)} x ` : '' }}{{ l.text }}</span><span class="flex items-center gap-2 tabular-nums">{{ l.free ? 'Free' : formatMoney(Number(l.quantity) * Number(l.price)) }}<UButton v-if="state === 'WORKING' && a.canWork && (l.kind !== 'WORK' || a.canPlan)" color="neutral" variant="ghost" icon="i-lucide-x" :aria-label="`Remove ${l.text}`" @click="act(() => post(`${path}/used/${i}/remove`))" /></span></li></ul>
      <p class="flex justify-between gap-3 border-t border-line pt-3 font-semibold"><span>The customer pays</span><span>{{ formatMoney(v.total as string) }}</span></p><p v-if="a.hourPrice && state !== 'DONE'" class="text-quiet">And {{ formatMoney(a.hourPrice) }} for each hour of work.</p>
      <div v-if="a.needsYes && ['PLANNED', 'ON_WAY', 'WORKING'].includes(state) && a.canWork" class="rounded-md bg-warning/10 p-3"><p>The customer has not agreed to this price yet.</p><UButton class="mt-2 min-h-11" icon="i-lucide-pen-line" @click="agree">The customer agrees</UButton></div>
    </section>

    <section class="panel space-y-3 p-4" aria-label="Photos"><h2 class="text-base font-semibold">Photos</h2><ul v-if="a.photos.length" class="grid grid-cols-3 gap-2"><li v-for="p in a.photos" :key="p.id" class="text-xs"><img :src="`/api/files/${p.file}`" :alt="MOMENTS[p.moment]" class="aspect-square w-full rounded-md border border-line bg-white object-cover"><span class="text-quiet">{{ MOMENTS[p.moment] }}</span></li></ul><div v-if="a.canWork" class="flex flex-wrap items-center gap-3"><PhotoButton label="Take a photo" @photos="photos" /><select v-model="moment" class="input min-h-11 w-28" aria-label="When"><option value="BEFORE">Before</option><option value="WORK">At work</option><option value="AFTER">After</option></select></div></section>
    <section v-if="a.earlier.length" class="panel p-4" aria-label="Here before"><h2 class="text-base font-semibold">Here before</h2><ul class="mt-1 divide-y divide-line"><li v-for="e in a.earlier.filter((x) => x.state === 'DONE').slice(0, 5)" :key="e.id" class="py-2"><RouterLink :to="`/r/fieldservice.visit/${e.id}`" class="link">{{ e.kind }}</RouterLink><span class="text-quiet">{{ e.at ? `, ${formatMoment(e.at)}` : '' }}{{ e.worker ? `, ${e.worker}` : '' }}</span><span v-if="e.found" class="block">{{ e.found }}</span></li></ul></section>
    <UButton v-if="state === 'WORKING' && a.canWork" class="min-h-12 w-full justify-center" size="lg" icon="i-lucide-check" @click="finish">Finish the visit</UButton>
  </div>

  <ModalDialog v-if="dialog === 'part'" title="What did you use?" @close="dialog = ''"><form class="space-y-4 text-sm" novalidate @submit.prevent="use">
    <label class="flex items-center gap-2"><input v-model="part.other" type="checkbox">It is not in the catalogue</label>
    <FormField v-if="!part.other" v-slot="x" label="Part" :error="form.fields.value.text"><LinkInput :id="x.id" v-model="part.item" link-to="catalogue.item" /></FormField>
    <TextField v-else v-model="part.text" label="What it is" maxlength="300" :error="form.fields.value.text" />
    <div class="grid grid-cols-2 gap-3"><TextField v-model="part.quantity" label="How many" inputmode="decimal" :error="form.fields.value.quantity" /><TextField v-if="part.other" v-model="part.price" label="Price each, with tax" inputmode="decimal" :error="form.fields.value.price" /><TextField v-else v-model="part.lots" label="Serial or batch numbers" maxlength="500" /></div>
    <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-bad">{{ form.problem.value }}</p><div class="flex justify-end"><UButton type="submit" class="min-h-11" :loading="form.busy.value">Add it</UButton></div></form></ModalDialog>
  <ModalDialog v-if="dialog === 'yes'" title="The customer agrees" @close="dialog = ''"><form class="space-y-4 text-sm" novalidate @submit.prevent="yes"><p>I agree to {{ formatMoney(v.total as string) }}{{ a?.hourPrice ? `, and ${formatMoney(a.hourPrice)} for each hour of work` : '' }}.</p><TextField v-model="by" label="Name" maxlength="200" :error="form.fields.value.by" /><FormField label="Signature"><SignaturePad v-model="signature" /></FormField><p v-if="form.problem.value && !form.fields.value.by" role="alert" class="text-bad">{{ form.problem.value }}</p><div class="flex justify-end"><UButton type="submit" class="min-h-11" :loading="form.busy.value">I agree</UButton></div></form></ModalDialog>
  <ModalDialog v-if="dialog === 'end'" title="How did it end?" @close="dialog = ''"><form class="space-y-4 text-sm" novalidate @submit.prevent="finished">
    <div class="grid grid-cols-1 gap-2 sm:grid-cols-2" role="radiogroup" aria-label="How it ended"><label v-for="[k, t] in OUTCOMES.filter(([x]) => state === 'WORKING' || x === 'NOBODY')" :key="k" class="flex min-h-11 cursor-pointer items-center gap-2 rounded-md border px-3" :class="end.outcome === k ? 'border-brand bg-brand/10 font-medium' : 'border-line'"><input v-model="end.outcome" type="radio" :value="k">{{ t }}</label></div>
    <p v-if="end.outcome === 'NOBODY'">The customer gets an email, and a new visit waits to be planned.</p>
    <template v-else>
      <p v-if="left.length && end.outcome === 'FIXED'" class="rounded-md bg-warning/10 p-3">Answer this first: {{ left.join(', ') }}.</p>
      <FormField v-slot="x" label="What you found and did. The customer reads it" :error="form.fields.value.found"><textarea :id="x.id" v-model="end.found" class="input min-h-24" maxlength="4000" /></FormField>
      <FormField v-if="end.outcome === 'AGAIN'" v-slot="x" label="What is still to do" :error="form.fields.value.next"><textarea :id="x.id" v-model="end.next" class="input min-h-16" maxlength="4000" /></FormField>
      <FormField v-slot="x" label="Advice for the customer"><textarea :id="x.id" v-model="end.advice" class="input min-h-16" maxlength="4000" /></FormField>
      <TextField v-model="end.worked" class="w-40" label="Minutes of work" inputmode="numeric" :error="form.fields.value.worked" />
      <FormField :label="a?.mustSign && end.outcome === 'FIXED' ? 'Signature of the customer' : 'Signature of the customer, if you like'" :error="form.fields.value.signature"><SignaturePad v-model="end.signature" /></FormField><TextField v-if="end.signature" v-model="end.signedBy" label="Signed by" maxlength="200" />
    </template>
    <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-bad">{{ form.problem.value }}</p><div class="flex justify-end"><UButton type="submit" class="min-h-11" :loading="form.busy.value">Finish</UButton></div></form></ModalDialog>
</template>
