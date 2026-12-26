<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { ref } from 'vue'
import { useRoute } from 'vue-router'
import { get, post } from '../../core/api'
import { attempt } from '../../core/ui/toast'
import { momentIn } from './meeting'

/** The visitor's own page of one agreed meeting. */
interface Meeting { company: string; title: string; at: string; minutes: number; place: string | null; with: string[]; calledOff: boolean; over: boolean }
const base = `/api/open/crm/meeting/${encodeURIComponent(useRoute().params.token as string)}`
const { data, error, refetch } = useQuery({ queryKey: ['open', base], queryFn: () => get<Meeting>(base), retry: false })
const zone = Intl.DateTimeFormat().resolvedOptions().timeZone
const sure = ref(false)
const busy = ref(false)
async function off() {
  busy.value = true
  await attempt(() => post(`${base}/off`), 'The meeting is called off')
  busy.value = false
  await refetch()
}
</script>

<template>
  <main class="mx-auto min-h-dvh w-full max-w-lg px-4 py-8 sm:py-14">
    <div v-if="error" role="alert" class="panel p-6"><h1 class="text-lg font-semibold">This meeting was not found</h1><p class="mt-2 text-sm text-quiet">Use the link in the newest email about it.</p></div>
    <USkeleton v-else-if="!data" class="h-64 w-full rounded-xl" aria-label="Loading" />
    <div v-else class="panel space-y-4 p-6 text-sm">
      <div><p class="text-quiet">{{ data.company }}</p><h1 class="text-xl font-semibold break-words">{{ data.title }}</h1></div>
      <p class="font-medium" :class="data.calledOff && 'line-through'">{{ momentIn(data.at, zone) }}</p>
      <p class="text-quiet">{{ data.minutes }} minutes<template v-if="data.with.length"> with {{ data.with.join(', ') }}</template>. Times are shown for {{ zone.replaceAll('_', ' ') }}.</p>
      <p v-if="data.place" class="break-words">{{ data.place }}</p>
      <p v-if="data.calledOff" role="status">This meeting was called off.</p>
      <p v-else-if="data.over" role="status">This time is over.</p>
      <div v-else-if="!sure" class="flex flex-wrap gap-2">
        <UButton icon="i-lucide-calendar-plus" external :to="`${base}/meeting.ics`">Put it in my calendar</UButton>
        <UButton color="neutral" variant="outline" @click="sure = true">Call it off</UButton>
      </div>
      <div v-else><p class="mb-3">Call off this meeting?</p><div class="flex flex-wrap gap-2"><UButton color="error" :loading="busy" @click="off">Yes, call it off</UButton><UButton color="neutral" variant="outline" @click="sure = false">Keep it</UButton></div></div>
    </div>
  </main>
</template>
