<script setup lang="ts">
import { computed, ref } from 'vue'
import { show, type Field } from '../../../core/records/types'
import type { Result } from '../reports'
import { byCountry } from './flow'
import { dots, land, shapes } from './world'

/** Amounts by country. The darker, the more. */
const props = defineProps<{ result: Result }>()
const made = computed(() => byCountry(props.result, [...Object.keys(shapes), ...Object.keys(dots)]))
const most = computed(() => Math.max(0, ...made.value.values.values()))
const names = new Intl.DisplayNames('en', { type: 'region' })
const text = (value: number) => show({ kind: made.value.kind } as Field, String(+value.toFixed(6))) || '0'
const colour = (code: string) => {
  const value = made.value.values.get(code) ?? 0
  return value > 0 ? `color-mix(in oklab, var(--ui-primary) ${Math.round(25 + (value / most.value) * 75)}%, var(--ui-bg))` : 'var(--ui-bg-accented)'
}
const chosen = ref<string | null>(null)
const say = computed(() => (chosen.value ? `${names.of(chosen.value)}: ${text(made.value.values.get(chosen.value) ?? 0)}` : ''))
</script>

<template>
  <figure class="text-sm">
    <figcaption class="mb-2 min-h-5 text-quiet" aria-live="polite">{{ say || (made.values.size ? `${made.title} by country. Point at one to read it.` : 'No country was found in this report. It needs a column with countries.') }}</figcaption>
    <svg viewBox="0 0 960 460" class="h-auto w-full" role="img" :aria-label="`Map of ${made.values.size} countries`" @pointerleave="chosen = null">
      <path v-for="(d, i) in land" :key="i" :d="d" style="fill: var(--ui-bg-accented)" />
      <path v-for="(d, code) in shapes" :key="code" :d="d" :style="{ fill: colour(code), stroke: 'var(--ui-bg)' }" :stroke-width="chosen === code ? 1.6 : 0.5" @pointerenter="chosen = code" @click="chosen = code" />
      <template v-for="(at, code) in dots" :key="code"><circle v-if="made.values.get(code)" :cx="at[0]" :cy="at[1]" r="5" :style="{ fill: colour(code), stroke: 'var(--ui-bg)' }" stroke-width="1.5" @pointerenter="chosen = code" @click="chosen = code" /></template>
    </svg>
    <div v-if="made.values.size" class="mt-2 flex items-center gap-2 text-quiet"><span>Less</span><span class="h-2 w-28 rounded-sm" style="background: linear-gradient(to right, color-mix(in oklab, var(--ui-primary) 25%, var(--ui-bg)), var(--ui-primary))" /><span>{{ text(most) }}</span></div>
    <p v-if="made.unknown" class="mt-1 text-quiet">Without a known country: {{ text(made.unknown) }}</p>
  </figure>
</template>
