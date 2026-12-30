<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { ref } from 'vue'
import { useRoute } from 'vue-router'
import { get, post } from '../../core/api'
import { formatDate } from '../../core/format'
import TextField from '../../core/ui/TextField.vue'
import type { Commitment } from './ActionPlanPanel.vue'

interface Shared { company: string; deal: string; commitments: Commitment[] }
const token = String(useRoute().params.token)
const base = `/api/open/crm/deal-plan/${encodeURIComponent(token)}`
const { data, error, refetch } = useQuery({ queryKey: ['shared-deal-plan', token], queryFn: () => get<Shared>(base), retry: false })
const problem = ref('')
const busy = ref('')
const names = ref<Record<string, string>>({})
async function acknowledge(id: string) {
  busy.value = id
  problem.value = ''
  try {
    await post(`${base}/${id}/acknowledge`, { name: names.value[id] })
    await refetch()
  } catch (e) {
    problem.value = e instanceof Error ? e.message : 'Could not acknowledge this commitment.'
  } finally {
    busy.value = ''
  }
}
</script>

<template>
  <main class="mx-auto max-w-2xl space-y-4 px-4 py-10">
    <h1 class="text-2xl font-semibold">Mutual action plan</h1>
    <p v-if="error" role="alert" class="text-bad">This customer link is unavailable. Ask the agency for a current link.</p>
    <template v-if="data">
      <h2 class="text-lg font-semibold">{{ data.deal }}</h2>
      <p class="text-quiet">{{ data.company }}</p>
      <ul class="panel divide-y divide-line px-4">
        <li v-for="step in data.commitments" :key="step.id" class="flex flex-wrap items-center justify-between gap-2 py-3">
          <div class="min-w-0 break-words"><strong>{{ step.title }}</strong><p class="text-sm text-quiet">{{ step.side === 'AGENCY' ? 'Agency' : 'Customer' }} · {{ formatDate(step.dueOn) }}</p></div>
          <span v-if="step.doneAt" class="text-sm">{{ step.acknowledgedBy ? `Acknowledged by ${step.acknowledgedBy}` : 'Completed' }}</span>
          <form v-else-if="step.side === 'CUSTOMER'" class="w-full space-y-2" @submit.prevent="acknowledge(step.id)">
            <TextField :model-value="names[step.id] ?? ''" :label="`Your name for ${step.title}`" maxlength="120" required @update:model-value="names[step.id] = $event" />
            <UButton type="submit" size="sm" :loading="busy === step.id" :disabled="!!busy">Acknowledge</UButton>
          </form>
        </li>
      </ul>
    </template>
    <p v-if="problem" class="text-bad" role="alert">{{ problem }}</p>
  </main>
</template>
