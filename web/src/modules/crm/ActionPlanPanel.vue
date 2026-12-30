<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get, post, remove } from '../../core/api'
import { formatDate, formatMoment } from '../../core/format'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { attempt } from '../../core/ui/toast'

export interface Commitment { id: string; title: string; dueOn: string; side: 'AGENCY' | 'CUSTOMER'; doneAt: string | null; acknowledgedBy: string | null }
interface Plan { commitments: Commitment[]; expiresAt: string | null }
const props = defineProps<{ id: string; editable: boolean }>()
const base = computed(() => `/api/m/crm/deals/${props.id}/plan`)
const { data, error, refetch } = useQuery({ queryKey: computed(() => ['deal-plan', props.id]), queryFn: () => get<Plan>(base.value) })
const input = ref({ title: '', dueOn: '', side: 'AGENCY' })
const form = useForm()
const link = ref('')

async function add() {
  if (await form.submit(() => post(base.value, input.value))) {
    input.value.title = ''
    await refetch()
  }
}
const share = () => attempt(async () => {
  link.value = (await post<{ url: string }>(`${base.value}/share`)).url
  await refetch()
})
const revoke = () => attempt(async () => {
  await remove(`${base.value}/share`)
  link.value = ''
  await refetch()
})
const complete = (id: string) => attempt(async () => {
  await post(`${base.value}/${id}/complete`)
  await refetch()
})
</script>

<template>
  <section class="panel space-y-3 p-4 text-sm" aria-label="Mutual action plan">
    <h2 class="font-semibold">Mutual action plan</h2>
    <p v-if="error" role="alert" class="text-bad">{{ error.message }}</p>
    <ul v-if="data?.commitments.length" class="divide-y divide-line">
      <li v-for="step in data.commitments" :key="step.id" class="flex items-start justify-between gap-2 py-2">
        <div class="min-w-0 break-words"><strong>{{ step.title }}</strong><p class="text-quiet">{{ step.side === 'AGENCY' ? 'Agency' : 'Customer' }} · {{ formatDate(step.dueOn) }}<span v-if="step.doneAt"> · {{ step.acknowledgedBy ? `Acknowledged by ${step.acknowledgedBy}` : 'Completed' }}</span></p></div>
        <UButton v-if="editable && step.side === 'AGENCY' && !step.doneAt" color="neutral" variant="outline" size="xs" @click="complete(step.id)">Complete</UButton>
      </li>
    </ul>
    <p v-else-if="data" class="text-quiet">No commitments yet.</p>
    <form v-if="editable" class="space-y-2" @submit.prevent="add">
      <TextField v-model="input.title" label="Commitment" required maxlength="240" :error="form.fields.value.title" />
      <TextField v-model="input.dueOn" label="Due date" type="date" required :error="form.fields.value.dueOn" />
      <label class="block">Responsible side<select v-model="input.side" class="input mt-1 w-full"><option value="AGENCY">Agency</option><option value="CUSTOMER">Customer</option></select></label>
      <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-bad">{{ form.problem.value }}</p>
      <UButton type="submit" :loading="form.busy.value">Add commitment</UButton>
    </form>
    <div v-if="editable && data?.commitments.length" class="flex flex-wrap gap-2">
      <UButton color="neutral" variant="outline" @click="share">{{ data.expiresAt ? 'Replace customer link' : 'Create customer link' }}</UButton>
      <UButton v-if="data.expiresAt" color="neutral" variant="ghost" @click="revoke">Revoke link</UButton>
    </div>
    <p v-if="data?.expiresAt" class="text-quiet">Link expires {{ formatMoment(data.expiresAt) }}.</p>
    <label v-if="link" class="block">Customer link<input :value="link" readonly class="input mt-1 w-full" @focus="($event.target as HTMLInputElement).select()" /></label>
  </section>
</template>
