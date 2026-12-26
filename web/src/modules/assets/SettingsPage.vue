<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { ref, watch } from 'vue'
import { get, put } from '../../core/api'
import LinkInput from '../../core/records/LinkInput.vue'
import FormField from '../../core/ui/FormField.vue'
import PageHeader from '../../core/ui/PageHeader.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'
import { orNull } from './kit'

interface Settings { hourlyRate: string | null; alertUserId: string | null; alertUser: string | null; autoDepreciation: boolean; repairsAccountId: string | null; repairsAccount: string | null }
const client = useQueryClient()
const { data, error } = useQuery({ queryKey: ['asset-settings'], queryFn: () => get<Settings>('/api/assets/settings') })
const form = useForm()
const rate = ref('')
const person = ref<string | null>(null)
const personName = ref('')
const account = ref<string | null>(null)
const accountName = ref('')
const automatic = ref(true)
watch(data, (s) => {
  if (!s) return
  rate.value = s.hourlyRate ?? ''
  person.value = s.alertUserId
  personName.value = s.alertUser ?? ''
  account.value = s.repairsAccountId
  accountName.value = s.repairsAccount ?? ''
  automatic.value = s.autoDepreciation
}, { immediate: true })
async function save() {
  if (await form.submit(() => put('/api/assets/settings', { hourlyRate: orNull(rate.value), alertUserId: person.value, autoDepreciation: automatic.value, repairsAccountId: account.value }))) toast('Saved')
  await client.invalidateQueries({ queryKey: ['asset-settings'] })
}
</script>

<template>
  <PageHeader title="Asset settings" />
  <p v-if="error" role="alert" class="text-bad">{{ error.message }}</p>
  <form v-else-if="data" class="panel max-w-2xl space-y-5 p-5 sm:p-6" novalidate @submit.prevent="save">
    <h2 class="font-semibold">Repairs</h2>
    <FormField v-slot="x" label="Who hears about new breakdowns" :error="form.fields.value.alertUserId" help="Empty: everyone who may handle breakdowns."><LinkInput :id="x.id" v-model="person" link-to="platform.member" :label="personName" :invalid="x.invalid" :describedby="x.describedby" @picked="personName = $event?.label ?? ''" /></FormField>
    <TextField v-model="rate" label="Cost of one hour of our own work" inputmode="decimal" :error="form.fields.value.hourlyRate" help="Each work order can have another one." />
    <FormField v-slot="x" label="Account for parts from our own stock" :error="form.fields.value.repairsAccountId" help="Empty: Repairs and maintenance."><LinkInput :id="x.id" v-model="account" link-to="accounting.account" :label="accountName" :invalid="x.invalid" :describedby="x.describedby" @picked="accountName = $event?.label ?? ''" /></FormField>
    <h2 class="border-t border-line pt-5 font-semibold">Value</h2>
    <label class="flex cursor-pointer items-start gap-3 text-sm"><input v-model="automatic" type="checkbox" class="mt-0.5 size-4 accent-brand" /><span><span class="font-medium">Post depreciation by itself</span><span class="block text-quiet">After each month. How fast something loses value is set for each category and asset.</span></span></label>
    <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
    <UButton type="submit" :loading="form.busy.value">Save</UButton>
  </form>
</template>
