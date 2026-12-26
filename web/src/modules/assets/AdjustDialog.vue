<script setup lang="ts">
import { computed, ref } from 'vue'
import { post } from '../../core/api'
import { formatMoney, today } from '../../core/format'
import LinkInput from '../../core/records/LinkInput.vue'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'
import BillLinePicker from './BillLinePicker.vue'
import { orNull, useRefresh, type BillLine, type Worth } from './kit'
import TermsInput, { type TermsForm } from './TermsInput.vue'

const props = defineProps<{ asset: string; worth: Worth }>()
const emit = defineEmits<{ close: [] }>()
const refresh = useRefresh()
const form = useForm()
const kinds: Record<string, string> = props.worth.building ? { IMPROVEMENT: 'A cost is added', READY: 'It is ready for use', LOSS: 'It lost value' } : { IMPROVEMENT: 'It was improved', LOSS: 'It lost value', REVALUED: 'It was valued anew' }
const kind = ref('IMPROVEMENT')
const date = ref(today())
const amount = ref('')
const byBill = ref(true)
const line = ref<BillLine | null>(null)
const against = ref<string | null>(null)
const reason = ref('')
const months = ref('')
const units = ref('')
const terms = ref<TermsForm>({ method: 'STRAIGHT', residual: '', depreciateFrom: today(), startRule: 'MONTH', lifeMonths: '', ratePercent: '', meterId: null, meterLabel: '', lifeUnits: '' })
const added = computed(() => kind.value === 'IMPROVEMENT')
const ready = computed(() => kind.value === 'READY')
const plan = computed(() => !props.worth.building && props.worth.terms.method !== 'NONE')
function choose(l: BillLine) {
  amount.value = l.left
}
async function save() {
  const t = terms.value
  const ok = await form.submit(() => post(`/api/assets/${props.asset}/value/adjust`, {
    kind: kind.value, date: orNull(date.value), amount: ready.value ? null : orNull(amount.value), billLineId: added.value && byBill.value ? line.value?.id : null, againstId: added.value && !byBill.value ? against.value : null, reason: orNull(reason.value),
    terms: ready.value ? { method: t.method, residual: orNull(t.residual), depreciateFrom: orNull(t.depreciateFrom), startRule: t.startRule, lifeMonths: orNull(t.lifeMonths), ratePercent: orNull(t.ratePercent), meterId: t.meterId, lifeUnits: orNull(t.lifeUnits) } : { lifeMonths: orNull(months.value), lifeUnits: orNull(units.value) },
  }))
  if (!ok) return
  toast('Saved')
  await refresh()
  emit('close')
}
</script>

<template>
  <ModalDialog title="Change its value" wide @close="emit('close')">
    <form class="space-y-4" novalidate @submit.prevent="save">
      <p class="text-sm text-quiet">It is worth {{ formatMoney(worth.bookValue) }} in the books today. Months before the change are posted first, and its plan starts anew from there.</p>
      <div class="grid gap-4 sm:grid-cols-2">
        <FormField v-slot="x" label="What happened" :error="form.fields.value.kind"><select :id="x.id" v-model="kind" class="input"><option v-for="(title, key) in kinds" :key="key" :value="key">{{ title }}</option></select></FormField>
        <TextField v-model="date" label="Date" type="date" :max="today()" :error="form.fields.value.date" />
      </div>
      <template v-if="added">
        <fieldset class="flex flex-wrap gap-x-6 gap-y-2 text-sm"><legend class="mb-1.5 font-medium">The cost is</legend><label class="flex items-center gap-2"><input v-model="byBill" type="radio" :value="true" name="by" class="size-4 accent-brand" />On a supplier bill</label><label class="flex items-center gap-2"><input v-model="byBill" type="radio" :value="false" name="by" class="size-4 accent-brand" />In another account, such as wages</label></fieldset>
        <BillLinePicker v-if="byBill" v-model="line" :problem="form.fields.value.billLineId" @choose="choose" />
        <FormField v-else v-slot="x" label="Account the cost is in until now" :error="form.fields.value.againstId"><LinkInput :id="x.id" v-model="against" link-to="accounting.account" :invalid="x.invalid" :describedby="x.describedby" /></FormField>
      </template>
      <TermsInput v-if="ready" v-model="terms" :asset :errors="form.fields.value" />
      <div v-else class="grid gap-4 sm:grid-cols-2">
        <TextField v-model="amount" :label="added ? 'Cost to add' : 'Worth now'" inputmode="decimal" :error="form.fields.value.amount" />
        <TextField v-if="plan && worth.terms.method !== 'UNITS'" v-model="months" label="Months it will still be used" inputmode="numeric" :error="form.fields.value.lifeMonths" help="Leave empty to keep the end as planned." />
        <TextField v-if="plan && worth.terms.method === 'UNITS'" v-model="units" label="Use that is still left" inputmode="decimal" :error="form.fields.value.lifeUnits" help="Leave empty to keep the plan." />
      </div>
      <TextField v-model="reason" :label="added || ready ? 'Note' : 'Where this value comes from'" :error="form.fields.value.reason" />
      <p v-if="kind === 'REVALUED'" class="text-sm text-quiet">A higher value goes to equity, not to profit. Give all assets of the same kind a new value together, as accounting standards ask.</p>
      <p v-if="form.problem.value" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
      <UButton type="submit" :loading="form.busy.value" :disabled="added && byBill && !line">Save</UButton>
    </form>
  </ModalDialog>
</template>
