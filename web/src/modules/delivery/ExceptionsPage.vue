<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { get } from '../../core/api'
import { formatMoment } from '../../core/format'
import PageHeader from '../../core/ui/PageHeader.vue'

interface Exception {
  id: string; number: string; recipient: string; kind: 'FAILED' | 'OVERDUE'; reason: string | null
  at: string; route: string | null; routeNumber: string | null
}
const { data, error, refetch, isFetching } = useQuery({
  queryKey: ['delivery', 'exceptions'],
  queryFn: () => get<Exception[]>('/api/delivery/exceptions'),
  refetchInterval: 30_000,
})
</script>

<template>
  <PageHeader title="Dispatch exceptions">
    <UButton to="/delivery/board" color="neutral" variant="outline">Dispatch board</UButton>
    <UButton :loading="isFetching" color="neutral" variant="outline" @click="refetch()">Refresh</UButton>
  </PageHeader>
  <p v-if="error" role="alert" class="text-bad">{{ error.message }}</p>
  <USkeleton v-else-if="!data" class="h-28" aria-label="Loading" />
  <p v-else-if="!data.length" class="panel p-5 text-sm">No overdue jobs or failed attempts need attention.</p>
  <ul v-else class="panel divide-y divide-line px-4" aria-label="Dispatch exceptions">
    <li v-for="item in data" :key="item.id" class="flex flex-wrap items-start justify-between gap-3 py-3 text-sm">
      <div>
        <RouterLink class="link font-semibold" :to="`/r/delivery.job/${item.id}`">{{ item.number }} · {{ item.recipient }}</RouterLink>
        <p>{{ item.kind === 'FAILED' ? 'Failed attempt' : 'Overdue' }}<template v-if="item.reason"> · {{ item.reason }}</template></p>
        <p class="text-quiet">{{ formatMoment(item.at) }}</p>
      </div>
      <RouterLink v-if="item.route" class="link" :to="`/r/delivery.route/${item.route}`">{{ item.routeNumber }}</RouterLink>
    </li>
  </ul>
</template>
