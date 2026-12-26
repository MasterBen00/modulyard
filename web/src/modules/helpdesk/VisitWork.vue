<script setup lang="ts">
import { computed, onBeforeUnmount, ref } from 'vue'
import { formatMoment } from '../../core/format'
import FormField from '../../core/ui/FormField.vue'
import PhotoButton from '../../core/ui/PhotoButton.vue'
import SignaturePad from '../../core/ui/SignaturePad.vue'
import TextField from '../../core/ui/TextField.vue'
import { shrink } from '../../core/ui/pictures'
import { toast } from '../../core/ui/toast'
import type { Job, Visit, Work } from './visits'

/** One visit on the phone, from leaving to the signature. */
const props = defineProps<{ visit: Visit }>()
const emit = defineEmits<{ save: [title: string, job: Job]; done: [] }>()
const steps = ref(props.visit.steps.map((s) => ({ ...s })))
const parts = ref(props.visit.parts.map((p) => ({ ...p })))
const report = ref(props.visit.report ?? '')
const state = ref(props.visit.state)
const signing = ref(false)
const signer = ref('')
const signature = ref<string | null>(null)
const nobody = ref(false)
const why = ref('')
const problem = ref('')

const good = (quantity: string) => /^\d+([.,]\d+)?$/.test(quantity.trim()) && Number(quantity.replace(',', '.')) > 0
const all = (more: Partial<Work> = {}): Work => ({ state: state.value, at: new Date().toISOString(), steps: steps.value, parts: parts.value.filter((p) => p.text.trim() && good(p.quantity)).map((p) => ({ text: p.text.trim(), quantity: p.quantity.trim().replace(',', '.') })), report: report.value.trim() || null, ...more })
let timer = 0
let changed = false
/** A moment after the last letter, so each letter is not a message of its own. */
function later() {
  changed = true
  clearTimeout(timer)
  timer = window.setTimeout(now, 1500)
}
function now() {
  clearTimeout(timer)
  if (!changed) return
  changed = false
  emit('save', `Work on ${props.visit.title}`, { work: all() })
}
onBeforeUnmount(now)
function go(next: 'ON_WAY' | 'WORKING') {
  clearTimeout(timer)
  changed = false
  state.value = next
  emit('save', next === 'ON_WAY' ? `On the way to ${props.visit.title}` : `Arrived at ${props.visit.title}`, { work: all() })
}
async function photos(files: File[]) {
  try { for (const file of files) emit('save', `Photo of ${props.visit.title}`, { photo: await shrink(file) }); toast('Added') } catch { toast('This picture cannot be opened.', true) }
}
const left = computed(() => steps.value.filter((s) => s.needed && !s.done))
function finish() {
  problem.value = left.value.length ? `Do this first: ${left.value.map((s) => s.text).join(', ')}` : parts.value.some((p) => p.text.trim() && !good(p.quantity)) ? 'Enter a quantity above 0 for each part.' : !report.value.trim() ? 'Write what was done.' : ''
  if (!problem.value) signing.value = true
}
function end() {
  problem.value = ''
  if (nobody.value && !why.value.trim()) problem.value = 'Write why nobody signed.'
  else if (!nobody.value && signature.value && !signer.value.trim()) problem.value = 'Write who signed.'
  else if (!nobody.value && props.visit.needsSign && !signature.value) problem.value = 'Let the customer sign, or choose that nobody can.'
  if (problem.value) return
  clearTimeout(timer)
  changed = false
  emit('save', `Finished ${props.visit.title}`, { work: all({ state: 'DONE', ...(nobody.value ? { noSignature: why.value } : { signer: signer.value, signature: signature.value }) }) })
  emit('done')
}
const map = computed(() => `https://www.google.com/maps/dir/?api=1&destination=${encodeURIComponent(props.visit.address.replace(/\s*\n\s*/g, ', '))}`)
</script>

<template>
  <section v-if="!signing" class="space-y-4">
    <div class="panel space-y-2 p-4 text-sm">
      <p v-if="visit.startsAt" class="font-medium">{{ formatMoment(visit.startsAt) }}, {{ visit.minutes }} minutes</p>
      <p v-if="visit.customer">{{ visit.customer }}</p><p class="whitespace-pre-line text-quiet">{{ visit.address }}</p>
      <div class="flex flex-wrap gap-2 pt-1"><UButton :to="map" target="_blank" color="neutral" variant="outline" icon="i-lucide-navigation" class="min-h-11">Show the way</UButton><UButton v-if="visit.phone" :to="`tel:${visit.phone.replace(/[^+\d]/g, '')}`" color="neutral" variant="outline" icon="i-lucide-phone" class="min-h-11">Call</UButton></div>
      <p v-if="visit.instructions" class="border-t border-line pt-2 whitespace-pre-line">{{ visit.instructions }}</p>
    </div>
    <template v-if="state === 'WORKING'">
      <section v-if="steps.length" class="panel p-4" aria-label="Checklist"><h2 class="mb-2 font-semibold">Checklist</h2>
        <ul class="divide-y divide-line"><li v-for="s in steps" :key="s.id" class="py-2.5"><label class="flex min-h-8 items-start gap-3"><input v-model="s.done" type="checkbox" class="mt-0.5 size-5" @change="later" /><span class="min-w-0 break-words">{{ s.text }}<span v-if="s.needed && !s.done" class="text-quiet"> (needed)</span></span></label><input v-model="s.note" class="input mt-1.5" :aria-label="`Note on ${s.text}`" placeholder="Note" maxlength="1000" @input="later" /></li></ul>
      </section>
      <section class="panel space-y-3 p-4" aria-label="Parts used"><h2 class="font-semibold">Parts used</h2>
        <div v-for="(p, i) in parts" :key="i" class="flex items-center gap-2"><input v-model="p.text" class="input min-w-0 flex-1" aria-label="Part" placeholder="What" maxlength="200" @input="later" /><input v-model="p.quantity" class="input w-20" inputmode="decimal" aria-label="Quantity" @input="later" /><UButton color="neutral" variant="ghost" icon="i-lucide-x" class="min-h-11" aria-label="Remove part" @click="parts.splice(i, 1); later()" /></div>
        <UButton color="neutral" variant="outline" icon="i-lucide-plus" class="min-h-11" @click="parts.push({ text: '', quantity: '1' })">Add a part</UButton>
      </section>
      <section class="panel space-y-3 p-4" aria-label="Report"><FormField v-slot="x" label="What was done"><textarea :id="x.id" v-model="report" class="input min-h-28" maxlength="10000" @input="later" /></FormField><PhotoButton label="Add a photo" @photos="photos" /></section>
    </template>
    <p v-if="problem" role="alert" class="text-bad">{{ problem }}</p>
    <UButton v-if="state === 'PLANNED'" size="xl" block class="min-h-13" icon="i-lucide-car" @click="go('ON_WAY')">I am on the way</UButton>
    <UButton v-if="state === 'PLANNED' || state === 'ON_WAY'" size="xl" block class="min-h-13" icon="i-lucide-map-pin" :color="state === 'PLANNED' ? 'neutral' : 'primary'" :variant="state === 'PLANNED' ? 'outline' : 'solid'" @click="go('WORKING')">I am there</UButton>
    <UButton v-if="state === 'WORKING'" size="xl" block class="min-h-13" icon="i-lucide-check" @click="finish">Finish</UButton>
  </section>
  <section v-else class="panel space-y-4 p-4" aria-label="Signature">
    <h2 class="text-lg font-semibold">Please check and sign</h2>
    <p class="whitespace-pre-line">{{ report }}</p>
    <ul v-if="parts.some((p) => p.text.trim())" class="text-sm text-quiet"><li v-for="(p, i) in parts.filter((x) => x.text.trim())" :key="i">{{ p.quantity }} x {{ p.text }}</li></ul>
    <template v-if="!nobody"><SignaturePad v-model="signature" /><TextField v-model="signer" label="Name of who signs" autocomplete="off" /></template>
    <label class="flex items-center gap-2.5 text-sm"><input v-model="nobody" type="checkbox" class="size-5" />Nobody can sign</label>
    <TextField v-if="nobody" v-model="why" label="Why" />
    <p v-if="problem" role="alert" class="text-bad">{{ problem }}</p>
    <div class="flex gap-2"><UButton size="xl" class="min-h-13 flex-1 justify-center" @click="end">Done</UButton><UButton size="xl" color="neutral" variant="outline" class="min-h-13" @click="signing = false">Back</UButton></div>
  </section>
</template>
