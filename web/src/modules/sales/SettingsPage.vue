<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { ref, watch } from 'vue'
import { get, put } from '../../core/api'
import FormField from '../../core/ui/FormField.vue'
import PageHeader from '../../core/ui/PageHeader.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'

interface Settings { minMargin: string; quoteDays: number; overdueDays: number | null }
const client = useQueryClient()
const { data, error } = useQuery({ queryKey: ['sales-settings'], queryFn: () => get<Settings>('/api/sales/settings') })
const form = useForm()
const values = ref({ minMargin: '0', quoteDays: '30', overdueDays: '0' })
const hold = ref(true)
watch(data, (d) => {
  if (!d) return
  hold.value = d.overdueDays !== null
  values.value = { minMargin: String(d.minMargin), quoteDays: String(d.quoteDays), overdueDays: String(d.overdueDays ?? 0) }
}, { immediate: true })
async function save() {
  if (await form.submit(() => put('/api/sales/settings', { ...values.value, overdueDays: hold.value ? values.value.overdueDays : null }))) toast('Saved')
  await client.invalidateQueries({ queryKey: ['sales-settings'] })
}
</script>

<template>
  <PageHeader title="Sales settings" />
  <p v-if="error" role="alert" class="text-bad">{{ error.message }}</p>
  <form v-else-if="data" class="panel max-w-2xl space-y-5 p-5 sm:p-6" novalidate @submit.prevent="save">
    <FormField v-slot="x" label="Days a quote is good for" :error="form.fields.value.quoteDays"><input :id="x.id" v-model="values.quoteDays" class="input max-w-32" inputmode="numeric" :aria-invalid="x.invalid" :aria-describedby="x.describedby" /></FormField>
    <FormField v-slot="x" label="Lowest margin, %" :error="form.fields.value.minMargin"><input :id="x.id" v-model="values.minMargin" class="input max-w-32" inputmode="decimal" :aria-invalid="x.invalid" :aria-describedby="x.describedby" /><p class="mt-1 text-sm text-quiet">Quotes and orders warn about lines that earn less than this.</p></FormField>
    <label class="flex cursor-pointer items-start gap-2.5 text-sm"><input v-model="hold" type="checkbox" class="mt-0.5 size-4 accent-brand" /><span>Hold new orders of customers who pay late</span></label>
    <FormField v-if="hold" v-slot="x" label="Days late before orders are held" :error="form.fields.value.overdueDays"><input :id="x.id" v-model="values.overdueDays" class="input max-w-32" inputmode="numeric" :aria-invalid="x.invalid" :aria-describedby="x.describedby" /></FormField>
    <p class="text-sm text-quiet">Each customer's credit limit is on their contact. Who has to approve discounts is set under Organisation, Approval rules.</p>
    <UButton type="submit" :loading="form.busy.value">Save</UButton>
  </form>
</template>
