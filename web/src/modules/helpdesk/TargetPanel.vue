<script setup lang="ts">
import { formatMoment } from '../../core/format'
import { inWords, status, there, week, type Clock } from './clock'

defineProps<{ clocks: Clock[] }>()
const looks = { good: 'text-success', bad: 'text-bad', soon: 'text-warning', plain: '' }
</script>

<template>
  <section class="panel divide-y divide-line text-sm" aria-label="Targets">
    <div v-for="(c, i) in clocks" :key="i" class="p-5">
      <h2 class="text-quiet">{{ c.kind === 'SOLUTION' ? 'Solution' : 'First reply' }}</h2>
      <p class="text-base font-semibold" :class="looks[status(c).look]">{{ status(c).text }}</p>
      <p v-if="!c.stoppedAt && !c.paused" class="text-quiet">{{ c.leftMinutes < 0 ? 'Was due' : 'By' }} {{ formatMoment(c.dueAt) }}</p>
      <details class="mt-2">
        <summary class="link w-fit">Why?</summary>
        <div class="mt-2 space-y-3">
          <p>“{{ c.plan }}” gives {{ inWords(c.targetMinutes) }} of working time. {{ inWords(c.usedMinutes) }} used{{ c.stoppedAt ? '' : ' so far' }}.</p>
          <div><h3 class="font-medium">Working hours in {{ c.zone.replaceAll('_', ' ') }}</h3><ul class="text-quiet"><li v-for="w in week(c.hours)" :key="w">{{ w }}</li></ul></div>
          <div>
            <h3 class="font-medium">How it was counted</h3>
            <p v-if="!c.parts.length" class="text-quiet">Nothing yet. All of it was outside working hours.</p>
            <ul v-else class="mt-1 max-h-64 space-y-1.5 overflow-y-auto">
              <li v-for="(p, n) in c.parts" :key="n" class="flex justify-between gap-3"><span class="text-quiet">{{ there(p.from, c.zone) }} to {{ there(p.to, c.zone) }}</span><span class="shrink-0 text-right" :class="p.reason && 'max-w-32 text-quiet'">{{ p.reason ?? inWords(p.counted / 60) }}</span></li>
            </ul>
            <p v-if="c.parts.length" class="mt-2 text-quiet">Times that are not listed are outside working hours.</p>
          </div>
        </div>
      </details>
    </div>
  </section>
</template>
