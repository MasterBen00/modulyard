<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref, watch } from 'vue'
import { get } from '../../core/api'
import { formatDate } from '../../core/format'
import ProgressChart from './ProgressChart.vue'
import { clock, setText, type Point, type Used } from './kit'

/** How somebody gets on with one exercise. */
const props = defineProps<{ path: string; exercises: Used[]; unit: string }>()
const chosen = ref(props.exercises[0]?.exercise ?? '')
watch(() => props.exercises, (list) => { if (!list.some((e) => e.exercise === chosen.value)) chosen.value = list[0]?.exercise ?? '' })
const kind = computed(() => props.exercises.find((e) => e.exercise === chosen.value)?.kind ?? 'WEIGHT')
const { data } = useQuery({ queryKey: computed(() => ['gym', 'progress', props.path, chosen.value]), queryFn: () => get<Point[]>(`${props.path}/progress?exercise=${chosen.value}`), enabled: computed(() => !!chosen.value) })
const value = (p: Point) => (kind.value === 'WEIGHT' ? Number(p.once ?? p.weight ?? 0) : kind.value === 'BODY' ? (p.reps ?? 0) : kind.value === 'TIME' ? (p.seconds ?? 0) : Number(p.distance ?? 0))
const points = computed(() => (data.value ?? []).map((p) => ({ date: p.date, value: value(p), note: kind.value === 'TIME' ? clock(p.seconds ?? 0) : setText(p, props.unit) })))
const title = computed(() => ({ WEIGHT: 'Best lift of the day', BODY: 'Most times in one set', TIME: 'Longest set', DISTANCE: 'Furthest' })[kind.value] ?? '')
</script>

<template>
  <div v-if="exercises.length" class="space-y-3">
    <select v-model="chosen" class="input" aria-label="Exercise"><option v-for="e in exercises" :key="e.exercise" :value="e.exercise">{{ e.name }}, {{ e.times }} {{ e.times === 1 ? 'time' : 'times' }}, last {{ formatDate(e.last) }}</option></select>
    <ProgressChart v-if="points.length" :title :points :unit="kind === 'WEIGHT' ? unit : kind === 'DISTANCE' ? 'km' : kind === 'TIME' ? 's' : ''" />
    <p v-if="kind === 'WEIGHT' && points.length" class="text-xs text-quiet">The line shows what they could lift once, estimated from sets of up to 12 repetitions.</p>
  </div>
</template>
