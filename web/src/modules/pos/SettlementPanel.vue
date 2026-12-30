<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get, post } from '../../core/api'
import { formatMoment, formatMoney } from '../../core/format'
import { can } from '../../core/session'
import FormField from '../../core/ui/FormField.vue'
import { useForm } from '../../core/ui/form'
import { isZero } from './money'

interface Settlement {
  revision: number
  amounts: { name: string; expected: string; counted: string; difference: string }[]
  hasDifference: boolean
  explanation?: string
  explainedAt?: string
  reviewNote?: string
  reviewedAt?: string
  canReview: boolean
}

const props = defineProps<{ id: string }>()
const client = useQueryClient()
const form = useForm()
const note = ref('')
const endpoint = computed(() => `/api/pos/shifts/${props.id}/settlement`)
const queryKey = computed(() => ['pos-settlement', props.id])
const { data, error, refetch } = useQuery({ queryKey, queryFn: () => get<Settlement>(endpoint.value) })
const action = computed(() => {
  if (!data.value?.hasDifference) return null
  if (data.value.canReview) return 'review'
  if (!data.value.explanation && can('pos.shift.explain')) return 'explain'
  return null
})

async function save() {
  if (!data.value || !action.value) return
  const revision = data.value.revision
  const url = `${endpoint.value}/${action.value}`
  if (await form.submit(() => post(url, { revision, note: note.value }))) {
    note.value = ''
    await Promise.all([refetch(), client.invalidateQueries({ queryKey: ['list', 'exception-queue'] })])
  }
}
</script>

<template>
  <section class="panel space-y-3 p-4 text-sm" aria-label="Shift settlement">
    <div class="flex items-center justify-between gap-2">
      <h2 class="font-semibold">Shift settlement</h2>
      <UButton size="xs" variant="outline" color="neutral" @click="refetch()">Refresh</UButton>
    </div>
    <p v-if="error" role="alert" class="text-bad">{{ error.message }}</p>
    <template v-if="data">
      <p role="status">{{ data.reviewedAt ? 'Reviewed' : data.explanation ? 'Awaiting review' : data.hasDifference ? 'Needs explanation' : 'Balanced' }}</p>
      <div class="overflow-x-auto">
        <table class="w-full text-right tabular-nums">
          <thead><tr><th scope="col" class="text-left">Tender</th><th scope="col">Expected</th><th scope="col">Counted</th><th scope="col">Difference</th></tr></thead>
          <tbody>
            <tr v-for="(amount, index) in data.amounts" :key="index">
              <th scope="row" class="py-1 text-left font-normal">{{ amount.name }}</th>
              <td>{{ formatMoney(amount.expected) }}</td>
              <td>{{ formatMoney(amount.counted) }}</td>
              <td :class="{ 'text-bad': !isZero(amount.difference) }">{{ formatMoney(amount.difference) }}</td>
            </tr>
          </tbody>
        </table>
      </div>
      <p v-if="data.explanation"><strong>Explanation</strong> <span v-if="data.explainedAt" class="text-quiet">· {{ formatMoment(data.explainedAt) }}</span><br>{{ data.explanation }}</p>
      <p v-if="data.reviewedAt"><strong>Review</strong> <span class="text-quiet">· {{ formatMoment(data.reviewedAt) }}</span><template v-if="data.reviewNote"><br>{{ data.reviewNote }}</template></p>
      <form v-if="action" class="space-y-2" @submit.prevent="save">
        <FormField v-slot="field" :label="action === 'explain' ? 'Explanation' : 'Review note (optional)'" :error="form.fields.value.note">
          <textarea :id="field.id" v-model="note" class="input w-full" rows="3" maxlength="2000" :required="action === 'explain'" />
        </FormField>
        <p v-if="form.problem.value && !form.fields.value.note" role="alert" class="text-bad">{{ form.problem.value }}</p>
        <UButton type="submit" :loading="form.busy.value">{{ action === 'explain' ? 'Save explanation' : 'Confirm review' }}</UButton>
      </form>
    </template>
  </section>
</template>
