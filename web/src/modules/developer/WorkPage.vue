<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get } from '../../core/api'
import { formatMoment, formatNumber } from '../../core/format'
import PageHeader from '../../core/ui/PageHeader.vue'
import { hint, type Work } from './work'

const live = ref(true)
const { data, refetch } = useQuery({ queryKey: ['developer-work'], queryFn: () => get<{ on: boolean; works: Work[] }>('/api/developer/work'), refetchInterval: () => (live.value ? 2000 : false) })
const kind = ref('')
const search = ref('')
const shown = computed(() => (data.value?.works ?? []).filter((w) => (!kind.value || (kind.value === 'BAD' ? !w.good : kind.value === 'SLOW' ? w.ms >= 300 : w.kind === kind.value)) && w.name.toLowerCase().includes(search.value.trim().toLowerCase())))
const chosen = ref<Work | null>(null)
function choose(work: Work) {
  chosen.value = work
  live.value = false
}
const ms = (value: number) => `${formatNumber(value, value < 10 ? 1 : 0)} ms`
const slowest = computed(() => [...(chosen.value?.queries ?? [])].sort((a, b) => b.ms - a.ms))
</script>

<template>
  <PageHeader title="Live work" note="What the last requests and jobs of your company did. It is kept in memory only, without any values.">
    <UButton color="neutral" variant="outline" :icon="live ? 'i-lucide-pause' : 'i-lucide-play'" @click="live = !live">{{ live ? 'Hold' : 'Go on' }}</UButton>
    <UButton color="neutral" variant="outline" icon="i-lucide-refresh-cw" @click="refetch()">Look again</UButton>
  </PageHeader>
  <UAlert v-if="data && !data.on" color="warning" variant="subtle" icon="i-lucide-triangle-alert" title="This is turned off here" description="It is for the computer where the app is built. Set MODULYARD_DEVELOPER to true for the backend, and start it again." />
  <div v-else class="grid gap-6 xl:grid-cols-2 xl:items-start">
    <section class="panel min-w-0" aria-label="Work">
      <div class="flex flex-wrap gap-2 border-b border-line p-4">
        <input v-model="search" type="search" class="input min-w-40 flex-1" placeholder="Search" aria-label="Search the work" />
        <select v-model="kind" class="input w-auto" aria-label="Which"><option value="">Everything</option><option value="REQUEST">Requests</option><option value="JOB">Jobs</option><option value="SLOW">Slow, 300 ms or more</option><option value="BAD">Went wrong</option></select>
      </div>
      <ul class="max-h-[70vh] divide-y divide-line overflow-y-auto text-sm">
        <li v-for="w in shown" :key="w.id">
          <button type="button" class="flex w-full items-start gap-3 px-4 py-2.5 text-left hover:bg-raised" :class="chosen?.id === w.id && 'bg-raised'" :aria-pressed="chosen?.id === w.id" @click="choose(w)">
            <UBadge :color="w.good ? 'neutral' : 'error'" variant="subtle" class="shrink-0">{{ w.kind === 'JOB' ? (w.good ? 'Job' : 'Job failed') : w.result }}</UBadge>
            <span class="min-w-0 flex-1 break-all">{{ w.name }}<span v-if="hint(w)" class="mt-0.5 block text-xs text-warning">{{ hint(w) }}</span></span>
            <span class="shrink-0 text-right tabular-nums">{{ ms(w.ms) }}<span class="block text-xs text-quiet">{{ w.queryCount }} queries</span></span>
          </button>
        </li>
        <li v-if="data && !shown.length" class="p-6 text-center text-quiet">Nothing yet. Use the app in another tab.</li>
      </ul>
    </section>
    <section v-if="chosen" class="panel min-w-0 space-y-6 p-5 sm:p-6" aria-label="Details">
      <div>
        <h2 class="font-semibold break-all">{{ chosen.name }}</h2>
        <p class="mt-1 text-sm text-quiet">{{ formatMoment(chosen.at) }}. {{ ms(chosen.ms) }}, of which {{ ms(chosen.queryMs) }} in the database.</p>
        <p v-if="hint(chosen)" class="mt-1 text-sm text-warning">{{ hint(chosen) }}</p>
      </div>
      <div v-if="chosen.events.length">
        <h3 class="text-sm font-medium">Events</h3>
        <p class="mt-2 flex flex-wrap gap-1.5"><UBadge v-for="(e, i) in chosen.events" :key="i" color="neutral" variant="subtle">{{ e }}</UBadge></p>
      </div>
      <div v-if="chosen.checks.length">
        <h3 class="text-sm font-medium">Permissions it asked for</h3>
        <p class="mt-2 flex flex-wrap gap-1.5"><UBadge v-for="c in chosen.checks" :key="c.permission" :color="c.allowed ? 'neutral' : 'error'" variant="subtle">{{ c.permission }}{{ c.allowed ? '' : ': no' }}</UBadge></p>
      </div>
      <div v-if="slowest.length">
        <h3 class="text-sm font-medium">Queries, the slowest first</h3>
        <ul class="mt-2 space-y-3">
          <li v-for="q in slowest" :key="q.sql">
            <p class="text-xs text-quiet tabular-nums">{{ ms(q.ms) }}, {{ q.times === 1 ? 'once' : `${q.times} times` }}, {{ q.rows === 1 ? '1 row' : `${q.rows} rows` }}</p>
            <pre class="mt-1 max-h-60 overflow-auto rounded-lg border border-line bg-raised p-3 text-xs" tabindex="0"><code>{{ q.sql }}</code></pre>
          </li>
        </ul>
      </div>
    </section>
  </div>
</template>
