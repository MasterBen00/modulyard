<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed } from 'vue'
import { get } from '../../core/api'
import type { Free } from './times'

/** The free times of one day, to pick from. */
const props = defineProps<{ service: string; date: string; minutes?: number; resource?: string | null; booking?: string }>()
const time = defineModel<string>({ required: true })
const query = computed(() => `service=${props.service}&from=${props.date}&days=1${props.minutes ? `&minutes=${props.minutes}` : ''}${props.resource ? `&resource=${props.resource}` : ''}${props.booking ? `&booking=${props.booking}` : ''}`)
const { data } = useQuery({ queryKey: computed(() => ['bookings', 'free', 'desk', query.value]), queryFn: () => get<Free>(`/api/bookings/free?${query.value}`), enabled: computed(() => !!props.date) })
const times = computed(() => data.value?.days[0]?.times ?? [])
</script>

<template>
  <div v-if="data">
    <p class="mb-1.5 text-sm text-quiet">{{ times.length ? 'Free times on this day' : 'Nothing is free on this day.' }}</p>
    <div v-if="times.length" class="flex max-h-28 flex-wrap gap-1.5 overflow-y-auto p-0.5"><button v-for="t in times" :key="t" type="button" class="rounded-md border px-2 py-1 text-sm tabular-nums" :class="t === time ? 'border-brand bg-brand/10 text-brand' : 'border-line hover:border-brand'" :aria-pressed="t === time" @click="time = t">{{ t }}</button></div>
  </div>
</template>
