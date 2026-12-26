<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref, watch } from 'vue'
import { addDays, longDay, type VisitPlan, type VisitPlans } from './times'

/** The times at which several services fit after each other on one day. */
const props = defineProps<{ services: string[]; first: string; load: (day: string) => Promise<VisitPlans> }>()
const day = defineModel<string>('day', { required: true })
const plan = defineModel<VisitPlan | null>('plan', { required: true })
const { data, error, isFetching } = useQuery({ queryKey: computed(() => ['bookings', 'visit', props.services.join(), day.value]), queryFn: () => props.load(day.value), enabled: computed(() => props.services.length > 1 && !!day.value), retry: false })
watch([() => props.services.join(), day], () => (plan.value = null))
const least = computed(() => Math.min(...(data.value?.plans ?? []).map((p) => p.waiting)))
const minutes = (n: number) => (n ? `${n} ${n === 1 ? 'minute' : 'minutes'} of waiting` : 'No waiting')
const note = ref('')
watch(data, (d) => (note.value = d ? `${d.plans.length} times are free` : ''))
</script>

<template>
  <div class="space-y-3 text-sm">
    <div class="flex items-center justify-between gap-2">
      <UButton color="neutral" variant="outline" icon="i-lucide-chevron-left" aria-label="Day before" :disabled="day <= first" @click="day = addDays(day, -1)" />
      <p class="font-medium" aria-live="polite">{{ longDay(day) }}</p>
      <UButton color="neutral" variant="outline" icon="i-lucide-chevron-right" aria-label="Day after" @click="day = addDays(day, 1)" />
    </div>
    <p class="sr-only" role="status">{{ note }}</p>
    <p v-if="error" role="alert" class="text-bad">{{ error.message }}</p>
    <USkeleton v-else-if="!data" class="h-24 w-full" aria-label="Loading" />
    <p v-else-if="!data.plans.length" class="py-4 text-center text-quiet">These services do not fit together on this day. Try another day.</p>
    <div v-else class="grid grid-cols-3 gap-2 sm:grid-cols-5" :class="isFetching && 'opacity-60'" role="group" aria-label="Start of the visit">
      <button v-for="p in data.plans" :key="p.starts" type="button" class="rounded-lg border py-2 tabular-nums" :class="plan?.starts === p.starts ? 'border-brand bg-brand/10 font-medium text-brand' : 'border-line hover:border-brand'" :aria-pressed="plan?.starts === p.starts" @click="plan = p">{{ p.starts }}<span v-if="p.waiting === least" class="sr-only">, least waiting</span></button>
    </div>
    <div v-if="plan" class="rounded-lg bg-raised p-4">
      <ol class="space-y-1"><li v-for="s in plan.steps" :key="s.service" class="flex justify-between gap-3"><span class="min-w-0 break-words">{{ s.name }}</span><span class="shrink-0 tabular-nums">{{ s.time }}, {{ s.minutes }} min</span></li></ol>
      <p class="mt-2 text-quiet">You are done at {{ plan.ends }}. {{ minutes(plan.waiting) }}.<template v-if="plan.price"> Together {{ plan.price }}.</template></p>
    </div>
  </div>
</template>
