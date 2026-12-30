<script setup lang="ts">
import { keepPreviousData, useQuery } from '@tanstack/vue-query'
import { computed, ref, watch } from 'vue'
import { get } from '../../core/api'
import { formatDate, formatNumber } from '../../core/format'
import PageHeader from '../../core/ui/PageHeader.vue'

interface Row { id: string; order: string; number: string; product: string; step: string; centre: string | null; state: string; left: string; unit: string; dueOn: string; scheduledOn: string | null; late: boolean; urgent: boolean; people: string[]; mine: boolean }
interface Floor { centres: { id: string; name: string }[]; work: Row[]; running: { id: string; name: string } | null }
const centre = ref(localStorage.getItem('modulyard.floor') ?? '')
watch(centre, (c) => localStorage.setItem('modulyard.floor', c))
const { data, error } = useQuery({ queryKey: computed(() => ['list', 'floor', centre.value]), queryFn: () => get<Floor>(`/api/manufacturing/floor${centre.value ? `?centre=${centre.value}` : ''}`), placeholderData: keepPreviousData, refetchInterval: 30_000 })
watch(data, (d) => { if (d && centre.value && !d.centres.some((c) => c.id === centre.value)) centre.value = '' })
const titles: Record<string, string> = { READY: 'Ready', DOING: 'Being done', PAUSED: 'Paused' }
</script>

<template>
  <PageHeader title="Floor" note="Choose the work you want to do.">
    <label v-if="data?.centres.length" class="flex items-center gap-2 text-sm font-medium">Work centre<select v-model="centre" class="input min-h-11 w-52"><option value="">All</option><option v-for="c in data.centres" :key="c.id" :value="c.id">{{ c.name }}</option></select></label>
  </PageHeader>
  <p v-if="error" role="alert" class="panel p-5 text-bad">{{ error.message }}</p>
  <div v-else-if="!data" class="grid gap-4 sm:grid-cols-2 xl:grid-cols-3" aria-label="Loading"><USkeleton v-for="n in 3" :key="n" class="h-40 rounded-xl" /></div>
  <template v-else>
    <RouterLink v-if="data.running" :to="`/manufacturing/floor/${data.running.id}`" class="mb-5 flex min-h-14 items-center gap-3 rounded-xl border border-brand bg-brand/8 px-4 py-3 font-medium hover:bg-brand/12"><span class="size-2.5 animate-pulse rounded-full bg-success motion-reduce:animate-none" aria-hidden="true" /><span class="min-w-0 flex-1 break-words">You are working on {{ data.running.name }}</span><UIcon name="i-lucide-arrow-right" class="size-5 text-brand" /></RouterLink>
    <UEmpty v-if="!data.work.length" icon="i-lucide-circle-check" title="Nothing to do here" description="Work appears when a production order is released." />
    <ul v-else class="grid gap-4 sm:grid-cols-2 xl:grid-cols-3">
      <li v-for="w in data.work" :key="w.id">
        <RouterLink :to="`/manufacturing/floor/${w.id}`" class="panel flex h-full flex-col gap-1 p-4 transition-colors hover:border-brand" :aria-label="`${w.step}, ${w.product}, ${w.number}`">
          <span class="flex items-start justify-between gap-3"><span class="min-w-0 text-lg font-semibold break-words">{{ w.step }}</span><span class="shrink-0 rounded-full px-2.5 py-0.5 text-xs font-medium" :class="w.state === 'DOING' ? 'bg-success/12 text-success' : 'bg-raised text-quiet'">{{ titles[w.state] }}</span></span>
          <span class="break-words">{{ w.product }}</span>
          <span class="mt-2 text-2xl font-semibold tabular-nums">{{ formatNumber(w.left) }} <span class="text-sm font-normal text-quiet">{{ w.unit }}</span></span>
          <span class="mt-auto flex flex-wrap gap-x-3 pt-2 text-sm text-quiet"><span>{{ w.number }}</span><span :class="w.late && 'font-medium text-bad'">{{ w.late ? 'late, ' : '' }}due {{ formatDate(w.dueOn) }}</span><span v-if="w.urgent" class="font-medium text-bad">urgent</span><span v-if="w.people.length">{{ w.people.join(', ') }}</span></span>
          <span v-if="w.scheduledOn" class="text-sm text-quiet">Scheduled for {{ formatDate(w.scheduledOn) }}</span>
        </RouterLink>
      </li>
    </ul>
  </template>
</template>
