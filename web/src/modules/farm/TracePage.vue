<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { useRoute } from 'vue-router'
import { get } from '../../core/api'
import { DONE, ICONS, longDay } from './kit'

/** What a buyer sees after scanning the code on a box: where it grew and what was done. */
interface Page { company: string; note: string | null; crop: string; variety: string | null; about: string | null; photo: boolean; field: string | null; organic: boolean; sownOn: string | null; day: string; bestBefore: string | null; number: string; waited: boolean | null; steps: { day: string; kind: string }[] }
const route = useRoute()
const path = `/api/open/farm/${route.params.company as string}/${route.params.key as string}`
const { data: p, error } = useQuery({ queryKey: ['open-farm', path], retry: false, queryFn: async () => { const x = await get<Page>(path); document.title = `${x.crop}, ${x.company}`; return x } })
</script>

<template>
  <main class="mx-auto min-h-dvh w-full max-w-2xl space-y-6 px-4 py-8 text-sm sm:py-12">
    <div v-if="error && !p" role="alert" class="panel p-6"><h1 class="text-lg font-semibold">We cannot find this harvest</h1><p class="mt-2 text-quiet">The code may be old, or the farm has closed its pages.</p></div>
    <USkeleton v-else-if="!p" class="h-96 w-full rounded-xl" aria-label="Loading" />
    <template v-else>
      <header><p class="text-quiet">{{ p.company }}</p><h1 class="text-3xl font-semibold tracking-tight break-words">{{ p.crop }}</h1><p v-if="p.variety" class="mt-1 text-base">{{ p.variety }}</p></header>
      <img v-if="p.photo" :src="`${path}/photo`" :alt="p.crop" class="max-h-96 w-full rounded-xl border border-line object-cover">
      <section class="panel p-5" aria-label="Where it comes from"><dl class="grid grid-cols-[auto_1fr] gap-x-6 gap-y-2 text-base"><template v-if="p.field"><dt class="text-quiet">Grew on</dt><dd class="break-words">{{ p.field }}</dd></template><template v-if="p.sownOn"><dt class="text-quiet">Sown</dt><dd>{{ longDay(p.sownOn) }}</dd></template><dt class="text-quiet">Harvested</dt><dd>{{ longDay(p.day) }}</dd><template v-if="p.bestBefore"><dt class="text-quiet">Best before</dt><dd>{{ longDay(p.bestBefore) }}</dd></template><dt class="text-quiet">Batch</dt><dd>{{ p.number }}</dd></dl><p v-if="p.organic" class="mt-3 border-t border-line pt-3">The farm marks this field as organic.</p><p v-if="p.waited" class="mt-3 border-t border-line pt-3">All waiting times after protecting the plants were kept.</p></section>
      <section v-if="p.steps.length" class="panel p-5" aria-label="What was done"><h2 class="text-base font-semibold">What was done</h2><ol class="mt-3 space-y-3"><li v-for="(s, i) in p.steps" :key="i" class="flex items-start gap-3"><UIcon :name="ICONS[s.kind] ?? 'i-lucide-leaf'" class="mt-0.5 size-5 shrink-0 text-brand" /><span>{{ DONE[s.kind] }}<span class="block text-quiet">{{ longDay(s.day) }}</span></span></li></ol></section>
      <section v-if="p.about || p.note" class="space-y-3 text-base" aria-label="About"><p v-if="p.about" class="whitespace-pre-line">{{ p.about }}</p><p v-if="p.note" class="whitespace-pre-line">{{ p.note }}</p></section>
    </template>
  </main>
</template>
