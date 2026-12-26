<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed } from 'vue'
import { get } from '../../core/api'
import type { Reason } from './times'

/** Says at once whether a time is free, and if not, exactly why. */
const props = defineProps<{ service: string | null; date: string; time: string; minutes?: number; resource?: string | null; booking?: string }>()
const ready = computed(() => !!props.service && !!props.date && /^([01]\d|2[0-3]):[0-5]\d$/.test(props.time))
const query = computed(() => new URLSearchParams(Object.entries({ service: props.service, date: props.date, time: props.time, minutes: props.minutes, resource: props.resource, booking: props.booking }).filter(([, v]) => v).map(([k, v]) => [k, String(v)])).toString())
const { data } = useQuery({ queryKey: computed(() => ['bookings', 'why', query.value]), queryFn: () => get<Reason[]>(`/api/bookings/why?${query.value}`), enabled: ready, retry: false })
const texts = computed(() => [...new Set(data.value?.map((r) => r.text) ?? [])])
</script>

<template>
  <div v-if="ready && data" role="status" class="rounded-lg bg-raised px-3 py-2.5 text-sm">
    <p v-if="!texts.length" class="flex items-center gap-2"><UIcon name="i-lucide-circle-check" class="size-4 shrink-0 text-success" />This time is free.</p>
    <template v-else><p class="flex items-center gap-2 font-medium"><UIcon name="i-lucide-circle-x" class="size-4 shrink-0 text-bad" />This time is not free</p><ul class="mt-1 space-y-1 pl-6"><li v-for="t in texts" :key="t" class="break-words">{{ t }}</li></ul></template>
  </div>
</template>
