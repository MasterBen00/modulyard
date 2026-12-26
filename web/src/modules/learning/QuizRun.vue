<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed } from 'vue'
import { get } from '../../core/api'
import QuizResult from './QuizResult.vue'
import QuizSheet from './QuizSheet.vue'
import type { Result, Sheet } from './types'

/** One attempt: the questions while it is open, and what came out afterwards. */
const props = defineProps<{ id: string; api: string }>()
const emit = defineEmits<{ close: []; changed: [] }>()
const client = useQueryClient()
const queryKey = ['learning-attempt', props.api, props.id]
// Not asked again by itself: what somebody types here must not be replaced.
const { data, error, refetch } = useQuery({ queryKey, queryFn: () => get<Sheet | Result>(`${props.api}/attempts/${props.id}`), retry: false, refetchOnWindowFocus: false, refetchOnReconnect: false, gcTime: 0, staleTime: Infinity })
const sheet = computed(() => (data.value?.state === 'OPEN' ? (data.value as Sheet) : null))
const result = computed(() => (data.value && data.value.state !== 'OPEN' ? (data.value as Result) : null))
function finished(r: Result) { client.setQueryData(queryKey, r); emit('changed'); scrollTo({ top: 0 }) }
async function ended() { await refetch(); emit('changed') }
</script>

<template>
  <div v-if="error" role="alert" class="panel p-5"><p>{{ error.message }}</p><UButton class="mt-3" color="neutral" variant="outline" @click="emit('close')">Back</UButton></div>
  <USkeleton v-else-if="!data" class="h-80 w-full rounded-xl" aria-label="Loading" />
  <QuizSheet v-else-if="sheet" :sheet :at="`${api}/attempts/${id}`" @finished="finished" @ended="ended" />
  <article v-else-if="result" class="panel space-y-6 p-5 sm:p-7"><QuizResult :result /><UButton color="neutral" variant="outline" icon="i-lucide-arrow-left" @click="emit('close')">Back to the lesson</UButton></article>
</template>
