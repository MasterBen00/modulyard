<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, reactive, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { get, post } from '../../core/api'
import { formatDate, formatMoney, fromWallClock, today } from '../../core/format'
import FormField from '../../core/ui/FormField.vue'
import PageHeader from '../../core/ui/PageHeader.vue'
import PhotoButton from '../../core/ui/PhotoButton.vue'
import SignaturePad from '../../core/ui/SignaturePad.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { attempt } from '../../core/ui/toast'
import { LOOKS, fitting, many, priceOf, type Start } from './kit'

/** The counter: who brings it, what it is, what is wrong, how it looks, and a signature. */
interface Owned { id: string; name: string; kind: string; serial: string | null; plate: string | null; warrantyUntil: string | null; job: string | null; jobNumber: string | null }
interface Found { contact: string; name: string; phone: string | null; email: string | null; devices: Owned[] }
const client = useQueryClient()
const router = useRouter()
const { data: s, error } = useQuery({ queryKey: ['repairs', 'start'], queryFn: () => get<Start>('/api/repairs/start') })
const search = ref('')
const { data: found } = useQuery({ queryKey: computed(() => ['repairs', 'find', search.value.trim()]), queryFn: () => get<Found[]>(`/api/repairs/find?q=${encodeURIComponent(search.value.trim())}`), enabled: computed(() => search.value.trim().length > 1), placeholderData: (x) => x })
const person = ref<Found | null>(null)
const fresh = ref(false)
const owned = ref<Owned | null>(null)
const f = reactive({
  name: '', email: '', phone: '', kindId: '', brand: '', model: '', serial: '', plate: '', colour: '', boughtOn: '', problem: '', faults: [] as string[], things: [] as string[], more: '', code: '', meter: '', most: '', shelf: '', promised: '', priority: 'NORMAL', how: 'COUNTER', technicianId: '', warranty: 'NONE',
})
const looks = reactive<Record<string, { before: string; note: string }>>({})
const signature = ref<string | null>(null)
const photos = ref<{ file: File; url: string }[]>([])
const kind = computed(() => s.value?.kinds.find((k) => k.id === (owned.value?.kind ?? f.kindId)))
const faults = computed(() => fitting(s.value?.faults ?? [], kind.value?.id ?? '', owned.value?.name ?? f.model))
const total = computed(() => priceOf(faults.value, f.faults))
watch(kind, (k) => {
  f.faults = []; f.things = []
  for (const key of Object.keys(looks)) delete looks[key]
  for (const c of k?.checks ?? []) looks[c] = { before: '', note: '' }
  if (k?.days && !f.promised) { const d = new Date(`${today()}T12:00:00Z`); d.setUTCDate(d.getUTCDate() + k.days); f.promised = `${d.toISOString().slice(0, 10)}T17:00` }
})
const underWarranty = computed(() => !!owned.value?.warrantyUntil && owned.value.warrantyUntil >= today())
function take(p: Found, d: Owned | null) { person.value = p; owned.value = d; fresh.value = false; f.warranty = d?.warrantyUntil && d.warrantyUntil >= today() ? 'OURS' : 'NONE' }
function add() { person.value = null; owned.value = null; fresh.value = true; const q = search.value.trim(); if (q.includes('@')) f.email = q; else if (/^[+\d\s()-]{6,}$/.test(q)) f.phone = q; else f.name = q }
function again() { person.value = null; owned.value = null; fresh.value = false; search.value = '' }
function photo(files: File[]) { photos.value.push(...files.map((file) => ({ file, url: URL.createObjectURL(file) }))) }
const form = useForm()
const e = computed(() => form.fields.value)
const nothing = (t: string) => t.trim() || null
async function save() {
  let id = ''
  const things = [...f.things, ...f.more.split(',').map((t) => t.trim()).filter(Boolean)]
  if (!(await form.submit(async () => {
    id = (await post<{ id: string }>('/api/repairs/jobs', {
      contactId: person.value?.contact ?? null, name: f.name, email: nothing(f.email), phone: nothing(f.phone), deviceId: owned.value?.id ?? null, device: owned.value ? null : { kindId: f.kindId || null, brand: f.brand, model: f.model, serial: f.serial, plate: f.plate, colour: f.colour, year: null, boughtOn: f.boughtOn || null },
      problem: f.problem, faults: f.faults, things, code: nothing(f.code), meter: /^\d+$/.test(f.meter.trim()) ? Number(f.meter) : null, most: nothing(f.most.replace(',', '.')), shelf: nothing(f.shelf), promisedAt: f.promised ? fromWallClock(f.promised) : null, priority: f.priority, how: f.how, technicianId: f.technicianId || null, warranty: f.warranty,
      checks: Object.entries(looks).map(([text, l]) => ({ text, before: l.before || null, note: nothing(l.note) })), signature: signature.value,
    })).id
  }))) return
  // The repair is saved. A photo that fails can be added again on its page.
  for (const p of photos.value) await attempt(async () => {
    const body = new FormData()
    body.append('file', p.file)
    const file = (await post<{ id: string }>(`/api/files/of/repairs.job/${id}`, body)).id
    await post(`/api/repairs/jobs/${id}/photos`, { file, moment: 'BEFORE', open: true })
  })
  await Promise.all(['repairs', 'list'].map((k) => client.invalidateQueries({ queryKey: [k] })))
  await router.push(`/repairs/label/${id}`)
}
</script>

<template>
  <PageHeader title="Take something in" />
  <p v-if="error" role="alert" class="text-bad">{{ error.message }}</p>
  <USkeleton v-else-if="!s" class="h-96 max-w-3xl rounded-xl" aria-label="Loading" />
  <p v-else-if="!s.kinds.length" class="panel max-w-3xl p-6 text-sm">There are no kinds of things yet, such as phones or bicycles. <RouterLink to="/repairs/settings" class="link">Begin with the usual ones in the settings</RouterLink>.</p>
  <form v-else class="max-w-3xl space-y-5 text-sm" novalidate @submit.prevent="save">
    <section class="panel space-y-4 p-5" aria-label="Who brings it"><h2 class="text-base font-semibold">Who brings it?</h2>
      <template v-if="!person && !fresh">
        <input v-model="search" type="search" class="input" placeholder="Name, phone, email, serial number or number plate" aria-label="Look for a customer" autocomplete="off" autofocus>
        <ul v-if="search.trim().length > 1 && found" class="divide-y divide-line"><li v-for="p in found" :key="p.contact" class="py-3"><p class="font-medium">{{ p.name }}<span class="ml-2 text-xs font-normal text-quiet">{{ [p.phone, p.email].filter(Boolean).join(', ') }}</span></p>
          <div class="mt-2 flex flex-wrap gap-2"><template v-for="d in p.devices" :key="d.id"><UButton v-if="d.job" size="sm" color="neutral" variant="outline" icon="i-lucide-clipboard-list" :to="`/r/repairs.job/${d.job}`">{{ d.name }} is here, {{ d.jobNumber }}</UButton><UButton v-else size="sm" color="neutral" variant="outline" @click="take(p, d)">{{ d.name }}{{ d.plate ? `, ${d.plate}` : '' }}</UButton></template><UButton size="sm" icon="i-lucide-plus" @click="take(p, null)">Something else</UButton></div></li>
          <li v-if="!found.length" class="py-3 text-quiet">Nobody has this name or number.</li></ul>
        <UButton color="neutral" variant="outline" icon="i-lucide-user-plus" @click="add">New customer</UButton>
      </template>
      <div v-else-if="person" class="flex items-start justify-between gap-3"><p><span class="font-medium">{{ person.name }}</span><span class="block text-quiet">{{ [person.phone, person.email].filter(Boolean).join(', ') }}</span></p><UButton size="sm" color="neutral" variant="ghost" @click="again">Somebody else</UButton></div>
      <div v-else class="grid grid-cols-1 gap-4 sm:grid-cols-3"><TextField v-model="f.name" label="Name" required maxlength="200" :error="e.name" /><TextField v-model="f.phone" label="Phone" type="tel" maxlength="50" :error="e.phone" /><TextField v-model="f.email" label="Email" type="email" maxlength="200" help="For the price and the news." :error="e.email" /></div>
      <p v-if="e.contactId" role="alert" class="text-bad">{{ e.contactId }}</p>
    </section>

    <template v-if="person || fresh">
      <section class="panel space-y-4 p-5" aria-label="What is it"><h2 class="text-base font-semibold">What is it?</h2>
        <div v-if="owned"><p><span class="font-medium">{{ owned.name }}</span><span class="block text-quiet">{{ [kind?.name, owned.serial, owned.plate].filter(Boolean).join(', ') }}</span></p><p v-if="underWarranty" class="mt-2 rounded-md bg-warning/10 p-3">Our work on it has a warranty until {{ formatDate(owned.warrantyUntil) }}. Is it the same fault again?</p></div>
        <template v-else>
          <div class="flex flex-wrap gap-2" role="radiogroup" aria-label="Kind"><label v-for="k in s.kinds" :key="k.id" class="cursor-pointer rounded-md border px-3 py-2" :class="f.kindId === k.id ? 'border-brand bg-brand/10 font-medium' : 'border-line'"><input v-model="f.kindId" type="radio" :value="k.id" class="sr-only">{{ k.name }}</label></div>
          <p v-if="e.kindId" role="alert" class="text-bad">{{ e.kindId }}</p>
          <div v-if="kind" class="grid grid-cols-1 gap-4 sm:grid-cols-3"><TextField v-model="f.brand" label="Brand" maxlength="100" /><TextField v-model="f.model" label="Model" maxlength="100" /><TextField v-model="f.colour" label="Colour" maxlength="100" /><TextField v-model="f.serial" :label="kind.numberName || 'Serial number'" maxlength="100" :error="e.serial" /><TextField v-if="kind.plate" v-model="f.plate" label="Number plate" maxlength="30" :error="e.plate" /><TextField v-model="f.boughtOn" label="Bought on" type="date" :max="today()" :error="e.boughtOn" /></div>
        </template>
        <p v-if="e.deviceId" role="alert" class="text-bad">{{ e.deviceId }}</p>
      </section>

      <template v-if="kind">
        <section class="panel space-y-4 p-5" aria-label="What is wrong"><h2 class="text-base font-semibold">What is wrong?</h2>
          <FormField v-slot="x" label="In the words of the customer" required :error="e.problem"><textarea :id="x.id" v-model="f.problem" class="input min-h-20" maxlength="4000" /></FormField>
          <fieldset v-if="faults.length"><legend class="mb-2 font-medium">Repairs with a price</legend><div class="grid grid-cols-1 gap-2 sm:grid-cols-2"><label v-for="x in faults" :key="x.id" class="flex cursor-pointer items-center gap-2 rounded-md border px-3 py-2" :class="f.faults.includes(x.id) ? 'border-brand bg-brand/10' : 'border-line'"><input v-model="f.faults" type="checkbox" :value="x.id"><span class="min-w-0 flex-1">{{ x.name }}</span><span class="tabular-nums">{{ Number(x.price) + Number(x.parts) ? formatMoney(Number(x.price) + Number(x.parts)) : 'Open' }}</span></label></div><p v-if="total" class="mt-2 text-right font-medium">Together {{ formatMoney(total) }}</p></fieldset>
          <div class="grid grid-cols-1 gap-4 sm:grid-cols-2"><FormField v-slot="x" label="Who pays"><select :id="x.id" v-model="f.warranty" class="input"><option value="NONE">The customer</option><option value="OURS">Our warranty</option><option value="MAKER">Warranty of the maker</option></select></FormField><TextField v-model="f.most" label="We may go up to this price without asking" inputmode="decimal" :error="e.most" /></div>
        </section>

        <section class="panel space-y-4 p-5" aria-label="How it looks"><h2 class="text-base font-semibold">How does it look, and what comes with it?</h2>
          <fieldset v-if="kind.things.length"><legend class="mb-2 font-medium">It came with</legend><div class="flex flex-wrap gap-2"><label v-for="t in kind.things" :key="t" class="cursor-pointer rounded-md border px-3 py-1.5" :class="f.things.includes(t) ? 'border-brand bg-brand/10' : 'border-line'"><input v-model="f.things" type="checkbox" :value="t" class="sr-only">{{ t }}</label></div></fieldset>
          <TextField v-model="f.more" label="Other things, with commas between them" maxlength="300" />
          <div v-if="kind.checks.length"><h3 class="mb-2 font-medium">Look at it together</h3><ul class="divide-y divide-line"><li v-for="c in kind.checks" :key="c" class="flex flex-wrap items-center gap-2 py-2"><span class="min-w-0 flex-1 basis-40">{{ c }}</span><select v-model="looks[c]!.before" class="input w-36" :aria-label="c"><option value="">Not looked at</option><option v-for="[k, t] in LOOKS" :key="k" :value="k">{{ t }}</option></select><input v-model="looks[c]!.note" class="input w-full sm:w-52" maxlength="300" placeholder="Such as: scratch at the top" :aria-label="`Note about ${c}`"></li></ul></div>
          <div class="grid grid-cols-1 gap-4 sm:grid-cols-2"><TextField v-if="kind.asksCode" v-model="f.code" label="Code to open it" maxlength="100" autocomplete="off" help="Only the shop sees it. It is erased when the thing is given back." :error="e.code" /><TextField v-if="kind.meter !== 'NONE'" v-model="f.meter" :label="kind.meter === 'HOURS' ? 'Hours' : s.distanceUnit === 'MI' ? 'Miles' : 'Kilometres'" inputmode="numeric" :error="e.meter" /></div>
          <div><PhotoButton label="Take photos" @photos="photo" /><ul v-if="photos.length" class="mt-3 flex flex-wrap gap-2"><li v-for="(p, i) in photos" :key="p.url" class="relative"><img :src="p.url" alt="" class="size-20 rounded-md object-cover"><button type="button" class="absolute -top-2 -right-2 grid size-6 place-items-center rounded-full bg-panel shadow" :aria-label="`Remove photo ${i + 1}`" @click="photos.splice(i, 1)"><UIcon name="i-lucide-x" class="size-4" /></button></li></ul></div>
        </section>

        <section class="panel space-y-4 p-5" aria-label="Plan"><h2 class="text-base font-semibold">Plan</h2>
          <div class="grid grid-cols-1 gap-4 sm:grid-cols-2"><TextField v-model="f.promised" label="Promised for" type="datetime-local" :help="kind.days ? `Lately these repairs took ${many(kind.days, 'day')}.` : undefined" :error="e.promisedAt" /><TextField v-model="f.shelf" label="Shelf or place" maxlength="60" /><FormField v-slot="x" label="Who repairs it"><select :id="x.id" v-model="f.technicianId" class="input"><option value="">Nobody yet</option><option v-for="p in s.people" :key="p.id" :value="p.id">{{ p.name }}</option></select></FormField><FormField v-slot="x" label="How urgent"><select :id="x.id" v-model="f.priority" class="input"><option value="NORMAL">Normal</option><option value="SOON">Soon</option><option value="NOW">Now</option></select></FormField></div>
        </section>

        <section class="panel space-y-4 p-5" aria-label="Signature"><h2 class="text-base font-semibold">Signature</h2><p v-if="s.terms" class="max-h-40 overflow-y-auto rounded-md bg-canvas p-3 whitespace-pre-line">{{ s.terms }}</p><p class="text-quiet">The customer agrees with what is written here. You can also leave it empty.</p><SignaturePad v-model="signature" /><p v-if="e.signature" role="alert" class="text-bad">{{ e.signature }}</p></section>
        <p v-if="form.problem.value" role="alert" class="text-bad">{{ form.problem.value }}</p>
        <div class="flex flex-wrap items-center gap-3"><UButton type="submit" size="lg" :loading="form.busy.value">Take it in</UButton><span class="text-quiet">Then you print a label for it.</span></div>
      </template>
    </template>
  </form>
</template>
