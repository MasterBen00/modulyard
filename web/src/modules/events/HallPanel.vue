<script setup lang="ts">
import { computed } from 'vue'
import type { Rec, RecordType } from '../../core/records/types'
import SeatPlan from './SeatPlan.vue'
import { rows } from './kit'

/** The plan as guests see it. */
const props = defineProps<{ type: RecordType; record: Rec }>()
const areas = computed(() => ((props.record.values.areas as Record<string, unknown>[] | undefined) ?? []).map((a) => ({ name: String(a.name), rows: rows(a), wheelchair: String(a.wheelchair ?? '').toUpperCase().split(/[\s,;]+/).filter(Boolean), taken: [], places: Number(a.places ?? 0) })))
</script>

<template>
  <section v-if="areas.length" class="panel space-y-5 p-4 text-sm" aria-label="Plan"><div v-for="a in areas" :key="a.name"><h2 class="mb-2 font-semibold">{{ a.name }} <span class="font-normal text-quiet">{{ a.places }}</span></h2><SeatPlan v-if="a.rows.length" :area="a" /><p v-else class="text-quiet">People sit or stand anywhere.</p></div></section>
</template>
