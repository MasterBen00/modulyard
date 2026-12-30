<script setup lang="ts">
import { computed } from 'vue'
import { formatDate, formatMoney, today } from '../../core/format'
import type { Rec, RecordType } from '../../core/records/types'
import ShortList from './ShortList.vue'
import type { Short } from './kit'
import { useSide } from './side'

/** What came of the grant, what was spent, and what we still owe them. */
const props = defineProps<{ type: RecordType; record: Rec }>()
const { data: g } = useSide<{ received: string; spent: string | null; gifts: Short[]; canTake: boolean }>('charity.grant_won', props.record.id, `/api/charity/grants/${props.record.id}`)
const left = computed(() => Number(props.record.values.amount ?? 0) - Number(g.value?.received ?? 0))
const due = computed(() => ((props.record.values.tasks as { text: string; dueOn: string | null; doneOn: string | null }[] | undefined) ?? []).filter((t) => !t.doneOn).sort((a, b) => (a.dueOn ?? '9').localeCompare(b.dueOn ?? '9')))
</script>

<template>
  <section v-if="g" class="panel space-y-4 p-4 text-sm" aria-label="Money of this grant"><h2 class="font-semibold">Money</h2><dl class="space-y-1.5"><div class="flex justify-between gap-3"><dt>Received</dt><dd class="tabular-nums">{{ formatMoney(g.received) }}</dd></div><div v-if="left > 0 && record.values.state === 'WON'" class="flex justify-between gap-3"><dt>Still to come</dt><dd class="tabular-nums">{{ formatMoney(left) }}</dd></div><div v-if="g.spent !== null" class="flex justify-between gap-3"><dt>Spent from its fund</dt><dd class="tabular-nums">{{ formatMoney(g.spent) }}</dd></div></dl>
    <UButton v-if="g.canTake" size="sm" icon="i-lucide-hand-coins" :to="`/charity/take?for=grant:${record.id}&contact=${record.values.contactId}`">Money came</UButton>
    <div v-if="due.length" class="border-t border-line pt-3"><h3 class="font-medium">We still owe them</h3><ul class="mt-1 space-y-1"><li v-for="t in due" :key="t.text" class="flex justify-between gap-3"><span class="min-w-0 break-words">{{ t.text }}</span><span v-if="t.dueOn" class="shrink-0" :class="t.dueOn < today() ? 'text-bad' : 'text-quiet'">{{ formatDate(t.dueOn) }}</span></li></ul></div>
    <div v-if="g.gifts.length" class="border-t border-line pt-3"><h3 class="font-medium">Payments</h3><ShortList type="charity.gift" :rows="g.gifts" /></div></section>
</template>
