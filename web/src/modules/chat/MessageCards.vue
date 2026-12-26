<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed } from 'vue'
import { get } from '../../core/api'
import { api, type Card } from './chat'
import CardApproval from './CardApproval.vue'
import RecordCard from './RecordCard.vue'

const props = defineProps<{ message: string; count: number }>()
const { data } = useQuery({ queryKey: computed(() => ['chat', 'cards', props.message, props.count]), queryFn: () => get<Card[]>(`${api}/messages/${props.message}/cards`), staleTime: 30_000, placeholderData: (old: Card[] | undefined) => old })
</script>

<template>
  <div class="mt-1.5 space-y-1.5">
    <template v-if="data"><div v-for="(c, i) in data" :key="i"><RecordCard :card="c" /><CardApproval v-if="c.approval" :key="c.approval" :approval="c.approval" :name="c.name" /></div></template>
    <template v-else><USkeleton v-for="n in count" :key="n" class="h-14 w-64 max-w-full" aria-label="Loading" /></template>
  </div>
</template>
