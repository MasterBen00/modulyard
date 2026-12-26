<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { get } from '../../core/api'
import { countOf, iconFor, type Watched } from './watches'

/** What needs attention today, from every module. Nothing is shown to people who may see none of it. */
const { data } = useQuery({ queryKey: ['list', 'morning'], queryFn: () => get<Watched[]>('/api/morning'), staleTime: 60_000 })
</script>

<template>
  <section v-if="data?.length" class="mb-8" aria-labelledby="attention">
    <h2 id="attention" class="mb-3 text-lg font-semibold">Needs attention</h2>
    <div class="panel divide-y divide-line">
      <details v-for="w in data" :key="w.key" class="group">
        <summary class="flex list-none items-center gap-3 px-4 py-3 text-sm hover:bg-raised/60">
          <span class="grid size-8 shrink-0 place-items-center rounded-lg" :class="w.kind === 'LATE' ? 'bg-bad/10 text-bad' : 'bg-brand/10 text-brand'"><UIcon :name="iconFor[w.kind]" class="size-4" /></span>
          <span class="min-w-0 flex-1 font-medium">{{ w.title }}</span>
          <span v-if="w.failed" class="text-quiet">Could not be checked</span>
          <UBadge v-else color="neutral" variant="outline" class="rounded-full bg-panel tabular-nums">{{ countOf(w) }}</UBadge>
          <UIcon name="i-lucide-chevron-down" class="size-4 text-quiet transition-transform group-open:rotate-180" />
        </summary>
        <div class="pr-4 pb-3 pl-15 text-sm"><p class="mb-2 text-quiet">{{ w.why }}</p>
          <ul class="space-y-1"><li v-for="(f, i) in w.findings" :key="i"><RouterLink :to="f.link" class="hover:text-brand hover:underline">{{ f.text }}</RouterLink></li></ul>
          <p v-if="w.count > w.findings.length" class="mt-1 text-quiet">and {{ w.count - w.findings.length }}{{ w.more ? ' or more' : '' }} others</p></div>
      </details>
    </div>
  </section>
</template>
