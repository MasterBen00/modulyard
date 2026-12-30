<script setup lang="ts">
import { formatMoney } from '../../core/format'
import type { Rec, RecordType } from '../../core/records/types'
import GoalBar from './GoalBar.vue'
import ShortList from './ShortList.vue'
import { STATES, many, type Short } from './kit'
import { copy, useSide } from './side'

/** How the appeal goes, its page, and the people who collect for it. */
const props = defineProps<{ type: RecordType; record: Rec }>()
interface View { raised: string; matched: string; expected: string; givers: number; gifts: number; regular: string; last: Short[]; pages: { id: string; name: string; state: string; raised: string; goal: string | null }[]; address: string; canTake: boolean }
const { data: a } = useSide<View>('charity.appeal', props.record.id, `/api/charity/appeals/${props.record.id}`)
</script>

<template>
  <section v-if="a" class="panel space-y-4 p-4 text-sm" aria-label="So far"><h2 class="font-semibold">So far</h2><GoalBar big :raised="a.raised" :matched="a.matched" :goal="(record.values.goal as string | null)" />
    <p>{{ many(a.gifts, 'gift') }} from {{ many(a.givers, 'giver') }}<template v-if="Number(a.matched)">. {{ formatMoney(a.matched) }} of it comes from {{ record.values.matchedBy ?? 'the one who doubles it' }}</template><template v-if="Number(a.expected)">. {{ formatMoney(a.expected) }} more is promised</template><template v-if="Number(a.regular)">. {{ formatMoney(a.regular) }} each month from regular gifts</template>.</p>
    <UButton v-if="a.canTake && record.values.state === 'OPEN'" size="sm" icon="i-lucide-hand-coins" :to="`/charity/take?for=appeal:${record.id}`">Write down a gift</UButton>
    <div v-if="record.values.state === 'OPEN'" class="border-t border-line pt-3"><h3 class="font-medium">Its page</h3><p class="mt-1 flex flex-wrap gap-x-4 gap-y-1"><a :href="a.address" target="_blank" rel="noopener" class="link">Open</a><button type="button" class="link" @click="copy(a.address)">Copy the address</button></p></div>
    <div v-if="a.pages.length" class="border-t border-line pt-3"><h3 class="font-medium">People who collect for it</h3><ul class="divide-y divide-line"><li v-for="p in a.pages" :key="p.id" class="flex justify-between gap-3 py-2"><RouterLink :to="`/r/charity.fundraiser/${p.id}`" class="link min-w-0 break-words">{{ p.name }}<span v-if="p.state !== 'OPEN'" class="text-quiet">, {{ STATES[p.state] }}</span></RouterLink><span class="shrink-0 tabular-nums">{{ formatMoney(p.raised) }}</span></li></ul></div>
    <div v-if="a.last.length" class="border-t border-line pt-3"><h3 class="font-medium">Last gifts</h3><ShortList names type="charity.gift" :rows="a.last" /></div></section>
</template>
