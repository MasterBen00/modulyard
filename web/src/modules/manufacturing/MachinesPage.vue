<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { onUnmounted, ref } from 'vue'
import { get } from '../../core/api'
import { formatMoment, formatNumber } from '../../core/format'
import PageHeader from '../../core/ui/PageHeader.vue'

interface Machine { id: string; name: string; running: boolean | null; lastAt: string; stoppedAt: string | null; stop: string | null; why: string | null; madeToday: string }
const { data, error } = useQuery({ queryKey: ['list', 'machines'], queryFn: () => get<Machine[]>('/api/m/manufacturing/machines'), refetchInterval: 15_000 })
const now = ref(Date.now())
const timer = setInterval(() => (now.value = Date.now()), 15_000)
onUnmounted(() => clearInterval(timer))
const REASONS: Record<string, string> = { BROKEN: 'Broken', SETUP: 'Setting up or changing over', MATERIAL: 'No material', PEOPLE: 'Nobody to work', POWER: 'No power, gas or water', CARE: 'Planned care' }
const minutes = (since: string) => Math.max(0, Math.round((now.value - Date.parse(since)) / 60_000))
const howLong = (since: string) => { const m = minutes(since); return m < 60 ? `${m} min` : `${Math.floor(m / 60)} h ${m % 60} min` }
</script>

<template>
  <PageHeader title="Machines" note="What the machines say themselves. A stop is written down as soon as a machine tells us." />
  <p v-if="error" role="alert" class="text-bad">{{ error.message }}</p>
  <USkeleton v-else-if="!data" class="h-40 w-full rounded-xl" />
  <UEmpty v-else-if="!data.length" icon="i-lucide-gauge" title="No machine has sent anything yet" description="A machine or a small gateway beside it sends its state and counter with an API key. The manufacturing guide shows how." class="max-w-3xl" />
  <ul v-else class="grid gap-4 sm:grid-cols-2 xl:grid-cols-3">
    <li v-for="m in data" :key="m.id" class="panel p-5">
      <div class="flex items-start justify-between gap-3">
        <h2 class="min-w-0 font-semibold break-words">{{ m.name }}</h2>
        <UBadge :color="m.running === null ? 'neutral' : m.running ? 'success' : 'error'" variant="outline" class="shrink-0 rounded-full bg-panel">{{ m.running === null ? 'Counting' : m.running ? 'Running' : 'Stopped' }}</UBadge>
      </div>
      <p class="mt-3"><span class="text-3xl font-semibold tabular-nums">{{ formatNumber(m.madeToday) }}</span> <span class="text-quiet">counted today</span></p>
      <p v-if="m.stop && m.stoppedAt" class="mt-2 text-sm"><RouterLink :to="`/r/manufacturing.stop/${m.stop}`" class="font-medium text-brand hover:underline">Stopped for {{ howLong(m.stoppedAt) }}</RouterLink><span class="block break-words text-quiet">{{ REASONS[m.why ?? ''] ?? m.why }}</span></p>
      <p class="mt-2 text-sm" :class="minutes(m.lastAt) > 60 ? 'text-warning' : 'text-quiet'">Last heard {{ formatMoment(m.lastAt) }}</p>
    </li>
  </ul>
</template>
