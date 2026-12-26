<script setup lang="ts">
import { computed, onBeforeUnmount, ref } from 'vue'
import { formatMoney } from '../../core/format'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { act, drive, here } from './drive'
import { shrink } from '../../core/ui/pictures'
import { codeFits } from './pictures'
import PhotoButton from '../../core/ui/PhotoButton.vue'
import ScanBox from '../../core/ui/ScanBox.vue'
import SignaturePad from '../../core/ui/SignaturePad.vue'
import { typed } from './stops'
import type { DriveStop } from './types'

/** Finishing a stop at the door: money, proof, done. It works without a connection. */
const props = defineProps<{ stop: DriveStop }>()
const emit = defineEmits<{ close: [] }>()
const s = props.stop.stop
const due = Number(s.cashDue) > 0
const currency = computed(() => drive.value?.currency ?? '')
const v = ref({ receivedBy: '', cash: due ? s.cashDue : '', note: '', code: '' })
const signature = ref<string | null>(null)
const photos = ref<{ data: string; show: string }[]>([])
const scanned = ref<string[]>([])
const problems = ref<Record<string, string>>({})
const busy = ref(false)
const wants = (kind: 'PHOTO' | 'SIGNATURE' | 'CODE' | 'BARCODE') => props.stop.proof === kind || props.stop.proof === 'ANY'
const showSignature = ref(props.stop.proof === 'SIGNATURE')
const title = { DELIVER: 'Deliver', COLLECT: 'Collect', TRANSFER: 'Hand over' }[s.kind]
onBeforeUnmount(() => photos.value.forEach((p) => URL.revokeObjectURL(p.show)))

async function addPhotos(files: File[]) {
  for (const file of files.slice(0, 5 - photos.value.length)) {
    try {
      photos.value.push({ data: await shrink(file), show: URL.createObjectURL(file) })
    } catch {
      problems.value = { photos: 'This picture cannot be read. Take another one.' }
    }
  }
}
function scan(code: string) {
  const found = props.stop.barcodes.find((b) => b.toUpperCase() === code.toUpperCase())
  problems.value = found ? {} : { barcodes: `${code} is not a parcel of this stop.` }
  if (found && !scanned.value.includes(found)) scanned.value.push(found)
}
async function check() {
  const found: Record<string, string> = {}
  const cash = due ? typed(v.value.cash) : null
  if (due && cash === null) found.cash = 'Enter an amount. Enter 0 when nothing was paid.'
  else if (due && Number(cash) > Number(s.cashDue)) found.cash = `Only ${formatMoney(s.cashDue)} is due.`
  else if (due && Number(cash) < Number(s.cashDue) && !v.value.note.trim()) found.note = 'Say why it is less.'
  const code = v.value.code.trim()
  if (code && (await codeFits(s.job, code, props.stop.codeCheck)) === false) found.code = 'This is not the code of this delivery. Ask the customer to look in the newest message.'
  const all = scanned.value.length === props.stop.barcodes.length
  const missing = { NONE: '', PHOTO: photos.value.length ? '' : 'Take a photo first.', SIGNATURE: signature.value ? '' : 'Ask for a signature first.', CODE: code ? '' : 'Ask the customer for the code first.', BARCODE: all ? '' : 'Scan every parcel first.',
    ANY: photos.value.length || signature.value || code || all ? '' : 'Add a photo, a signature, the code or a scan first.' }[props.stop.proof]
  if (missing) found[{ PHOTO: 'photos', SIGNATURE: 'signature', CODE: 'code', BARCODE: 'barcodes', ANY: 'proof', NONE: '' }[props.stop.proof]] ??= missing
  problems.value = found
  return !Object.keys(found).length
}
async function finish() {
  if (busy.value) return
  busy.value = true
  try {
    if (!(await check())) return
    await act(`${title}: ${s.recipient}`, {
      kind: 'DONE', stopId: s.id, receivedBy: v.value.receivedBy.trim() || null, note: v.value.note.trim() || null, cash: due ? typed(v.value.cash) : null, code: v.value.code.trim() || null,
      barcodes: scanned.value, photos: photos.value.map((p) => p.data), signature: signature.value, ...here.value,
    })
    emit('close')
  } catch {
    problems.value = { all: 'This phone could not save it. Free some space, then try again.' }
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <ModalDialog :title="`${title}: ${s.recipient}`" @close="emit('close')">
    <form class="space-y-5" novalidate @submit.prevent="finish">
      <TextField v-if="due" v-model="v.cash" :label="`Cash collected, ${currency}`" class="min-h-12 text-lg tabular-nums" inputmode="decimal" autocomplete="off" :help="`${formatMoney(s.cashDue)} is due.`" :error="problems.cash" />
      <section v-if="stop.proof !== 'NONE'" class="space-y-4" aria-label="Proof">
        <p v-if="stop.proof === 'ANY'" class="text-sm text-quiet">One of these is enough: a photo, a signature, the customer's code, or a scan of every parcel.</p>
        <div v-if="wants('PHOTO')" class="space-y-2">
          <div v-if="photos.length" class="flex flex-wrap gap-2"><div v-for="(p, i) in photos" :key="p.show" class="relative"><img :src="p.show" alt="Photo of the delivery" class="size-24 rounded-lg object-cover" /><UButton size="xs" color="neutral" icon="i-lucide-x" class="absolute -top-2 -right-2 size-8 justify-center rounded-full" aria-label="Remove photo" @click="photos.splice(i, 1)" /></div></div>
          <PhotoButton v-if="photos.length < 5" :label="photos.length ? 'Another photo' : 'Take a photo'" @photos="addPhotos" />
          <p v-if="problems.photos" role="alert" class="text-sm text-bad">{{ problems.photos }}</p>
        </div>
        <div v-if="wants('SIGNATURE')"><UButton v-if="!showSignature" color="neutral" variant="outline" icon="i-lucide-signature" class="min-h-11" @click="showSignature = true">Ask for a signature</UButton><SignaturePad v-else v-model="signature" /><p v-if="problems.signature" role="alert" class="text-sm text-bad">{{ problems.signature }}</p></div>
        <TextField v-if="wants('CODE')" v-model="v.code" label="Code of the customer" class="min-h-11 max-w-32 text-center text-lg tracking-widest" inputmode="numeric" maxlength="4" autocomplete="off" help="4 numbers from our message." :error="problems.code" />
        <div v-if="wants('BARCODE')"><p class="mb-1.5 text-sm font-medium">Parcels scanned: {{ scanned.length }} of {{ stop.barcodes.length }}</p><ScanBox @scan="scan" /><p v-if="problems.barcodes" role="alert" class="mt-1 text-sm text-bad">{{ problems.barcodes }}</p></div>
        <p v-if="problems.proof" role="alert" class="text-sm text-bad">{{ problems.proof }}</p>
      </section>
      <TextField v-model="v.receivedBy" label="Received by" class="min-h-11" maxlength="200" autocomplete="off" />
      <FormField v-slot="x" label="Note" :error="problems.note"><textarea :id="x.id" v-model="v.note" class="input min-h-16" maxlength="1000" :aria-invalid="x.invalid" :aria-describedby="x.describedby" /></FormField>
      <p v-if="problems.all" role="alert" class="text-sm text-bad">{{ problems.all }}</p>
      <UButton type="submit" size="xl" block class="min-h-13" icon="i-lucide-check" :loading="busy">{{ s.kind === 'COLLECT' ? 'Collected' : 'Delivered' }}</UButton>
    </form>
  </ModalDialog>
</template>
