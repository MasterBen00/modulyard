<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { useRoute } from 'vue-router'
import { get } from '../../core/api'
import { span } from './kit'

/** All events of a company that are on sale. */
interface Listed { id: string; name: string; category: string | null; startsAt: string; endsAt: string; place: string | null; picture: boolean; from: string | null; soldOut: boolean; cancelled: boolean }
const company = useRoute().params.company as string
const path = `/api/open/events/${company}`
const { data: page, error } = useQuery({ queryKey: ['open-events', path], queryFn: async () => { const p = await get<{ company: string; zone: string; note: string | null; events: Listed[] }>(path); document.title = `Events, ${p.company}`; return p }, retry: false })
const kinds = computed(() => [...new Set((page.value?.events ?? []).map((e) => e.category).filter((c): c is string => !!c))])
const kind = ref('')
const shown = computed(() => (page.value?.events ?? []).filter((e) => !kind.value || e.category === kind.value))
</script>

<template>
  <main class="mx-auto min-h-dvh w-full max-w-5xl space-y-6 px-4 py-8 text-sm sm:py-12">
    <div v-if="error" role="alert" class="panel p-6"><h1 class="text-lg font-semibold">We cannot find this page</h1><p class="mt-2 text-quiet">Please ask us for the right address.</p></div>
    <USkeleton v-else-if="!page" class="h-96 w-full rounded-xl" aria-label="Loading" />
    <template v-else>
      <header><p class="text-quiet">{{ page.company }}</p><h1 class="text-3xl font-semibold tracking-tight">What is on</h1><p v-if="page.note" class="mt-3 max-w-2xl text-base whitespace-pre-line">{{ page.note }}</p></header>
      <div v-if="kinds.length > 1" class="flex flex-wrap gap-2" role="group" aria-label="Show"><button v-for="k in ['', ...kinds]" :key="k" type="button" class="min-h-9 rounded-full border px-4" :class="kind === k ? 'border-brand bg-brand text-white dark:text-black' : 'border-line hover:border-brand'" :aria-pressed="kind === k" @click="kind = k">{{ k || 'All' }}</button></div>
      <p v-if="!page.events.length" class="panel p-6">There is nothing on sale at the moment. Please look again soon.</p>
      <ul v-else class="grid grid-cols-1 gap-5 sm:grid-cols-2 lg:grid-cols-3"><li v-for="e in shown" :key="e.id"><RouterLink :to="`/show/${company}/${e.id}`" class="panel group flex h-full flex-col overflow-hidden hover:border-brand">
        <img v-if="e.picture" :src="`${path}/show/${e.id}/picture`" alt="" loading="lazy" class="aspect-video w-full object-cover"><div class="flex flex-1 flex-col p-4"><p v-if="e.category" class="text-quiet">{{ e.category }}</p><h2 class="text-lg leading-snug font-semibold break-words group-hover:underline">{{ e.name }}</h2><p class="mt-2">{{ span(e.startsAt, e.endsAt, page.zone) }}</p><p v-if="e.place" class="text-quiet">{{ e.place }}</p><p class="mt-auto pt-3 font-medium">{{ e.cancelled ? 'Does not take place' : e.soldOut ? 'Sold out, with a waiting list' : e.from }}</p></div></RouterLink></li></ul>
    </template>
  </main>
</template>
