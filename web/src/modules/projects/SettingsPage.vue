<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { ref, watch } from 'vue'
import { get, put } from '../../core/api'
import HeldAccounts from './HeldAccounts.vue'
import FormField from '../../core/ui/FormField.vue'
import PageHeader from '../../core/ui/PageHeader.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'

interface Settings { rate: string | null; costRate: string | null; weekHours: string; approveOwn: boolean }
const client = useQueryClient()
const { data, error } = useQuery({ queryKey: ['projects-settings'], queryFn: () => get<Settings>('/api/projects/settings') })
const form = useForm()
const values = ref<Settings>({ rate: null, costRate: null, weekHours: '40', approveOwn: false })
watch(data, (d) => { if (d) values.value = { ...d } }, { immediate: true })
async function save() {
  if (await form.submit(() => put('/api/projects/settings', { ...values.value, rate: values.value.rate || null, costRate: values.value.costRate || null }))) toast('Saved')
  await client.invalidateQueries({ queryKey: ['projects-settings'] })
}
const questions = [
  { key: 'rate', title: 'Price per hour', about: 'Used when no rate fits the task, project, person or role.' },
  { key: 'costRate', title: 'Cost per hour', about: 'What an hour of work costs the company, on average. It is used for the profit of a project.' },
  { key: 'weekHours', title: 'Hours in a week', about: 'How much one person can do. The workload report compares with this.' },
] as const
</script>

<template>
  <PageHeader title="Project settings" />
  <p v-if="error" role="alert" class="text-bad">{{ error.message }}</p>
  <form v-else-if="data" class="panel max-w-2xl space-y-5 p-5 sm:p-6" novalidate @submit.prevent="save">
    <FormField v-for="q in questions" :key="q.key" v-slot="x" :label="q.title" :error="form.fields.value[q.key]"><input :id="x.id" v-model="values[q.key]" class="input max-w-32 text-right tabular-nums" inputmode="decimal" :aria-invalid="x.invalid" :aria-describedby="x.describedby" /><p class="mt-1 text-sm text-quiet">{{ q.about }}</p></FormField>
    <label class="flex items-start gap-2.5 text-sm"><input v-model="values.approveOwn" type="checkbox" class="mt-0.5" /><span><span class="font-medium">People may approve their own time</span><span class="block text-quiet">Only people whose role lets them approve time. Owners always can.</span></span></label>
    <p class="text-sm text-quiet">More exact prices and costs go under <RouterLink to="/r/projects.rate" class="link">Rates</RouterLink>. A change never touches time that was approved before it.</p>
    <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
    <UButton type="submit" :loading="form.busy.value">Save</UButton>
  </form>
  <HeldAccounts v-if="data" />
  <USkeleton v-if="!data && !error" class="h-72 max-w-2xl rounded-xl" aria-label="Loading" />
</template>
