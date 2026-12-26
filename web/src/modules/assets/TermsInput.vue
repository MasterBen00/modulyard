<script setup lang="ts">
import { computed } from 'vue'
import LinkInput from '../../core/records/LinkInput.vue'
import FormField from '../../core/ui/FormField.vue'
import TextField from '../../core/ui/TextField.vue'
import { methods } from './kit'

export interface TermsForm { method: string; residual: string; depreciateFrom: string; startRule: string; lifeMonths: string; ratePercent: string; meterId: string | null; meterLabel: string; lifeUnits: string }
defineProps<{ asset: string; errors: Record<string, string> }>()
const terms = defineModel<TermsForm>({ required: true })
const months = computed(() => ['STRAIGHT', 'DECLINING'].includes(terms.value.method))
</script>

<template>
  <FormField v-slot="x" label="How it loses value" :error="errors.method"><select :id="x.id" v-model="terms.method" class="input"><option v-for="(title, key) in methods" :key="key" :value="key">{{ title }}</option></select></FormField>
  <div v-if="terms.method !== 'NONE'" class="grid gap-4 sm:grid-cols-2">
    <TextField v-if="months" v-model="terms.lifeMonths" label="Months of use" inputmode="numeric" :error="errors.lifeMonths" help="Five years are 60." />
    <TextField v-if="terms.method === 'DECLINING'" v-model="terms.ratePercent" label="Yearly %" inputmode="decimal" :error="errors.ratePercent" help="The rate you use. Your accountant knows what the law allows." />
    <FormField v-if="terms.method === 'UNITS'" v-slot="x" label="Meter" :error="errors.meterId"><LinkInput :id="x.id" v-model="terms.meterId" link-to="assets.meter" :where="`assetId=${asset}`" :label="terms.meterLabel" :invalid="x.invalid" :describedby="x.describedby" @picked="terms.meterLabel = $event?.label ?? ''" /></FormField>
    <TextField v-if="terms.method === 'UNITS'" v-model="terms.lifeUnits" label="Use in its whole life" inputmode="decimal" :error="errors.lifeUnits" help="In the unit of the meter, such as 200000 km." />
    <TextField v-model="terms.residual" label="Value at the end" inputmode="decimal" :error="errors.residual" help="It never goes below this." />
    <TextField v-model="terms.depreciateFrom" label="In use from" type="date" :error="errors.depreciateFrom" />
    <FormField v-if="months" v-slot="x" label="First month" :error="errors.startRule"><select :id="x.id" v-model="terms.startRule" class="input"><option value="MONTH">Counts in full</option><option value="DAYS">Counts by days</option></select></FormField>
  </div>
</template>
