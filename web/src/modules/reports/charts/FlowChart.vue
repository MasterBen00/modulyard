<script setup lang="ts">
import { computed, ref } from 'vue'
import { show, type Field } from '../../../core/records/types'
import type { Result } from '../reports'
import { flow, parts, type Band } from './flow'

/** From the first group on the left to the second on the right. The width of a band is its amount. */
const props = defineProps<{ result: Result }>()
const made = computed(() => flow(props.result))
const kind = computed(() => props.result.columns[parts(props.result).amount]?.kind)
const text = (value: number) => show({ kind: kind.value } as Field, String(+value.toFixed(6)))
const chosen = ref<Band | null>(null)
</script>

<template>
  <p v-if="!made.bands.length" class="text-sm text-quiet">{{ parts(result).words.length < 2 ? 'This picture needs two groups: where it comes from and where it goes.' : 'Nothing in these days.' }}</p>
  <figure v-else class="text-sm">
    <figcaption class="mb-2 min-h-5 text-quiet" aria-live="polite">{{ chosen ? `${chosen.from} to ${chosen.to}: ${text(chosen.value)}` : 'Point at a band to read it. The table below has all the numbers.' }}</figcaption>
    <div class="grid h-96 grid-cols-[minmax(0,1fr)_minmax(6rem,2fr)_minmax(0,1fr)] gap-x-2">
      <ul v-for="(side, s) in [made.left, made.right]" :key="s" class="relative" :class="s ? 'order-3' : 'order-1 text-right'">
        <li v-for="n in side" :key="n.name" class="absolute w-full -translate-y-1/2 truncate leading-5" :style="{ top: `${n.label}%` }" :title="`${n.name}: ${text(n.value)}`">{{ n.name }} <span class="hidden text-quiet tabular-nums sm:inline">{{ text(n.value) }}</span></li>
      </ul>
      <svg viewBox="-3 0 106 100" preserveAspectRatio="none" class="order-2 h-full w-full overflow-visible" role="img" :aria-label="`${made.bands.length} flows`" @pointerleave="chosen = null">
        <path v-for="(b, i) in made.bands" :key="i" :d="b.path" class="flow" :class="chosen && (chosen === b ? 'flow-on' : 'flow-off')" @pointerenter="chosen = b" @click="chosen = b" />
        <rect v-for="n in made.left" :key="`l${n.name}`" x="-3" :y="n.top" width="2.4" :height="n.height" class="fill-brand" />
        <rect v-for="n in made.right" :key="`r${n.name}`" x="100.6" :y="n.top" width="2.4" :height="n.height" class="fill-brand" />
      </svg>
    </div>
    <p v-if="made.skipped" class="mt-2 text-quiet">Amounts below zero are left out of the picture: {{ made.skipped }}.</p>
  </figure>
</template>

<style scoped>
.flow { fill: var(--ui-primary); fill-opacity: 0.28; stroke: var(--ui-bg); stroke-width: 1; vector-effect: non-scaling-stroke; transition: fill-opacity 0.15s; }
.flow-on { fill-opacity: 0.65; }
.flow-off { fill-opacity: 0.12; }
</style>
