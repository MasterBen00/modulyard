<script setup lang="ts">
import { usePageTitle } from '../../core/ui/title'
import { useQuery } from '@tanstack/vue-query'
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { get } from '../../core/api'

/** For a screen on the wall. Everybody in the room reads it. */
interface Waiting { id: string; number: string; name: string; service: string; place: string | null; arrivedAt: string; startsAt: string; calledAt: string | null }
const { data, error } = useQuery({ queryKey: ['bookings', 'waiting-room'], queryFn: () => get<{ company: string; waiting: Waiting[] }>('/api/bookings/waiting-room'), refetchInterval: 5000, refetchIntervalInBackground: true })
const called = computed(() => data.value?.waiting.filter((w) => w.calledAt).slice(0, 4) ?? [])
const others = computed(() => data.value?.waiting.filter((w) => !w.calledAt).sort((a, b) => a.startsAt.localeCompare(b.startsAt)) ?? [])
const time = (moment: string | Date) => new Intl.DateTimeFormat('en-GB', { timeStyle: 'short' }).format(new Date(moment))
const now = ref(new Date())
// Somebody called in the last minute stands out.
const fresh = (w: Waiting) => now.value.getTime() - new Date(w.calledAt!).getTime() < 60_000
let clock: number | undefined
let awake: WakeLockSentinel | null = null
const keepOn = async () => { if (document.visibilityState === 'visible') awake = await navigator.wakeLock?.request('screen').catch(() => null) ?? null }
onMounted(() => { clock = window.setInterval(() => (now.value = new Date()), 5000); void keepOn(); document.addEventListener('visibilitychange', keepOn) })
onBeforeUnmount(() => { window.clearInterval(clock); document.removeEventListener('visibilitychange', keepOn); void awake?.release() })
usePageTitle(() => 'Waiting room')
</script>

<template>
  <main class="min-h-dvh p-5 sm:p-8 lg:p-10">
    <header class="mb-6 flex flex-wrap items-baseline justify-between gap-3">
      <h1 class="text-2xl font-semibold tracking-tight lg:text-4xl">{{ data?.company ?? 'Waiting room' }}</h1>
      <p class="text-2xl tabular-nums text-quiet lg:text-4xl">{{ time(now) }}</p>
    </header>
    <p v-if="error" role="alert" class="mb-6 text-bad">{{ error.message }}</p>
    <div class="grid gap-6 lg:grid-cols-[3fr_2fr]">
      <section aria-label="Please come in" aria-live="polite">
        <h2 class="mb-3 text-lg font-medium text-quiet lg:text-2xl">Please come in</h2>
        <p v-if="!called.length" class="panel p-6 text-lg text-quiet">Nobody is called at the moment.</p>
        <ul v-else class="space-y-4">
          <li v-for="w in called" :key="w.id" class="panel flex flex-wrap items-center justify-between gap-x-6 gap-y-2 p-6" :class="fresh(w) && 'border-brand ring-2 ring-brand'">
            <span class="min-w-0"><span class="block text-3xl font-semibold break-words lg:text-5xl">{{ w.name }}</span><span class="text-lg text-quiet lg:text-xl">{{ w.number }}</span></span>
            <span v-if="w.place" class="text-2xl font-medium break-words lg:text-4xl">{{ w.place }}</span>
          </li>
        </ul>
      </section>
      <section aria-label="Waiting">
        <h2 class="mb-3 text-lg font-medium text-quiet lg:text-2xl">Waiting</h2>
        <p v-if="!others.length" class="panel p-6 text-lg text-quiet">Nobody is waiting.</p>
        <ul v-else class="panel divide-y divide-line px-6 text-lg lg:text-2xl"><li v-for="w in others" :key="w.id" class="flex justify-between gap-4 py-3"><span class="min-w-0 break-words">{{ w.name }}</span><span class="shrink-0 tabular-nums text-quiet">{{ time(w.startsAt) }}</span></li></ul>
      </section>
    </div>
  </main>
</template>
