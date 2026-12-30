<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { useRoute } from 'vue-router'
import { get } from '../../core/api'
import GiveForm from './GiveForm.vue'
import GoalBar from './GoalBar.vue'
import { day, type Giving } from './kit'

/** All open appeals of a charity, and giving for whatever is needed most. */
interface Listed { id: string; name: string; text: string | null; raised: string; goal: string | null; endsOn: string | null; picture: boolean }
const company = useRoute().params.company as string
const path = `/api/open/charity/${company}`
const { data: p, error } = useQuery({ queryKey: ['open-charity', path], retry: false, queryFn: async () => { const x = await get<{ company: string; currency: string; note: string | null; appeals: Listed[]; giving: Giving; shifts: boolean; help: boolean }>(path); document.title = `Give, ${x.company}`; return x } })
</script>

<template>
  <main class="mx-auto min-h-dvh w-full max-w-5xl px-4 py-8 text-sm sm:py-12">
    <div v-if="error && !p" role="alert" class="panel p-6"><h1 class="text-lg font-semibold">We cannot find this page</h1><p class="mt-2 text-quiet">Please ask us for the right address.</p></div>
    <USkeleton v-else-if="!p" class="h-96 w-full rounded-xl" aria-label="Loading" />
    <template v-else>
      <header><p class="text-quiet">{{ p.company }}</p><h1 class="text-3xl font-semibold tracking-tight">Help us help</h1><p v-if="p.note" class="mt-3 max-w-2xl text-base whitespace-pre-line">{{ p.note }}</p><p v-if="p.shifts || p.help" class="mt-3 flex flex-wrap gap-x-5 gap-y-1"><RouterLink v-if="p.shifts" :to="`/helping/${company}`" class="link">Give some of your time</RouterLink><RouterLink v-if="p.help" :to="`/ask-for-help/${company}`" class="link">Ask us for help</RouterLink></p></header>
      <div class="mt-6 grid grid-cols-1 items-start gap-6 lg:grid-cols-[minmax(0,1fr)_24rem]">
        <ul v-if="p.appeals.length" class="grid grid-cols-1 gap-5" :class="p.appeals.length > 1 && 'sm:grid-cols-2'"><li v-for="a in p.appeals" :key="a.id"><RouterLink :to="`/give/${company}/${a.id}`" class="panel group flex h-full flex-col overflow-hidden hover:border-brand"><img v-if="a.picture" :src="`${path}/appeal/${a.id}/picture`" alt="" loading="lazy" class="aspect-video w-full object-cover"><div class="flex flex-1 flex-col p-4"><h2 class="text-lg leading-snug font-semibold break-words group-hover:underline">{{ a.name }}</h2><p v-if="a.text" class="mt-1">{{ a.text }}</p><div class="mt-auto pt-4"><GoalBar :raised="a.raised" :goal="a.goal" :currency="p.currency" /><p v-if="a.endsOn" class="mt-1 text-quiet">Until {{ day(a.endsOn) }}</p></div></div></RouterLink></li></ul>
        <p v-else class="panel p-5">Your gift goes where it is needed most.</p>
        <GiveForm :company :name="p.company" :currency="p.currency" :giving="p.giving" />
      </div>
    </template>
  </main>
</template>
