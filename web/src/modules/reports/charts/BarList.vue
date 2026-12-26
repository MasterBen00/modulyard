<script setup lang="ts">
import { computed } from 'vue'
import { show, type Field } from '../../../core/records/types'
import type { Result } from '../reports'

/** The first amount of a report as bars, largest first. The rest is counted in the last line, so nothing is hidden. */
const props = defineProps<{ result: Result; most?: number }>()
const column = computed(() => props.result.columns.findIndex((c, i) => i > 0 && c.kind === 'MONEY') + 1 || props.result.columns.findIndex((c, i) => i > 0 && c.kind === 'DECIMAL') + 1)
const rows = computed(() => props.result.rows.filter((r) => r.look === 'NORMAL').map((r) => ({ name: String(r.values[0] ?? 'None'), value: Number(r.values[column.value - 1] ?? 0), text: r.values[column.value - 1], link: r.link })).sort((a, b) => b.value - a.value))
const shown = computed(() => rows.value.slice(0, props.most ?? 6))
const rest = computed(() => rows.value.slice(shown.value.length))
const largest = computed(() => Math.max(...rows.value.map((r) => Math.abs(r.value)), 1))
const text = (value: unknown) => show({ kind: props.result.columns[column.value - 1]?.kind } as Field, value) || '0'
</script>

<template>
  <p v-if="!column || !rows.length" class="text-sm text-quiet">Nothing in these days.</p>
  <ul v-else class="space-y-2.5 text-sm" :aria-label="result.columns[column - 1]!.title">
    <li v-for="(r, i) in shown" :key="i">
      <component :is="r.link ? 'RouterLink' : 'div'" :to="r.link ?? undefined" class="group block rounded-md">
        <span class="mb-1 flex justify-between gap-3"><span class="truncate group-hover:text-brand">{{ r.name }}</span><span class="font-medium tabular-nums">{{ text(r.text) }}</span></span>
        <span class="block h-2 rounded-r-sm" :class="r.value < 0 ? 'bg-(--ui-border-inverted)/35' : 'bg-brand'" :style="{ width: `${Math.max(0.5, (Math.abs(r.value) / largest) * 100)}%` }" />
      </component>
    </li>
    <li v-if="rest.length" class="text-quiet">and {{ rest.length }} more</li>
  </ul>
</template>
