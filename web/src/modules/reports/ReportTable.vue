<script setup lang="ts">
import { computed } from 'vue'
import { formatMoment } from '../../core/format'
import { show, type Field } from '../../core/records/types'
import ShowMore from '../../core/ui/ShowMore.vue'
import { useFirst } from '../../core/ui/first'
import type { Result } from './reports'

const props = defineProps<{ result: Result; cut?: boolean; madeAt?: string; small?: boolean }>()
const number = (kind: string) => kind === 'MONEY' || kind === 'DECIMAL'
const text = (kind: string, value: unknown) => show({ kind } as Field, value)
// The totals at the end stay in sight, however long the report is.
const end = computed(() => props.result.rows.findLastIndex((r) => r.look === 'NORMAL') + 1)
const { shown, left, more } = useFirst(() => props.result.rows.slice(0, end.value), 200, () => props.result)
const rows = computed(() => (props.small ? props.result.rows.slice(0, 50) : [...shown.value, ...props.result.rows.slice(end.value)]))
</script>

<template>
  <UAlert v-if="result.problem" class="mb-4" color="error" variant="subtle" icon="i-lucide-triangle-alert" :description="result.problem" />
  <p v-if="result.note && !small" class="mb-3 text-sm text-quiet">{{ result.note }}</p>
  <p v-if="cut" class="mb-3 text-sm text-quiet">Only the first rows are shown. The Excel file has all of them.</p>
  <p v-if="!result.rows.some((r) => r.look === 'NORMAL') && small" class="text-sm text-quiet">Nothing here now.</p>
  <div v-else :class="small ? 'h-full overflow-auto' : 'panel overflow-x-auto'" :tabindex="small ? 0 : undefined">
    <table class="table" :class="small && '[&_td]:px-2! [&_td]:py-1.5! [&_th]:px-2! [&_th]:py-1.5!'">
      <thead :class="small && 'sticky top-0 bg-panel!'"><tr><th v-for="(c, i) in result.columns" :key="i" scope="col" :class="number(c.kind) && 'text-right'">{{ c.title }}</th></tr></thead>
      <tbody>
        <tr v-for="(row, i) in rows" :key="i" :class="[row.look !== 'NORMAL' && 'font-semibold', row.look === 'TOTAL' && 'bg-raised/40', row.link && 'hover:bg-raised/50']">
          <td v-for="(c, j) in result.columns" :key="j" :class="number(c.kind) ? 'text-right whitespace-nowrap tabular-nums' : c.kind === 'DATE' && 'whitespace-nowrap'" :style="j === 0 && row.indent ? { paddingLeft: `${1 + row.indent * 1.25}rem` } : undefined">
            <RouterLink v-if="row.link && row.values[j] !== null && row.values[j] !== undefined && (j < 2 || number(c.kind))" :to="row.link" class="hover:text-brand hover:underline" :class="j === 0 && 'link'">{{ text(c.kind, row.values[j]) }}</RouterLink>
            <template v-else>{{ text(c.kind, row.values[j]) }}</template>
          </td>
        </tr>
      </tbody>
    </table>
    <ShowMore v-if="!small" :left @more="more" />
  </div>
  <p v-if="!result.rows.some((r) => r.look === 'NORMAL') && !small" class="mt-3 text-sm text-quiet">There is nothing for this choice.</p>
  <p v-if="madeAt && !small" class="mt-3 text-sm text-quiet">Last updated {{ formatMoment(madeAt) }}.</p>
</template>
