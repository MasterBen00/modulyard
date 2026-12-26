<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get, post, put } from '../../core/api'
import { formatDate, formatNumber } from '../../core/format'
import type { Rec, RecordType, Values } from '../../core/records/types'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { attempt, toast } from '../../core/ui/toast'
import { orNull, useRefresh, type Order } from './kit'

const props = defineProps<{ type: RecordType; record: Rec }>()
const refresh = useRefresh()
const { data } = useQuery({ queryKey: computed(() => ['side', props.type.key, props.record.id, 'work', props.record.version]), queryFn: () => get<Order>(`/api/assets/orders/${props.record.id}`), placeholderData: (before) => before })
const v = computed(() => props.record.values)
const path = computed(() => `/api/assets/orders/${props.record.id}`)
const checks = computed(() => (v.value.checks ?? []) as Values[])
const dialog = ref<'' | 'start' | 'payer' | 'finish'>('')
const form = useForm()
const warranty = ref('')
const note = ref('')
const downtime = ref('')
const cause = ref<string | null>(null)
const causes = { WEAR: 'Worn out', MISUSE: 'Used wrongly', NO_CARE: 'Not looked after', PART: 'Bad part', POWER: 'Power or supply', ACCIDENT: 'Accident', OTHER: 'Something else' }
const result = ref('')
const busy = ref(false)

function open(which: 'start' | 'payer' | 'finish') {
  form.problem.value = ''
  form.fields.value = {}
  warranty.value = which === 'payer' ? (v.value.warranty === 'CLAIM' ? 'PAID' : 'CLAIM') : ''
  downtime.value = String(v.value.downtimeHours ?? data.value?.downtime ?? '')
  result.value = String(v.value.result ?? '')
  dialog.value = which
}
async function begin() {
  if (data.value?.ask) return open('start')
  busy.value = true
  if (await attempt(() => post(`${path.value}/start`), 'Started')) await refresh()
  busy.value = false
}
async function send() {
  const which = dialog.value
  const ok = await form.submit(() => post(`${path.value}/${which}`, which === 'finish' ? { downtimeHours: orNull(downtime.value), result: orNull(result.value), cause: cause.value } : { warranty: orNull(warranty.value), note: orNull(note.value) }))
  if (!ok) return
  toast(which === 'finish' ? 'Finished' : which === 'start' ? 'Started' : 'Saved')
  await refresh()
  dialog.value = ''
}
async function tick(line: Values) {
  busy.value = true
  const lines = checks.value.map((c) => ({ id: c.id, text: c.text, needed: c.needed, note: c.note, done: c === line ? !c.done : c.done }))
  await attempt(() => put(`/api/records/${props.type.key}/${props.record.id}`, { version: props.record.version, values: { checks: lines } }))
  await refresh()
  busy.value = false
}
const problem = computed(() => form.fields.value.checks ?? form.fields.value.costs ?? form.fields.value.parts ?? (Object.keys(form.fields.value).some((k) => ['downtimeHours', 'warranty', 'result'].includes(k)) ? '' : Object.values(form.fields.value)[0] ?? form.problem.value))
</script>

<template>
  <section v-if="data" class="panel space-y-4 p-4 text-sm" aria-label="The work">
    <h2 class="font-semibold">The work</h2>
    <div v-if="data.warrantyUntil && ['OPEN', 'STARTED'].includes(v.state as string)" class="rounded-lg border border-line bg-raised/50 p-3">
      <p class="font-medium">Under warranty until {{ formatDate(data.warrantyUntil) }}</p>
      <p v-if="data.supplier" class="text-quiet">Sold by <RouterLink :to="`/r/contacts.contact/${data.supplierId}`" class="link">{{ data.supplier }}</RouterLink></p>
      <p v-if="data.warrantyTerms" class="mt-1 text-quiet whitespace-pre-wrap break-words">{{ data.warrantyTerms }}</p>
    </div>
    <p v-if="v.warranty">{{ v.warranty === 'CLAIM' ? 'The supplier pays under warranty.' : 'We pay, although there is warranty.' }}<template v-if="v.warrantyNote"> {{ v.warrantyNote }}</template> <button v-if="data.canWork && v.state === 'STARTED'" type="button" class="link" @click="open('payer')">Change</button></p>
    <ul v-if="checks.length" class="space-y-1" aria-label="Checks">
      <li v-for="c in checks" :key="c.id as string"><label class="flex min-h-8 items-center gap-2.5"><input type="checkbox" class="size-4 shrink-0 accent-brand" :checked="!!c.done" :disabled="!data.canWork || !['OPEN', 'STARTED'].includes(v.state as string) || busy" @change="tick(c)" /><span class="min-w-0 break-words" :class="c.done ? 'text-quiet line-through' : ''">{{ c.text }}<span v-if="c.needed && !c.done" class="text-quiet"> (needed)</span></span></label></li>
    </ul>
    <p v-if="data.waiting" class="text-quiet">{{ data.waiting }}</p>
    <p v-if="data.delivery" class="text-quiet">Parts left the stock with <RouterLink :to="`/r/${data.deliveryType}/${data.deliveryId}`" class="link">{{ data.delivery }}</RouterLink>.</p>
    <p v-if="v.state === 'DONE'" class="text-quiet">Finished on {{ formatDate(v.finishedOn as string) }}<template v-if="v.downtimeHours">, {{ formatNumber(v.downtimeHours as string) }} hours not usable</template>.</p>
    <p v-if="v.state === 'CANCELLED'" class="text-quiet">This work was cancelled.</p>
    <template v-if="data.canWork && !record.archived">
      <UButton v-if="v.state === 'OPEN'" icon="i-lucide-play" :loading="busy" @click="begin">Start</UButton>
      <UButton v-if="v.state === 'STARTED'" icon="i-lucide-check" @click="open('finish')">Finish</UButton>
    </template>
    <ModalDialog v-if="dialog" :title="dialog === 'finish' ? 'Finish the work' : dialog === 'start' ? 'It is under warranty' : 'Who pays'" @close="dialog = ''">
      <form class="space-y-4" novalidate @submit.prevent="send">
        <template v-if="dialog === 'finish'">
          <p class="text-sm text-quiet">Enter hours, parts and outside costs on the page and save them first. After this nothing changes any more.</p>
          <TextField v-model="downtime" label="Hours it could not be used" inputmode="decimal" :error="form.fields.value.downtimeHours" />
          <FormField v-if="v.kind === 'REPAIR'" v-slot="x" label="Why it broke" :error="form.fields.value.cause"><select :id="x.id" v-model="cause" class="input"><option :value="null">Not known</option><option v-for="(title, key) in causes" :key="key" :value="key">{{ title }}</option></select></FormField>
          <FormField v-slot="x" label="What was done" :error="form.fields.value.result"><textarea :id="x.id" v-model="result" class="input min-h-20" /></FormField>
        </template>
        <template v-else>
          <p v-if="dialog === 'start'" class="text-sm">The warranty runs until {{ formatDate(data.warrantyUntil) }}<template v-if="data.supplier">, from {{ data.supplier }}</template>. Decide who pays before anyone starts.</p>
          <p v-if="data.warrantyTerms && dialog === 'start'" class="text-sm text-quiet whitespace-pre-wrap">{{ data.warrantyTerms }}</p>
          <fieldset class="space-y-2 text-sm"><legend class="sr-only">Who pays</legend>
            <label class="flex cursor-pointer items-center gap-3 rounded-lg border border-line p-3 has-checked:border-brand"><input v-model="warranty" type="radio" name="warranty" value="CLAIM" class="size-4 accent-brand" />The supplier pays under warranty</label>
            <label class="flex cursor-pointer items-center gap-3 rounded-lg border border-line p-3 has-checked:border-brand"><input v-model="warranty" type="radio" name="warranty" value="PAID" class="size-4 accent-brand" />We pay, although there is warranty</label>
          </fieldset>
          <p v-if="form.fields.value.warranty" role="alert" class="text-sm text-bad">{{ form.fields.value.warranty }}</p>
          <TextField v-model="note" label="Note, such as the claim number" />
        </template>
        <p v-if="problem" role="alert" class="text-sm text-bad">{{ problem }}</p>
        <UButton type="submit" :loading="form.busy.value" :disabled="dialog !== 'finish' && !warranty">{{ dialog === 'finish' ? 'Finish' : dialog === 'start' ? 'Start the work' : 'Save' }}</UButton>
      </form>
    </ModalDialog>
  </section>
</template>
