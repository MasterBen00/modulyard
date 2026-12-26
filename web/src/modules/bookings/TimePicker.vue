<script setup lang="ts">
import { keepPreviousData, useQuery } from '@tanstack/vue-query'
import { computed, ref, watch } from 'vue'
import { addDays, dayText, longDay, zoneName, type ClassDate, type Free } from './times'

/** Free times, a week at a time, or the dates of a class. Used by customers and at the desk. */
const props = defineProps<{ name: string; load: (from: string) => Promise<Free>; start: string; people?: number; isClass?: boolean; busy?: boolean }>()
const emit = defineEmits<{ pick: [date: string, time: string]; session: [session: ClassDate]; full: [session: ClassDate] }>()

const from = ref(props.start)
const { data, error, isFetching } = useQuery({ queryKey: computed(() => ['bookings', 'free', props.name, from.value]), queryFn: () => props.load(from.value), placeholderData: keepPreviousData, staleTime: 0, refetchOnWindowFocus: true })
const day = ref('')
// Opens at the first day that has a free time.
watch(data, (d) => {
  if (!d || d.days.some((x) => x.date === day.value && x.times.length)) return
  day.value = (d.days.find((x) => x.times.length) ?? d.days[0])?.date ?? ''
}, { immediate: true })
const times = computed(() => data.value?.days.find((d) => d.date === day.value)?.times ?? [])
const parts = computed(() => [
  { title: 'Morning', times: times.value.filter((t) => t < '12:00') }, { title: 'Afternoon', times: times.value.filter((t) => t >= '12:00' && t < '17:00') }, { title: 'Evening', times: times.value.filter((t) => t >= '17:00') },
].filter((p) => p.times.length))
const first = computed(() => data.value?.first ?? props.start)
const go = (weeks: number) => { const next = addDays(from.value, weeks * 7); from.value = next < first.value ? first.value : next }
const room = (s: ClassDate) => s.left >= (props.people ?? 1)
</script>

<template>
  <p v-if="error" role="alert" class="text-sm text-bad">{{ error.message }}</p>
  <USkeleton v-else-if="!data" class="h-56 w-full rounded-xl" aria-label="Loading" />
  <ul v-else-if="isClass" class="divide-y divide-line">
    <li v-for="s in data.sessions" :key="s.id" class="flex flex-wrap items-center justify-between gap-x-4 gap-y-2 py-3">
      <span class="min-w-0"><span class="block font-medium">{{ longDay(s.date) }}, {{ s.time }}</span><span class="text-sm text-quiet">{{ s.left ? `${s.left} of ${s.capacity} places free` : 'Full' }}</span></span>
      <UButton v-if="room(s)" :disabled="busy" :aria-label="`Choose ${longDay(s.date)}, ${s.time}`" @click="emit('session', s)">Choose</UButton>
      <UButton v-else color="neutral" variant="outline" :aria-label="`Waiting list for ${longDay(s.date)}, ${s.time}`" @click="emit('full', s)">Waiting list</UButton>
    </li>
    <li v-if="!data.sessions.length" class="py-3 text-quiet">No dates are planned at the moment.</li>
  </ul>
  <div v-else :aria-busy="isFetching">
    <div class="mb-3 flex items-center gap-2">
      <p class="mr-auto font-medium" aria-live="polite">{{ dayText(from, { day: 'numeric', month: 'short' }) }} to {{ dayText(addDays(from, 6), { day: 'numeric', month: 'short', year: 'numeric' }) }}</p>
      <UButton color="neutral" variant="outline" icon="i-lucide-chevron-left" aria-label="Week before" :disabled="from <= first" @click="go(-1)" />
      <UButton color="neutral" variant="outline" icon="i-lucide-chevron-right" aria-label="Week after" :disabled="!!data.last && addDays(from, 7) > data.last" @click="go(1)" />
    </div>
    <div class="grid grid-cols-7 gap-1 sm:gap-2" role="group" aria-label="Day">
      <button
        v-for="d in data.days" :key="d.date" type="button" class="rounded-lg border py-2 text-center text-xs" :aria-pressed="day === d.date" :aria-label="`${longDay(d.date)}, ${d.times.length || 'no'} free ${d.times.length === 1 ? 'time' : 'times'}`"
        :class="day === d.date ? 'border-brand bg-brand/10 text-brand' : d.times.length ? 'border-line hover:border-edge hover:bg-raised' : 'border-transparent text-quiet'" @click="day = d.date"
      ><span class="block">{{ dayText(d.date, { weekday: 'short' }) }}</span><span class="block text-base font-medium">{{ Number(d.date.slice(8)) }}</span><span class="mx-auto mt-0.5 block size-1 rounded-full" :class="d.times.length ? 'bg-brand' : 'bg-transparent'" /></button>
    </div>
    <section v-for="p in parts" :key="p.title" class="mt-4">
      <h3 class="mb-2 text-sm text-quiet">{{ p.title }}</h3>
      <div class="grid grid-cols-[repeat(auto-fill,minmax(4.75rem,1fr))] gap-2"><button v-for="t in p.times" :key="t" type="button" class="min-h-10 rounded-lg border border-line text-sm font-medium tabular-nums hover:border-brand hover:text-brand disabled:opacity-50" :disabled="busy" :aria-label="`${longDay(day)}, ${t}`" @click="emit('pick', day, t)">{{ t }}</button></div>
    </section>
    <p v-if="!times.length" class="mt-4 text-sm text-quiet">{{ data.days.some((d) => d.times.length) ? 'Nothing is free on this day.' : 'Nothing is free in this week. Try a later one.' }}</p>
  </div>
  <p v-if="data" class="mt-4 text-xs text-quiet">Times are in {{ zoneName(data.zone) }} time.</p>
</template>
