<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref, watch } from 'vue'
import { onBeforeRouteLeave, useRoute, useRouter } from 'vue-router'
import { get, post, put, remove } from '../../core/api'
import { currencyDecimals, formatMoney, formatNumber } from '../../core/format'
import FormField from '../../core/ui/FormField.vue'
import PageHeader from '../../core/ui/PageHeader.vue'
import PhotoButton from '../../core/ui/PhotoButton.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { attempt, toast } from '../../core/ui/toast'
import AnswerDialog from './AnswerDialog.vue'
import CheckPhoto from './CheckPhoto.vue'
import Dot from './Dot.vue'
import { ANSWERS, CHECKS, COLOURS, areas, colourOf, found, many, numberOf, type Line, type Sheet } from './kit'

/** The check of one car, made for a phone in the hand. What was typed is saved a moment later. */
interface Row extends Omit<Line, 'value' | 'note' | 'price' | 'faultId'> { value: string; note: string; price: string; faultId: string; changed: boolean; open: boolean }
const route = useRoute()
const router = useRouter()
const client = useQueryClient()
const id = route.params.id as string
const path = `/api/garage/checks/${id}`
const { data: c, error } = useQuery({ queryKey: ['garage', 'check', id], queryFn: () => get<Sheet>(path), refetchOnWindowFocus: false })
const rows = ref<Row[]>([])
const meter = ref('')
const text = ref('')
let more = false
const plain = (n: string | null) => (n === null ? '' : String(Number(n)))
const rowOf = (l: Line): Row => ({ ...l, value: plain(l.value), note: l.note ?? '', price: plain(l.price), faultId: l.faultId ?? '', changed: false, open: false })
// What somebody is typing right now stays; everything else is taken from the server.
watch(c, (d) => { if (!d) return; rows.value = d.lines.map((l) => { const mine = rows.value.find((r) => r.id === l.id); return mine?.changed ? { ...mine, photos: l.photos } : { ...rowOf(l), open: mine?.open ?? false } }); if (!more) { meter.value = d.meter === null ? '' : String(d.meter); text.value = d.text ?? '' } }, { immediate: true })
const editing = computed(() => !!c.value?.canFloor && c.value.state === 'OPEN')
const left = computed(() => rows.value.filter((r) => r.colour === 'NONE').length)
const offered = computed(() => rows.value.filter(found).reduce((sum, r) => sum + (numberOf(r.price) || 0), 0))

const form = useForm()
let timer = 0
let running: Promise<boolean> | null = null
function later() { clearTimeout(timer); timer = window.setTimeout(() => void save(), 900) }
function touch(r: Row) { r.changed = true; later() }
function measured(r: Row) { const colour = colourOf(numberOf(r.value), r.amber, r.red); if (colour) paint(r, colour); touch(r) }
function paint(r: Row, colour: string) { r.colour = colour; if (found(r)) { r.open = true; if (r.faultId && !r.price) chosen(r) } touch(r) }
function chosen(r: Row) { const f = c.value!.faults.find((x) => x.id === r.faultId); if (f) r.price = String(Number(f.price)); touch(r) }
function wrote() { more = true; later() }
/** @return whether everything is on the server now */
async function save(): Promise<boolean> {
  clearTimeout(timer)
  if (running) await running
  const changed = rows.value.filter((r) => r.changed)
  if (!changed.length && !more) return true
  const lines = changed.map((r) => ({ id: r.id, value: numberOf(r.value), colour: r.colour, note: r.note.trim() || null, price: numberOf(r.price), faultId: r.faultId || null }))
  const wrong = changed.find((r) => Number.isNaN(numberOf(r.value)) || Number.isNaN(numberOf(r.price)))
  if (wrong || Number.isNaN(numberOf(meter.value))) { form.problem.value = `${wrong ? wrong.text : 'The meter'}: write a number.`; return false }
  changed.forEach((r) => { r.changed = false })
  const was = more
  more = false
  running = form.submit(async () => { client.setQueryData(['garage', 'check', id], await put<Sheet>(path, { lines, meter: numberOf(meter.value), text: text.value.trim() || null })) })
  const good = await running
  running = null
  if (!good) { changed.forEach((r) => { r.changed = true }); more = was }
  return good
}
onBeforeRouteLeave(async () => (await save()) || window.confirm('Some of it could not be saved. Leave this page?'))
const again = () => Promise.all(['garage', 'record', 'list', 'side'].map((k) => client.invalidateQueries({ queryKey: [k] })))

const busy = ref('')
async function photos(r: Row, files: File[]) {
  busy.value = r.id
  await attempt(async () => { for (const file of files) { const f = new FormData(); f.append('file', file); const { id: made } = await post<{ id: string }>(`/api/files/of/garage.check_up/${id}`, f); await post(`${path}/lines/${r.id}/photos`, { file: made }) } })
  busy.value = ''
  await client.invalidateQueries({ queryKey: ['garage', 'check', id] })
}
async function noPhoto(photo: string) { await attempt(() => remove(`${path}/photos/${photo}`)); await client.invalidateQueries({ queryKey: ['garage', 'check', id] }) }
const extra = ref('')
async function add() { if (!extra.value.trim() || !(await save())) return; if (await attempt(async () => { client.setQueryData(['garage', 'check', id], await post<Sheet>(`${path}/lines`, { area: null, text: extra.value })) })) extra.value = '' }
const tell = ref(true)
async function send() {
  if (!(await save())) return
  await form.submit(async () => { const { told } = await post<{ told: boolean }>(`${path}/send`, { tell: tell.value }); toast(told ? 'Sent to the owner' : 'Finished. The owner got no mail.'); await again() })
}
const answering = ref(false)
const reopen = () => attempt(async () => { await post(`/api/records/garage.check_up/${id}/actions/reopen`); await again() })
const share = () => attempt(() => navigator.clipboard.writeText(c.value!.page!), 'Copied')
</script>

<template>
  <PageHeader :title="c ? c.car : 'Check'" :note="c ? `${c.number}, ${c.contact}` : undefined"><UButton v-if="c" color="neutral" variant="outline" :to="`/r/repairs.job/${c.job}`">{{ c.jobNumber }}</UButton><UButton v-if="c" color="neutral" variant="ghost" :to="`/r/garage.check_up/${id}`">Record</UButton></PageHeader>
  <p v-if="error && !c" role="alert" class="text-bad">{{ error.message }}</p>
  <USkeleton v-else-if="!c" class="h-96 max-w-3xl rounded-xl" aria-label="Loading" />
  <div v-else class="max-w-3xl space-y-5 text-sm">
    <div v-if="c.state !== 'OPEN'" class="panel flex flex-wrap items-center justify-between gap-3 p-4"><p class="font-medium">{{ CHECKS[c.state] }}{{ c.answeredBy ? `: ${c.answeredBy}` : '' }}</p><div class="flex flex-wrap gap-2"><UButton v-if="c.state === 'SENT' && c.canDesk" @click="answering = true">They told us</UButton><UButton v-if="c.page" color="neutral" variant="outline" @click="share">Copy the link for the owner</UButton><UButton v-if="c.state === 'SENT' && c.canFloor" color="neutral" variant="ghost" @click="reopen">Change the check</UButton></div></div>
    <section v-for="a in areas(rows)" :key="a.name" class="panel" :aria-label="a.name"><h2 class="border-b border-line px-4 py-3 text-base font-semibold">{{ a.name }}</h2>
      <ul class="divide-y divide-line"><li v-for="r in a.lines" :key="r.id" class="space-y-3 px-4 py-3" :aria-label="r.text"><div class="flex flex-wrap items-center justify-between gap-3"><p class="min-w-0 flex-1 basis-40 font-medium break-words">{{ r.text }}</p>
        <div v-if="editing" class="flex items-center gap-2"><label v-if="r.unit" class="flex items-center gap-1.5"><input v-model="r.value" class="input h-11 w-20 text-right" inputmode="decimal" :aria-label="`${r.text}, ${r.unit}`" @input="measured(r)"><span class="text-quiet">{{ r.unit }}</span></label>
          <div class="flex gap-1" role="radiogroup" :aria-label="`${r.text}, colour`"><button v-for="k in ['GREEN', 'AMBER', 'RED']" :key="k" type="button" role="radio" :aria-checked="r.colour === k" class="flex h-11 min-w-14 items-center justify-center rounded-md border px-2.5" :class="r.colour === k ? { GREEN: 'border-(--ui-success) bg-success/15 font-medium', AMBER: 'border-(--ui-warning) bg-warning/20 font-medium', RED: 'border-(--ui-error) bg-error/15 font-medium' }[k] : 'border-line text-quiet'" @click="paint(r, r.colour === k ? 'NONE' : k)">{{ COLOURS[k] }}</button></div></div>
        <p v-else class="flex items-center gap-3"><span v-if="r.value" class="tabular-nums">{{ formatNumber(r.value) }} {{ r.unit }}</span><Dot :colour="r.colour" /></p></div>
        <template v-if="editing"><div v-if="r.open || found(r) || r.note || r.photos.length" class="space-y-3"><input v-model="r.note" class="input" maxlength="1000" placeholder="What the owner should know" :aria-label="`${r.text}, note`" @input="touch(r)">
          <div v-if="found(r)" class="grid grid-cols-[1fr_7rem] gap-2"><select v-model="r.faultId" class="input" :aria-label="`${r.text}, work`" @change="chosen(r)"><option value="">Work from the price list</option><option v-for="f in c.faults" :key="f.id" :value="f.id">{{ f.name }}</option></select><input v-model="r.price" class="input text-right" inputmode="decimal" placeholder="Price" :aria-label="`${r.text}, price`" @input="touch(r)"></div>
          <div class="flex flex-wrap items-center gap-2"><CheckPhoto v-for="f in r.photos" :key="f" :check="id" :photo="f" @remove="noPhoto(f)" /><PhotoButton v-if="r.photos.length < 6" label="Photo" @photos="photos(r, $event)" /><span v-if="busy === r.id" role="status" class="text-quiet">Saving the photo…</span></div></div>
          <button v-else type="button" class="link" @click="r.open = true">Note or photo</button></template>
        <template v-else><p v-if="r.note" class="whitespace-pre-line">{{ r.note }}</p><p v-if="found(r)" class="flex justify-between gap-3"><span :class="r.answer === 'YES' ? 'text-success' : 'text-quiet'">{{ r.answer ? ANSWERS[r.answer] : r.price ? 'No answer yet' : 'No price, kept for the next visit' }}</span><span v-if="r.price" class="tabular-nums">{{ formatMoney(r.price) }}</span></p><div v-if="r.photos.length" class="flex flex-wrap gap-2"><CheckPhoto v-for="f in r.photos" :key="f" :check="id" :photo="f" /></div></template></li></ul></section>
    <form v-if="editing" class="panel flex gap-2 p-4" @submit.prevent="add"><input v-model="extra" class="input min-w-0 flex-1" maxlength="200" placeholder="Something else you saw" aria-label="Something else you saw"><UButton type="submit" color="neutral" variant="outline" :disabled="!extra.trim()">Add</UButton></form>
    <section v-if="editing" class="panel space-y-4 p-4" aria-label="Finish"><TextField v-model="meter" :label="`Meter, ${c.distanceUnit.toLowerCase()}`" inputmode="numeric" :error="form.fields.value.meter" @update:model-value="wrote" /><FormField v-slot="x" label="A few words for the owner"><textarea :id="x.id" v-model="text" class="input min-h-20" maxlength="2000" @input="wrote" /></FormField>
      <p>{{ left ? `${many(left, 'line')} not looked at. The owner does not see them.` : 'Everything was looked at.' }}<span v-if="offered"> Offered: <b class="tabular-nums">{{ formatMoney(offered.toFixed(currencyDecimals())) }}</b></span></p><label class="flex items-center gap-2"><input v-model="tell" type="checkbox">Mail the owner a link to it</label>
      <p v-if="form.problem.value" role="alert" class="text-bad">{{ form.problem.value }}</p><UButton size="lg" :loading="form.busy.value" @click="send">Finish the check</UButton></section>
    <p v-if="!editing && c.text" class="panel p-4 whitespace-pre-line">{{ c.text }}</p>
    <AnswerDialog v-if="answering" :check="c" @close="answering = false" @done="answering = false; again(); router.push(`/r/repairs.job/${c.job}`)" />
  </div>
</template>
