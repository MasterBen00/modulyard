<script setup lang="ts">
import { useQueryClient } from '@tanstack/vue-query'
import { ref } from 'vue'
import { post } from '../../core/api'
import type { Rec, RecordType } from '../../core/records/types'
import { attempt } from '../../core/ui/toast'

/** Answers what a member wrote with a workout. */
const props = defineProps<{ type: RecordType; record: Rec }>()
const client = useQueryClient()
const text = ref('')
const send = () => attempt(async () => { await post(`/api/gym/workouts/${props.record.id}/reply`, { text: text.value }); text.value = ''; await Promise.all(['record', 'gym'].map((k) => client.invalidateQueries({ queryKey: [k] }))) }, 'The member sees it on their page')
</script>

<template>
  <section v-if="record.values.text && !record.values.reply" class="panel p-4 text-sm" aria-label="Answer the member"><h2 class="font-semibold">Answer the member</h2><p class="mt-1 rounded-md bg-canvas p-2 break-words whitespace-pre-line">{{ record.values.text }}</p><form class="mt-3 space-y-2" @submit.prevent="send"><textarea v-model="text" class="input min-h-20" maxlength="2000" aria-label="Your answer" /><UButton type="submit" :disabled="!text.trim()">Send</UButton></form></section>
</template>
