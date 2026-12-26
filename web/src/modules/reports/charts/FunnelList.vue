<script setup lang="ts">
import { computed } from 'vue'
import { formatNumber } from '../../../core/format'
import { show, type Field } from '../../../core/records/types'
import type { Result } from '../reports'
import { funnel } from './funnel'

/** The steps of a report from top to bottom. Each one also counts what got further, so a bar never grows. */
const props = defineProps<{ result: Result; most?: number }>()
const column = computed(() => props.result.columns.findIndex((c, i) => i > 0 && (c.kind === 'MONEY' || c.kind === 'DECIMAL')))
const steps = computed(() => (column.value < 0 ? [] : funnel(props.result.rows.filter((r) => r.look === 'NORMAL').map((r) => ({ name: String(r.values[0] ?? 'None'), value: Number(r.values[column.value] ?? 0), link: r.link })))))
const text = (value: number) => show({ kind: props.result.columns[column.value]?.kind } as Field, String(value)) || '0'
</script>

<template>
  <p v-if="!steps.length" class="text-sm text-quiet">Nothing in these days.</p>
  <div v-else>
    <ol class="space-y-1 text-sm" :aria-label="`${result.columns[column]!.title}, step by step`">
      <li v-for="(s, i) in steps.slice(0, most ?? 12)" :key="i">
        <p v-if="s.kept !== null" class="py-0.5 text-center text-quiet">{{ formatNumber(s.kept) }}% went on</p>
        <component :is="s.link ? 'RouterLink' : 'div'" :to="s.link ?? undefined" class="group block">
          <span class="mx-auto block h-9 rounded-md bg-brand" :style="{ width: `${Math.max(1, s.share)}%` }" />
          <span class="mt-1 flex justify-between gap-3"><span class="truncate group-hover:text-brand">{{ s.name }}</span><span class="shrink-0 tabular-nums"><span class="font-medium">{{ text(s.reached) }}</span><span class="text-quiet"> ({{ text(s.value) }} here now)</span></span></span>
        </component>
      </li>
    </ol>
  </div>
</template>
