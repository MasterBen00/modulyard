<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, nextTick, ref } from 'vue'
import { get, post } from '../../core/api'
import { formatDate, formatMoney } from '../../core/format'
import type { Rec, RecordType } from '../../core/records/types'
import { can } from '../../core/session'
import FormField from '../../core/ui/FormField.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'
import RunningBill from '../accounting/RunningBill.vue'
import LaundryPrint from './LaundryPrint.vue'
import { API, plural, SERVICES, STATES, tagLink, tags, type Order, type Piece } from './kit'
import { photo } from './photo'

const props = defineProps<{ type: RecordType; record: Rec }>()
const client = useQueryClient()
const path = computed(() => API + '/orders/' + props.record.id)
const atCounter = computed(() => can('laundry.counter.work'))
const { data, error } = useQuery({ queryKey: computed(() => ['side', 'laundry', props.record.id]), queryFn: () => get<Order>(path.value), enabled: atCounter })
const input = ref('')
const form = useForm()
const proof = useForm()
const uploadId = ref('')
const paper = ref<'tags' | 'ticket' | null>(null)
const refresh = () => Promise.all(['laundry', 'side', 'list', 'record'].map((key) => client.invalidateQueries({ queryKey: [key] })))

async function print(kind: 'tags' | 'ticket') {
  paper.value = kind
  await nextTick()
  window.print()
  paper.value = null
}

async function hand(all: boolean) {
  if (!(await form.submit(() => post(path.value + '/hand-out', { all, tags: tags(input.value) })))) return
  input.value = ''
  await refresh()
  toast('Handed out')
}
const stop = useForm()
const reason = ref('')
async function cancel() {
  if (!(await stop.submit(() => post(path.value + '/cancel', { reason: reason.value })))) return
  await refresh()
  toast('Order cancelled')
}
async function upload(piece: Piece, e: Event) {
  const file = (e.target as HTMLInputElement).files?.[0]
  if (!file) return
  uploadId.value = piece.id
  if (await proof.submit(() => photo(API + `/pieces/${piece.id}/photo`, file))) await refresh()
}
</script>

<template>
  <p v-if="error" role="alert" class="text-bad">{{ error.message }}</p>
  <section v-if="data" class="panel min-w-0 space-y-4 p-4" aria-label="Laundry counter work">
    <div class="flex flex-wrap items-baseline justify-between gap-2">
      <h2 class="font-semibold">Tags and collection</h2>
      <span class="text-sm" :class="data.state === 'READY' ? 'text-success' : 'text-quiet'">{{ STATES[data.state] }}</span>
    </div>
    <p class="text-sm">Promised {{ formatDate(data.promisedOn) }} · {{ plural(data.pieces.length, 'tag') }} · {{ formatMoney(data.paid) }} paid</p>
    <p v-if="data.accountSale" class="text-sm text-warning">On account</p>
    <p v-if="data.missing.length" class="break-words text-sm text-bad">Missing tags: {{ data.missing.join(', ') }}</p>
    <div class="flex flex-wrap gap-2">
      <UButton color="neutral" variant="outline" size="sm" icon="i-lucide-printer" @click="print('tags')">Print tags</UButton>
      <UButton color="neutral" variant="outline" size="sm" icon="i-lucide-printer" @click="print('ticket')">Print ticket</UButton>
      <a class="link self-center text-sm" :href="data.address" target="_blank" rel="noreferrer">Customer page</a>
    </div>
    <ul class="divide-y divide-line">
      <li v-for="p in data.pieces" :key="p.id" class="min-w-0 space-y-1 py-2 text-sm">
        <div class="flex flex-wrap justify-between gap-2"><RouterLink class="link font-medium" :to="tagLink(p.tag)">{{ p.tag }}</RouterLink><span>{{ p.writtenOff ? 'Written off' : p.handedOut ? 'Handed out' : p.missing ? 'Missing' : p.step }}</span></div>
        <p class="break-words text-quiet">{{ p.name }} · {{ SERVICES[p.service] }}<template v-if="p.colour"> · {{ p.colour }}</template><template v-if="p.place"> · {{ p.place }}</template></p>
        <p v-if="p.damage" class="break-words">{{ p.damage }}</p>
        <a v-if="p.photo" class="link" :href="`/api/files/${p.photo}`">Damage photo</a>
        <details v-if="!p.handedOut && !p.writtenOff" class="text-sm"><summary class="cursor-pointer">Add a damage photo</summary>
          <FormField v-slot="f" label="Damage photo" :error="uploadId === p.id ? proof.fields.value.photo || proof.problem.value : undefined">
            <input :id="f.id" class="input min-w-0 w-full" type="file" accept="image/jpeg,image/png,image/webp" :disabled="proof.busy.value" @change="upload(p, $event)" />
          </FormField>
        </details>
      </li>
    </ul>
    <form v-if="!['OUT', 'CANCELLED'].includes(data.state)" class="space-y-3 border-t border-line pt-3" novalidate @submit.prevent="hand(false)">
      <TextField v-model="input" label="Tags to hand out" placeholder="Scan or type a tag" :error="form.fields.value.tags" />
      <p v-if="form.problem.value && !form.fields.value.tags" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
      <div class="flex flex-wrap gap-2"><UButton type="submit" :loading="form.busy.value">Hand out scanned pieces</UButton><UButton color="neutral" variant="outline" :disabled="form.busy.value" @click="hand(true)">Hand out all</UButton></div>
    </form>
    <details v-if="data.state === 'WORK' && data.pieces.every((p) => p.step === 'Received')" class="text-sm">
      <summary class="cursor-pointer">Cancel this order</summary>
      <form class="mt-2 space-y-3" novalidate @submit.prevent="cancel">
        <TextField v-model="reason" label="Why is it cancelled?" :error="stop.fields.value.reason" />
        <p v-if="stop.problem.value && !stop.fields.value.reason" role="alert" class="text-bad">{{ stop.problem.value }}</p>
        <UButton type="submit" color="error" variant="outline" size="sm" :loading="stop.busy.value">Cancel order</UButton>
      </form>
    </details>
    <LaundryPrint v-if="paper" :order="data" :paper="paper" />
  </section>
  <RunningBill type="laundry.ticket" :id="record.id" title="Laundry bill" />
</template>
