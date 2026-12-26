<script setup lang="ts">
import { computed } from 'vue'
import { show, type Field } from '../../../core/records/types'
import type { Result } from '../reports'
import { grid } from './flow'

/** Amounts in rows and columns. The darker, the more. */
const props = defineProps<{ result: Result; most?: number }>()
const made = computed(() => grid(props.result))
const rows = computed(() => made.value.rows.slice(0, props.most ?? 40))
</script>

<template>
  <p v-if="!rows.length || !made.columns.length" class="text-sm text-quiet">Nothing in these days.</p>
  <div v-else class="overflow-x-auto text-sm" tabindex="0" role="group" aria-label="Shaded table">
    <table class="border-separate border-spacing-0.5">
      <thead><tr><td /><th v-for="(c, i) in made.columns" :key="i" scope="col" class="max-w-28 px-2 pb-1 text-right align-bottom font-medium text-quiet">{{ c.title }}</th></tr></thead>
      <tbody>
        <tr v-for="(r, i) in rows" :key="i">
          <th scope="row" class="max-w-48 truncate pr-3 text-left font-medium">{{ r.name }}</th>
          <td v-for="(c, j) in r.cells" :key="j" class="h-8 min-w-14 rounded-sm px-2 text-right tabular-nums" :style="{ background: c.share ? `color-mix(in oklab, var(--ui-primary) ${Math.round(6 + c.share * 49)}%, var(--ui-bg))` : undefined }">{{ c.value === null ? '' : show({ kind: made.columns[j]!.kind } as Field, c.value) }}</td>
        </tr>
      </tbody>
    </table>
    <p v-if="made.rows.length > rows.length" class="mt-2 text-quiet">and {{ made.rows.length - rows.length }} more</p>
  </div>
</template>
