<script setup lang="ts">
import { computed } from 'vue'
import { attempt } from '../../core/ui/toast'
import { useFirstSteps } from './steps'

/** On the home page of a new company, until the owner has done or hidden it. */
const { all, done, hidden, hide } = useFirstSteps()
const next = computed(() => all.value.filter((s) => !s.done).slice(0, 3))
</script>

<template>
  <section v-if="all.length && !hidden && next.length" class="panel mb-8 p-5" aria-labelledby="first-steps">
    <div class="flex flex-wrap items-start justify-between gap-3">
      <div><h2 id="first-steps" class="text-lg font-semibold">First steps</h2><p class="text-sm text-quiet">{{ done }} of {{ all.length }} done. They tick themselves when you have done them.</p></div>
      <div class="flex gap-2"><UButton size="sm" color="neutral" variant="ghost" @click="attempt(() => hide(true), 'Hidden. You find it under Settings, First steps.')">Hide</UButton><UButton size="sm" color="neutral" variant="outline" to="/first-steps">See all</UButton></div>
    </div>
    <div class="mt-3 h-1.5 overflow-hidden rounded-full bg-raised" role="progressbar" aria-label="First steps done" :aria-valuenow="done" aria-valuemin="0" :aria-valuemax="all.length"><div class="h-full rounded-full bg-brand" :style="{ width: `${(done / all.length) * 100}%` }" /></div>
    <ul class="mt-4 grid gap-3 sm:grid-cols-3">
      <li v-for="s in next" :key="s.key"><RouterLink :to="s.to" class="flex h-full items-start gap-3 rounded-lg border border-line p-3 text-sm hover:border-brand hover:bg-raised"><span class="min-w-0 flex-1"><strong class="block font-medium">{{ s.title }}</strong><span class="text-quiet">{{ s.text }}</span></span><UIcon name="i-lucide-arrow-right" class="mt-0.5 size-4 shrink-0 text-brand" /></RouterLink></li>
    </ul>
  </section>
</template>
