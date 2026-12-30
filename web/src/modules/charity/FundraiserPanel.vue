<script setup lang="ts">
import type { Rec, RecordType } from '../../core/records/types'
import GoalBar from './GoalBar.vue'
import { many } from './kit'
import { copy, useSide } from './side'

const props = defineProps<{ type: RecordType; record: Rec }>()
const { data: f } = useSide<{ raised: string; gifts: number; address: string }>('charity.fundraiser', props.record.id, `/api/charity/fundraisers/${props.record.id}`)
</script>

<template>
  <section v-if="f" class="panel space-y-3 p-4 text-sm" aria-label="So far"><h2 class="font-semibold">So far</h2><GoalBar :raised="f.raised" :goal="(record.values.goal as string | null)" /><p class="text-quiet">{{ many(f.gifts, 'gift') }}</p><p v-if="record.values.state === 'OPEN'" class="flex flex-wrap gap-x-4 gap-y-1"><a :href="f.address" target="_blank" rel="noopener" class="link">Open the page</a><button type="button" class="link" @click="copy(f.address)">Copy the address</button></p><p v-else-if="record.values.state === 'WAITING'" class="rounded-md bg-warning/10 p-2.5">Read it, then open it. Nobody sees it before.</p></section>
</template>
