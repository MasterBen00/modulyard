<script setup lang="ts">
import { computed, ref } from 'vue'
import { post, put } from '../../core/api'
import { today } from '../../core/format'
import LinkInput from '../../core/records/LinkInput.vue'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'
import BillLinePicker from './BillLinePicker.vue'
import { orNull, useRefresh, type BillLine, type Worth } from './kit'
import TermsInput, { type TermsForm } from './TermsInput.vue'

/** @prop change only how it loses value, for an asset that has a value already */
const props = defineProps<{ asset: string; worth: Worth; change: boolean; boughtOn: string | null }>()
const emit = defineEmits<{ close: [] }>()
const refresh = useRefresh()
const form = useForm()
const t = props.worth.terms
const terms = ref<TermsForm>({ method: t.method, residual: t.residual ?? '', depreciateFrom: t.depreciateFrom ?? '', startRule: t.startRule ?? 'MONTH', lifeMonths: t.lifeMonths ? String(t.lifeMonths) : '', ratePercent: t.ratePercent ?? '', meterId: t.meterId, meterLabel: t.meterId ? 'The same meter' : '', lifeUnits: t.lifeUnits ?? '' })
const building = ref(false)
const from = ref<'BILL' | 'OPENING'>('BILL')
const line = ref<BillLine | null>(null)
const cost = ref('')
const before = ref('')
const against = ref<string | null>(null)
const date = ref(props.boughtOn ?? today())
function choose(l: BillLine) {
  cost.value = l.left
  date.value = l.date
}
const words = computed(() => ({ method: terms.value.method, residual: orNull(terms.value.residual), depreciateFrom: orNull(terms.value.depreciateFrom), startRule: terms.value.startRule, lifeMonths: orNull(terms.value.lifeMonths), ratePercent: orNull(terms.value.ratePercent), meterId: terms.value.meterId, lifeUnits: orNull(terms.value.lifeUnits) }))
async function save() {
  const ok = await form.submit(() => props.change ? put(`/api/assets/${props.asset}/value`, words.value)
    : post(`/api/assets/${props.asset}/value`, { building: building.value, from: from.value, billLineId: from.value === 'BILL' ? line.value?.id : null, cost: orNull(cost.value), depreciated: from.value === 'OPENING' ? orNull(before.value) : null, againstId: from.value === 'OPENING' ? against.value : null, date: orNull(date.value), terms: words.value }))
  if (!ok) return
  toast('Saved')
  await refresh()
  emit('close')
}
</script>

<template>
  <ModalDialog :title="change ? 'How it loses value' : 'Record its value'" wide @close="emit('close')">
    <form class="space-y-4" novalidate @submit.prevent="save">
      <template v-if="!change">
        <fieldset class="grid gap-3 sm:grid-cols-2">
          <legend class="mb-1.5 text-sm font-medium">Where the value comes from</legend>
          <label class="flex cursor-pointer items-start gap-3 rounded-lg border border-line p-3 has-checked:border-brand"><input v-model="from" type="radio" name="from" value="BILL" class="mt-0.5 size-4 accent-brand" /><span class="text-sm"><span class="font-medium">A supplier bill</span><span class="block text-quiet">Its price moves from the account of the bill to your assets.</span></span></label>
          <label class="flex cursor-pointer items-start gap-3 rounded-lg border border-line p-3 has-checked:border-brand"><input v-model="from" type="radio" name="from" value="OPENING" class="mt-0.5 size-4 accent-brand" /><span class="text-sm"><span class="font-medium">An opening value</span><span class="block text-quiet">You had it before you started here.</span></span></label>
        </fieldset>
        <template v-if="from === 'BILL'">
          <BillLinePicker v-model="line" :problem="form.fields.value.billLineId" @choose="choose" />
        </template>
        <div v-if="from === 'OPENING' || line" class="grid gap-4 sm:grid-cols-2">
          <TextField v-model="cost" :label="from === 'BILL' ? 'Price of this asset' : 'Price when it was bought'" inputmode="decimal" :error="form.fields.value.cost" />
          <TextField v-if="from === 'OPENING'" v-model="before" label="Value it has lost already" inputmode="decimal" :error="form.fields.value.depreciated" />
          <TextField v-model="date" label="Date in the books" type="date" :error="form.fields.value.date" />
          <FormField v-if="from === 'OPENING'" v-slot="x" label="Account the value was in until now" :error="form.fields.value.againstId" help="Often Opening balances. If it is in the asset account already, choose that one."><LinkInput :id="x.id" v-model="against" link-to="accounting.account" :invalid="x.invalid" :describedby="x.describedby" /></FormField>
        </div>
      </template>
      <label v-if="!change" class="flex items-start gap-2 text-sm"><input v-model="building" type="checkbox" class="mt-0.5 size-4 accent-brand" /><span>It is still being built<span class="block text-quiet">It loses no value yet, and you can add more costs until it is ready.</span></span></label>
      <TermsInput v-if="!building" v-model="terms" :asset :errors="form.fields.value" />
      <p v-if="form.problem.value" role="alert" class="text-sm text-bad">{{ form.fields.value.from ?? form.problem.value }}</p>
      <UButton type="submit" :loading="form.busy.value" :disabled="!change && from === 'BILL' && !line">Save</UButton>
    </form>
  </ModalDialog>
</template>
