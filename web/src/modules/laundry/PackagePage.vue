<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, reactive } from 'vue'
import { useRouter } from 'vue-router'
import { get, post } from '../../core/api'
import { today } from '../../core/format'
import LinkInput from '../../core/records/LinkInput.vue'
import FormField from '../../core/ui/FormField.vue'
import PageHeader from '../../core/ui/PageHeader.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import SelectField from './SelectField.vue'
import { API, addDays, decimal, rateName, type Named, type Rate } from './kit'

const router = useRouter()
const { data: rates, error } = useQuery({ queryKey: ['laundry', 'rates'], queryFn: () => get<Rate[]>(API + '/rates') })
const { data: cash, error: cashError } = useQuery({ queryKey: ['laundry', 'cash'], queryFn: () => get<Named[]>(API + '/cash') })
const form = useForm()
const fields = computed(() => form.fields.value)
const p = reactive({ contactId: null as string | null, rateId: '', pieces: '30', expiresOn: addDays(today(), 60), price: '', accountId: '', requestId: crypto.randomUUID() })
async function sell() {
  let id = ''
  if (await form.submit(async () => { id = (await post<{ id: string }>(API + '/packages', { ...p, pieces: decimal(p.pieces), price: decimal(p.price) })).id }))
    await router.push(`/r/laundry.prepaid/${id}`)
}
</script>

<template>
  <PageHeader title="Sell a laundry package" />
  <p v-if="error || cashError" class="text-bad" role="alert">{{ (error || cashError)?.message }}</p>
  <form v-else-if="rates && cash" class="panel max-w-xl space-y-4 p-4" novalidate @submit.prevent="sell">
    <FormField v-slot="f" label="Customer" required :error="fields.contactId"><LinkInput :id="f.id" v-model="p.contactId" link-to="contacts.contact" where="customer=true" :invalid="f.invalid" :describedby="f.describedby" /></FormField>
    <SelectField v-model="p.rateId" label="Covered pieces" required placeholder="Choose a price per piece" :error="fields.rateId" :options="rates.filter(r => r.unit === 'PIECE').map(r => ({ value: r.id, label: rateName(r) }))" />
    <div class="grid gap-3 sm:grid-cols-2"><TextField v-model="p.pieces" label="Pieces bought" inputmode="numeric" :error="fields.pieces" required /><TextField v-model="p.expiresOn" label="Last day to use" type="date" :error="fields.expiresOn" required /></div>
    <TextField v-model="p.price" label="Amount paid" inputmode="decimal" :error="fields.price" required />
    <SelectField v-model="p.accountId" label="Cash or bank account" required placeholder="Choose an account" :error="fields.accountId" :options="cash.map(a => ({ value: a.id, label: a.name }))" />
    <p v-if="form.problem.value && !Object.keys(fields).length" role="alert" class="text-bad">{{ form.problem.value }}</p>
    <UButton type="submit" :loading="form.busy.value">Sell and record payment</UButton>
  </form>
</template>
