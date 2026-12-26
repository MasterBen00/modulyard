<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed } from 'vue'
import { get } from '../../core/api'
import type { One } from '../../core/records/types'
import BagList from './BagList.vue'
import type { BagView } from './types'

const props = defineProps<{ record: One['record'] }>()
const query = useQuery({ queryKey: computed(() => ['hub-trip', props.record.id, props.record.version]), queryFn: () => get<BagView[]>(`/api/delivery/hub-trips/${props.record.id}/bags`) })
</script>

<template>
  <section class="panel p-5"><h2 class="font-semibold">Bags on this trip</h2><BagList :bags="query.data.value ?? []" way="to" :empty="record.values.state === 'PLANNED' ? 'All closed bags for this hub go along when it leaves.' : 'None.'" /></section>
</template>
