<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { ref, watch } from 'vue'
import { get, put } from '../../core/api'
import LinkInput from '../../core/records/LinkInput.vue'
import FormField from '../../core/ui/FormField.vue'
import PageHeader from '../../core/ui/PageHeader.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'
import SignUpSettings from './SignUpSettings.vue'

type Limits = Record<'over' | 'under' | 'price', string> & { morningOrdersFor: string | null; morningOrdersName: string | null; budgetCheck: boolean }
const client = useQueryClient()
const { data, error } = useQuery({ queryKey: ['purchasing-settings'], queryFn: () => get<Limits>('/api/purchasing/settings') })
const form = useForm()
const values = ref<Limits>({ over: '0', under: '0', price: '0', morningOrdersFor: null, morningOrdersName: null, budgetCheck: false })
watch(data, (d) => { if (d) values.value = { ...d } }, { immediate: true })
async function save() {
  if (await form.submit(() => put('/api/purchasing/settings', values.value))) toast('Saved')
  await client.invalidateQueries({ queryKey: ['purchasing-settings'] })
}
const questions = [
  { key: 'over', title: 'More than ordered, %', about: 'With 5, up to 105 of 100 ordered can be received and paid.' },
  { key: 'under', title: 'Less than ordered, %', about: 'With 5, 95 of 100 ordered is enough and nothing more is expected.' },
  { key: 'price', title: 'Higher price than ordered, %', about: 'A bill with a higher price than this is held until someone accepts it.' },
] as const
</script>

<template>
  <PageHeader title="Purchasing settings" />
  <p v-if="error" role="alert" class="text-bad">{{ error.message }}</p>
  <form v-else-if="data" class="panel max-w-2xl space-y-5 p-5 sm:p-6" novalidate @submit.prevent="save">
    <h2 class="font-semibold">Differences that are fine</h2>
    <FormField v-for="q in questions" :key="q.key" v-slot="x" :label="q.title" :error="form.fields.value[q.key]"><input :id="x.id" v-model="values[q.key]" class="input max-w-32" inputmode="decimal" :aria-invalid="x.invalid" :aria-describedby="x.describedby" /><p class="mt-1 text-sm text-quiet">{{ q.about }}</p></FormField>
    <h2 class="font-semibold">Budgets</h2>
    <div><label class="flex items-center gap-2"><input v-model="values.budgetCheck" type="checkbox" class="size-4" />Stop orders that go over a budget</label><p class="mt-1 text-sm text-quiet">An order uses up its budget at once, before the bill comes. A role can allow people to go over it.</p></div>
    <h2 class="font-semibold">Low stock</h2>
    <FormField v-slot="x" label="Who gets draft orders each morning" :error="form.fields.value.morningOrdersFor" help="Empty: no orders are made by themselves. Nothing is sent to a supplier before this person places the order."><LinkInput :id="x.id" v-model="values.morningOrdersFor" link-to="platform.member" :label="values.morningOrdersName ?? undefined" /></FormField>
    <p class="text-sm text-quiet">Who has to approve orders is set under Organisation, Approval rules.</p>
    <UButton type="submit" :loading="form.busy.value">Save</UButton>
  </form>
  <SignUpSettings />
</template>
