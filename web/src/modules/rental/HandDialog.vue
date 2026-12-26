<script setup lang="ts">
import { computed, reactive, ref } from 'vue'
import { get, post } from '../../core/api'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import PhotoButton from '../../core/ui/PhotoButton.vue'
import ScanBox from '../../core/ui/ScanBox.vue'
import SignaturePad from '../../core/ui/SignaturePad.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { shrink } from '../../core/ui/pictures'
import { attempt, toast } from '../../core/ui/toast'
import { orNull, reading, useRefresh, type View } from './kit'
import ComparePhotos from './ComparePhotos.vue'
import MeterFields from './MeterFields.vue'

/** Handing over, or taking back all or some of it. The same form on a tablet at the counter and on a phone in the yard. */
const props = defineProps<{ id: string; view: View; back?: boolean }>()
const emit = defineEmits<{ close: [] }>()
const refresh = useRefresh()
const form = useForm()
// Made once, so a second try after a lost connection does not count twice.
const key = crypto.randomUUID()
const lines = reactive(props.view.lines.filter((l) => !l.kit && !l.back).map((l) => ({ ...l, comes: true, scanned: false, damaged: '0', missing: '0', note: '', shown: { meter: '', fuel: '' } })))
const coming = computed(() => lines.filter((l) => l.comes))
const checks = reactive((props.back ? props.view.checksBack : props.view.checksOut).map((c) => ({ ...c, good: null as boolean | null, note: '' })))
const asked = computed(() => checks.filter((c) => coming.value.some((l) => l.text === c.about)))
const earlier = computed(() => props.back && props.view.handovers.some((h) => h.kind === 'OUT' && h.pictures.some((p) => p.kind === 'PHOTO')))
const photos = ref<{ content: string; hire: string }[]>([])
const signature = ref<string | null>(null)
const person = ref(props.view.signer ?? '')
const note = ref('')
const branch = ref(props.view.endsIn ?? '')
const preparing = ref(false)
const whole = (text: string) => (/^\d{1,6}$/.test(text.trim()) ? Number(text) : -1)
const wrong = (l: (typeof lines)[number]) => whole(l.damaged) !== 0 || whole(l.missing) !== 0
const only = (l: (typeof lines)[number], kind: '' | 'damaged' | 'missing') => { l.damaged = kind === 'damaged' ? '1' : '0'; l.missing = kind === 'missing' ? '1' : '0' }
/** Scanning one after the other ticks the things off. A return then takes only what was scanned. */
const scanning = ref(false)
const said = ref<{ text: string; bad: boolean } | null>(null)
const units = computed(() => lines.filter((l) => l.unit))
const scanned = computed(() => units.value.filter((l) => l.scanned).length)
const forgotten = computed(() => (scanned.value ? units.value.filter((l) => !l.scanned) : []))
const offered = ref<{ line: string; unit: string; text: string } | null>(null)
function tick(l: (typeof lines)[number]) {
  if (props.back && !scanned.value) for (const other of units.value) other.comes = false
  l.scanned = true
  l.comes = true
  said.value = { text: `${l.text}: ${scanned.value} of ${units.value.length}`, bad: false }
}
async function scan(code: string) {
  offered.value = null
  try {
    const found = await get<{ unit: string; item: string; text: string; state: string }>(`/api/rental/scan?code=${encodeURIComponent(code)}`)
    const line = lines.find((l) => l.unit === found.unit)
    if (line?.scanned) said.value = { text: `${line.text} was scanned already.`, bad: false }
    else if (line) tick(line)
    else {
      const instead = props.back ? undefined : lines.find((l) => l.item === found.item && l.unit && !l.scanned)
      said.value = { text: `${found.text} is not on this rental.`, bad: true }
      if (instead) offered.value = { line: instead.id, unit: found.unit, text: found.text }
    }
  } catch (e) {
    said.value = { text: (e as Error).message, bad: true }
  }
}
/** Somebody took another one of the same kind from the shelf. */
async function take() {
  const o = offered.value!
  const line = lines.find((l) => l.id === o.line)!
  if (!(await attempt(() => post(`/api/rental/contracts/${props.id}/swap`, { key: crypto.randomUUID(), hire: o.line, unit: o.unit, reason: 'Another one was scanned at the handover' })))) return
  line.unit = o.unit
  line.text = o.text
  offered.value = null
  tick(line)
  await refresh()
}
async function add(files: File[]) {
  preparing.value = true
  await attempt(async () => { for (const f of files.slice(0, 30 - photos.value.length)) photos.value.push({ content: await shrink(f), hire: '' }) })
  preparing.value = false
}
async function save() {
  if (!(await form.submit(() => post(`/api/rental/contracts/${props.id}/${props.back ? 'back' : 'out'}`, {
    key, person: orNull(person.value), note: orNull(note.value), signature: signature.value, photos: photos.value.map((p) => ({ content: p.content, hire: p.hire || null })),
    checks: asked.value.map((c) => ({ about: c.about, text: c.text, good: c.good, note: orNull(c.note) })),
    readings: coming.value.filter((l) => l.meter).map((l) => reading(l.id, l.shown)),
    pieces: props.back ? coming.value.map((l) => ({ hire: l.id, damaged: whole(l.damaged), missing: whole(l.missing), note: orNull(l.note) })) : null, branch: props.back && props.view.branches.length > 1 ? branch.value || null : null,
  })))) return
  toast(props.back ? 'Taken back' : 'Handed over')
  await refresh()
  emit('close')
}
</script>

<template>
  <ModalDialog :title="back ? 'Take back' : 'Hand over'" wide @close="emit('close')">
    <form class="space-y-6" novalidate @submit.prevent="save">
      <section :aria-label="back ? 'What comes back' : 'What goes out'">
        <div class="flex items-center justify-between gap-3"><h3 class="text-sm font-semibold">{{ back ? 'What comes back' : 'What goes out' }}</h3><UButton v-if="units.length && !scanning" size="sm" color="neutral" variant="outline" icon="i-lucide-scan-barcode" @click="scanning = true">Scan</UButton></div>
        <div v-if="scanning" class="mt-2 space-y-2 rounded-lg bg-raised p-3">
          <ScanBox button="Find" @scan="scan" />
          <p class="text-sm" :class="said?.bad ? 'text-bad' : 'text-quiet'" role="status">{{ said?.text ?? (back ? 'Scan each thing that comes back. Only those are taken back.' : 'Scan each thing that goes out.') }}</p>
          <UButton v-if="offered" size="sm" @click="take">Give {{ offered.text }} instead</UButton>
        </div>
        <ul class="mt-2 divide-y divide-line rounded-lg border border-line text-sm">
          <li v-for="l in lines" :key="l.id" class="space-y-3 p-3">
            <p v-if="!back" class="flex items-center gap-2"><UIcon v-if="l.scanned" name="i-lucide-check" class="text-success" aria-label="Scanned" />{{ l.text }}</p>
            <template v-else>
              <div class="flex flex-wrap items-center justify-between gap-3">
                <label class="flex min-h-11 items-center gap-2.5 font-medium"><input v-model="l.comes" type="checkbox" />{{ l.text }}</label>
                <select v-if="l.comes && l.quantity === 1" class="input w-auto" :aria-label="`How is ${l.text}`" :value="l.damaged === '1' ? 'damaged' : l.missing === '1' ? 'missing' : ''" @change="only(l, ($event.target as HTMLSelectElement).value as '')"><option value="">Good</option><option value="damaged">Damaged</option><option value="missing">Missing</option></select>
              </div>
              <div v-if="l.comes && l.quantity > 1" class="grid grid-cols-2 gap-4"><TextField v-model="l.damaged" label="Of these, damaged" inputmode="numeric" /><TextField v-model="l.missing" label="Of these, missing" inputmode="numeric" /></div>
              <TextField v-if="l.comes && wrong(l)" v-model="l.note" label="What is wrong" required maxlength="2000" />
            </template>
            <MeterFields v-if="l.meter && l.comes && l.missing !== '1'" v-model="l.shown" :meter="l.meter" :before="back" hint />
          </li>
        </ul>
        <p v-if="form.fields.value.readings" role="alert" class="mt-1.5 text-sm text-bad">{{ form.fields.value.readings }}</p>
        <p v-if="form.fields.value.pieces" role="alert" class="mt-1.5 text-sm text-bad">{{ form.fields.value.pieces }}</p>
      </section>
      <section v-if="asked.length" aria-label="What to look at">
        <h3 class="text-sm font-semibold">What to look at</h3>
        <ul class="mt-2 divide-y divide-line rounded-lg border border-line text-sm">
          <li v-for="c in asked" :key="c.about + c.text" class="space-y-3 p-3">
            <div class="flex flex-wrap items-center justify-between gap-3">
              <p class="min-w-0"><span class="font-medium">{{ c.text }}</span><span class="block text-quiet">{{ c.about }}</span></p>
              <div class="flex gap-2" role="group" :aria-label="`${c.text}, ${c.about}`"><UButton class="min-h-11" :color="c.good === true ? 'success' : 'neutral'" :variant="c.good === true ? 'solid' : 'outline'" :aria-pressed="c.good === true" @click="c.good = true">Good</UButton><UButton class="min-h-11" :color="c.good === false ? 'error' : 'neutral'" :variant="c.good === false ? 'solid' : 'outline'" :aria-pressed="c.good === false" @click="c.good = false">Not good</UButton></div>
            </div>
            <TextField v-if="c.good === false" v-model="c.note" label="What is wrong" required maxlength="500" />
          </li>
        </ul>
        <p v-if="form.fields.value.checks" role="alert" class="mt-1.5 text-sm text-bad">{{ form.fields.value.checks }}</p>
      </section>
      <section aria-label="Photos">
        <div class="flex items-center justify-between gap-3"><h3 class="text-sm font-semibold">Photos<span v-if="!view.photos" class="font-normal text-quiet">, not needed</span></h3><PhotoButton label="Add photos" @photos="add" /></div>
        <details v-if="earlier" class="mt-2 text-sm"><summary class="link cursor-pointer">Photos from the handover, to compare</summary><ComparePhotos class="mt-3" :handovers="view.handovers" /></details>
        <USkeleton v-if="preparing" class="mt-2 h-24 rounded-lg" aria-label="Preparing photos" />
        <ul v-if="photos.length" class="mt-2 flex flex-wrap gap-3">
          <li v-for="(p, i) in photos" :key="i" class="w-36 space-y-1.5"><img :src="`data:image/jpeg;base64,${p.content}`" :alt="`Photo ${i + 1}`" class="h-24 w-full rounded-lg border border-edge object-cover" /><select v-model="p.hire" class="input" :aria-label="`What photo ${i + 1} shows`"><option value="">Everything</option><option v-for="l in coming" :key="l.id" :value="l.id">{{ l.text }}</option></select><button type="button" class="link text-xs" @click="photos.splice(i, 1)">Remove</button></li>
        </ul>
        <p v-if="form.fields.value.photos" role="alert" class="mt-1.5 text-sm text-bad">{{ form.fields.value.photos }}</p>
      </section>
      <div class="grid gap-4 sm:grid-cols-2"><TextField v-model="person" :label="back ? 'Who brings it back' : 'Who receives it'" required maxlength="200" :error="form.fields.value.person" /><FormField v-slot="x" label="Note"><input :id="x.id" v-model="note" class="input" maxlength="2000" /></FormField></div>
      <FormField v-if="back && view.branches.length > 1" v-slot="x" label="Brought back to" :help="branch === view.endsIn ? '' : 'Another branch than agreed. The one-way price, when there is one, goes on the bill.'" :error="form.fields.value.branch"><select :id="x.id" v-model="branch" class="input"><option v-for="b in view.branches" :key="b.id" :value="b.id">{{ b.name }}</option></select></FormField>
      <section aria-label="Signature">
        <h3 class="mb-2 text-sm font-semibold">Signature<span v-if="back || view.signer" class="font-normal text-quiet">, not needed</span></h3>
        <p v-if="!back && !view.signer" class="mb-2 text-sm text-quiet">With it, the customer agrees to the contract. <a class="link" :href="`/api/rental/contracts/${id}/paper`" target="_blank" rel="noopener">Read it</a></p>
        <SignaturePad v-model="signature" />
        <p v-if="form.fields.value.signature" role="alert" class="text-sm text-bad">{{ form.fields.value.signature }}</p>
      </section>
      <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
      <p v-if="forgotten.length" class="text-sm" role="note">Not scanned{{ back ? ', so left with the customer unless ticked' : ', but it goes out too' }}: {{ forgotten.map((l) => l.text).join('; ') }}</p>
      <UButton type="submit" size="lg" :loading="form.busy.value" :disabled="preparing">{{ back ? 'Take back' : 'Hand over' }}</UButton>
    </form>
  </ModalDialog>
</template>
