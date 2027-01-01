<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, watch } from 'vue'
import { useRoute } from 'vue-router'
import { get } from '../../core/api'
import { formatDate, formatMoment } from '../../core/format'
import ReportChart from './charts/ReportChart.vue'
import type { Look, Result } from './reports'
import ReportTable from './ReportTable.vue'

/** A report on somebody else's page. It says nothing about the app it comes from. */
interface View { title: string; look: Look; result: Result; from: string | null; to: string | null; madeAt: string }
const route = useRoute()
const { data, error } = useQuery({
  queryKey: computed(() => ['outside-chart', route.fullPath]), retry: 1, refetchInterval: 15 * 60_000,
  queryFn: () => get<View>(`/api/open/charts/${encodeURIComponent(route.params.code as string)}?${new URLSearchParams(Object.entries(route.query).filter((q): q is [string, string] => typeof q[1] === 'string'))}`),
})
watch(data, (d) => { if (d) document.title = d.title }, { immediate: true })
</script>

<template>
  <main class="min-h-dvh bg-panel p-4">
    <div v-if="error && !data" role="alert" class="text-sm text-quiet"><h1>{{ error.message }}</h1></div>
    <USkeleton v-else-if="!data" class="h-60 w-full rounded-xl" aria-label="Loading" />
    <template v-else>
      <h1 class="font-semibold tracking-tight break-words">{{ data.title }}</h1>
      <p v-if="data.from && data.to" class="mb-3 text-sm text-quiet">{{ formatDate(data.from) }} to {{ formatDate(data.to) }}</p>
      <p v-if="!data.result.rows.length" class="py-8 text-center text-sm text-quiet">There is nothing to show yet.</p>
      <ReportChart v-else-if="data.look !== 'TABLE'" class="mt-3" :result="data.result" :look="data.look" :most="12" />
      <ReportTable v-else class="mt-3" :result="data.result" small />
      <p class="mt-3 text-xs text-quiet">Last updated {{ formatMoment(data.madeAt) }}</p>
    </template>
  </main>
</template>
