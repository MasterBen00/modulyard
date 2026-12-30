<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed } from 'vue'
import { get } from '../../core/api'
import { formatNumber } from '../../core/format'
import type { Rec, RecordType } from '../../core/records/types'
import RunningBill from '../accounting/RunningBill.vue'

const props = defineProps<{ type: RecordType; record: Rec }>()
const { data } = useQuery({ queryKey: computed(() => ['side', 'event-sheet', props.record.id, props.record.version]), queryFn: () => get<{ dish: string | null; text: string; course: string; makes: string; allergens: string[] }[]>(`/api/restaurant/events/${props.record.id}/sheet`) })
const agreed = computed(() => ['AGREED', 'DONE', 'CANCELLED'].includes(String(props.record.values.state)))
</script>

<template>
  <RunningBill v-if="agreed" type="restaurant.event" :id="record.id" title="Bill of the event" />
  <section v-if="data?.length" class="panel p-4 text-sm" aria-label="For the kitchen">
    <h2 class="font-semibold">For the kitchen</h2>
    <table class="mt-2 w-full"><thead class="sr-only"><tr><th>Dish</th><th>Portions</th></tr></thead><tbody><tr v-for="(d, i) in data" :key="i" class="border-t border-line first:border-t-0"><td class="py-1.5 pr-3"><RouterLink v-if="d.dish" :to="`/r/restaurant.dish/${d.dish}`" class="link">{{ d.text }}</RouterLink><template v-else>{{ d.text }}</template><span v-if="d.allergens.length" class="block text-xs text-quiet">{{ d.allergens.join(', ') }}</span></td><td class="py-1.5 text-right font-semibold tabular-nums">{{ formatNumber(d.makes, Number(d.makes) % 1 ? 1 : 0) }}</td></tr></tbody></table>
  </section>
</template>
