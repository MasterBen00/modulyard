<script lang="ts">
export type Stay = 'notice' | 'end' | 'change'
</script>

<script setup lang="ts">
import { ref } from 'vue'
import { post } from '../../core/api'
import { formatDate, formatMoney, today } from '../../core/format'
import LinkInput from '../../core/records/LinkInput.vue'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'
import { orNull, useRefresh } from './kit'

/** Notice, the last day, and a new end, rent or fee of a lease that runs. */
const props = defineProps<{ id: string; kind: Stay; noticeDays: number; endsOn: string | null; lastOn: string | null; rent: string; fees: { text: string; amount: string }[] }>()
const emit = defineEmits<{ close: [] }>()
const refresh = useRefresh()
const form = useForm()
const day = ref(today())
const last = ref(props.kind === 'end' ? (props.lastOn && props.lastOn <= today() ? props.lastOn : today()) : '')
const ends = ref(props.endsOn ?? '')
const open = ref(!props.endsOn)
const rent = ref('')
const from = ref('')
const fees = ref(props.fees.map((f) => ({ text: f.text, amount: '', now: f.amount as string | null, taxGroupId: null as string | null })))
const changed = () => fees.value.filter((f) => f.now === null || f.amount !== '')
// The server names the fee by its place among those that were sent.
const wrong = (f: (typeof fees.value)[number], field: string) => form.fields.value[`fees.${changed().indexOf(f)}.${field}`]
const reason = ref('')
const words = { notice: { title: 'Give notice', button: 'Save notice', done: 'Notice saved' }, end: { title: 'End the lease', button: 'End lease', done: 'The lease has ended' }, change: { title: 'Change end, rent or fees', button: 'Change', done: 'Lease changed' } }[props.kind]
async function save() {
  const values = props.kind === 'change' ? { endsOn: open.value ? null : orNull(ends.value), open: open.value, rent: orNull(rent.value), from: orNull(from.value), reason: reason.value, fees: changed().map((f) => ({ text: f.text, amount: orNull(f.amount), taxGroupId: f.taxGroupId })) } : { day: orNull(day.value), last: orNull(last.value), reason: reason.value }
  if (!(await form.submit(() => post(`/api/property/leases/${props.id}/${props.kind}`, values)))) return
  toast(words.done)
  await refresh()
  emit('close')
}
</script>

<template>
  <ModalDialog :title="words.title" @close="emit('close')">
    <form class="space-y-4" novalidate @submit.prevent="save">
      <template v-if="kind === 'notice'">
        <div class="grid gap-4 sm:grid-cols-2"><TextField v-model="day" label="Notice given on" type="date" required :error="form.fields.value.day" /><TextField v-model="last" label="Leaves on" type="date" :error="form.fields.value.last" /></div>
        <p class="text-sm text-quiet">Without a day to leave on, {{ noticeDays }} days after the notice count.</p>
      </template>
      <template v-else-if="kind === 'end'">
        <TextField v-model="last" label="Last day" type="date" required :error="form.fields.value.last" />
        <p class="text-sm text-quiet">Rent that was charged for later days is taken back. The deposit stays here until you give it back.</p>
      </template>
      <template v-else>
        <fieldset class="space-y-2"><legend class="text-sm font-medium">Last day</legend><label class="flex items-center gap-2 text-sm"><input v-model="open" type="checkbox" class="size-4 accent-(--ui-primary)" />Goes on without an end</label><TextField v-if="!open" v-model="ends" label="Ends on" type="date" :error="form.fields.value.endsOn" /></fieldset>
        <div class="grid gap-4 sm:grid-cols-2"><TextField v-model="rent" label="New rent" inputmode="decimal" :placeholder="String(Number(props.rent))" :error="form.fields.value.rent" /><TextField v-model="from" label="From" type="date" :error="form.fields.value.from" /></div>
        <fieldset class="space-y-3"><legend class="text-sm font-medium">Fees</legend>
          <div v-for="(f, i) in fees" :key="i" class="grid items-start gap-3 sm:grid-cols-3">
            <template v-if="f.now !== null"><p class="pt-2 text-sm sm:col-span-2 sm:pt-8">{{ f.text }}, now {{ formatMoney(f.now) }}</p></template>
            <template v-else><TextField v-model="f.text" label="What for" :error="wrong(f, 'text')" /><FormField v-slot="x" label="Tax" :error="wrong(f, 'taxGroupId')"><LinkInput :id="x.id" v-model="f.taxGroupId" link-to="catalogue.tax_group" placeholder="None" /></FormField></template>
            <TextField v-model="f.amount" :label="f.now === null ? 'Amount, with tax' : `New amount for ${f.text}`" inputmode="decimal" :error="wrong(f, 'amount')" />
          </div>
          <UButton color="neutral" variant="outline" size="sm" icon="i-lucide-plus" @click="fees.push({ text: '', amount: '', now: null, taxGroupId: null })">Add a fee</UButton>
          <p v-if="fees.length" class="text-sm text-quiet">Leave an amount empty to keep the fee as it is. A 0 ends it.</p>
        </fieldset>
        <p class="text-sm text-quiet">A new rent or fee counts from the first period that starts on this day or later. {{ endsOn ? `Now the lease ends on ${formatDate(endsOn)}.` : '' }}</p>
      </template>
      <FormField v-if="kind !== 'notice'" v-slot="x" label="Why" required :error="form.fields.value.reason"><textarea :id="x.id" v-model="reason" class="input min-h-20" maxlength="2000" /></FormField>
      <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
      <UButton type="submit" :loading="form.busy.value">{{ words.button }}</UButton>
    </form>
  </ModalDialog>
</template>
