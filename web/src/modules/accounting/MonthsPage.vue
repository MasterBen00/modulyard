<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get, post } from '../../core/api'
import { formatNumber, today } from '../../core/format'
import { can } from '../../core/session'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import PageHeader from '../../core/ui/PageHeader.vue'
import { attempt } from '../../core/ui/toast'
import CloseChecklist from './CloseChecklist.vue'
import CurrenciesPanel from './CurrenciesPanel.vue'

interface Month { month: string; closed: boolean; entries: number; drafts: number; unmatched: number }
interface Review { drafts: number; unmatched: number; missingRequired: string[] }
const client = useQueryClient()
const { data, error } = useQuery({ queryKey: ['list', 'months'], queryFn: () => get<Month[]>('/api/accounting/months') })
const title = (month: string) => new Intl.DateTimeFormat('en-GB', { month: 'long', year: 'numeric', timeZone: 'UTC' }).format(new Date(`${month}-01T00:00:00Z`))
const thisMonth = today().slice(0, 7)
const next = computed(() => [...(data.value ?? [])].reverse().find((m) => !m.closed && m.month < thisMonth)?.month)
const asking = ref<Month | null>(null)
const reviewMonth = computed(() => asking.value && !asking.value.closed ? asking.value.month : null)
const { data: review, error: reviewError, isFetching: reviewing } = useQuery({
  queryKey: computed(() => ['list', 'close-review', reviewMonth.value]),
  queryFn: () => get<Review>(`/api/accounting/months/${reviewMonth.value}/review`),
  enabled: computed(() => !!reviewMonth.value), staleTime: 0, retry: false,
})
const canClose = computed(() => !!review.value && !reviewError.value && !reviewing.value && review.value.drafts === 0 && review.value.missingRequired.length === 0)
const saving = ref(false)
const chosen = ref('')
const looking = computed(() => chosen.value || next.value)
async function go() {
  if (!asking.value || saving.value || (!asking.value.closed && !canClose.value)) return
  const { month, closed } = asking.value
  saving.value = true
  if (await attempt(() => post(`/api/accounting/months/${closed ? 'open' : 'close'}`, { month }), closed ? 'Opened' : 'Closed')) {
    asking.value = null
    await client.invalidateQueries({ queryKey: ['list', 'months'] })
  } else if (!closed) await client.invalidateQueries({ queryKey: ['list', 'close-review', month] })
  saving.value = false
}
</script>

<template>
  <PageHeader title="Close months" note="Nothing can be posted in a closed month, so figures you have reported stay the same."><UButton v-if="can('accounting.close_step.view')" color="neutral" variant="outline" icon="i-lucide-list-checks" to="/r/accounting.close_step">Month-end steps</UButton></PageHeader>
  <p v-if="error" role="alert" class="text-bad">{{ error.message }}</p>
  <div v-else class="panel max-w-4xl overflow-x-auto">
    <table class="table stack">
      <thead class="max-sm:sr-only!"><tr><th>Month</th><th class="text-right">Entries</th><th class="text-right">Drafts</th><th class="text-right">Bank lines to match</th><th><span class="sr-only">Close or open</span></th></tr></thead>
      <tbody>
        <tr v-for="m in data" :key="m.month">
          <td class="whitespace-nowrap"><span class="font-medium">{{ title(m.month) }}</span> <UBadge v-if="m.closed" color="neutral" variant="outline" class="ml-1 rounded-full" icon="i-lucide-lock">Closed</UBadge></td>
          <td class="text-right tabular-nums" data-label="Entries">{{ formatNumber(m.entries) }}</td><td class="text-right tabular-nums" data-label="Drafts" :class="m.drafts > 0 && 'text-bad'">{{ formatNumber(m.drafts) }}</td><td class="text-right tabular-nums" data-label="Bank lines to match">{{ formatNumber(m.unmatched) }}</td>
          <td class="text-right whitespace-nowrap">
            <UButton color="neutral" variant="ghost" :aria-pressed="looking === m.month" :aria-label="`Steps of ${title(m.month)}`" @click="chosen = m.month">Steps</UButton>
            <UButton v-if="m.month === next" @click="asking = m">Close</UButton>
            <UButton v-else-if="m.closed && can('accounting.books.reopen')" color="neutral" variant="outline" @click="asking = m">Open again</UButton>
          </td>
        </tr>
      </tbody>
    </table>
  </div>
  <CloseChecklist v-if="looking" :key="looking" class="mt-6 max-w-4xl" :month="looking" :title="title(looking)" />
  <CurrenciesPanel v-if="looking" :month="looking" />
  <ModalDialog v-if="asking" :title="asking.closed ? `Open ${title(asking.month)} again?` : `Close ${title(asking.month)}?`" @close="asking = null">
    <p class="mb-4 text-sm">{{ asking.closed ? 'This month and every closed month after it can be posted in again. Figures you already reported may change.' : 'Nothing more can be posted up to the end of this month. Only people who may open closed months can undo this.' }}</p>
    <template v-if="!asking.closed">
      <p v-if="reviewError" class="mb-4 text-sm text-bad" role="alert">{{ reviewError.message }}</p>
      <p v-else-if="reviewing" class="mb-4 text-sm text-quiet" role="status">Checking the books…</p>
      <template v-else-if="review">
        <dl class="mb-4 grid grid-cols-2 gap-3 text-sm" aria-label="Through the closing date">
          <div><dt class="text-quiet">Drafts</dt><dd>{{ formatNumber(review.drafts) }}</dd></div>
          <div><dt class="text-quiet">Bank lines to match</dt><dd>{{ formatNumber(review.unmatched) }}</dd></div>
        </dl>
        <div v-if="review.missingRequired.length" class="mb-4 text-sm"><p class="font-medium">Required steps still open</p><ul class="list-disc pl-5"><li v-for="(step, index) in review.missingRequired" :key="index">{{ step }}</li></ul></div>
      </template>
    </template>
    <UButton :loading="saving" :disabled="!asking.closed && !canClose" @click="go">{{ asking.closed ? 'Open again' : 'Close' }}</UButton>
  </ModalDialog>
</template>
