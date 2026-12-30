<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get, post, remove } from '../../core/api'
import { formatNumber } from '../../core/format'
import LinkInput from '../../core/records/LinkInput.vue'
import type { Rec, RecordType } from '../../core/records/types'
import { attempt } from '../../core/ui/toast'
import { COUNTS } from './kit'

/** Who takes part and who is ahead. */
const props = defineProps<{ type: RecordType; record: Rec }>()
const client = useQueryClient()
const key = computed(() => ['side', 'challenge', props.record.id])
const { data: d } = useQuery({ queryKey: key, queryFn: () => get<{ places: { place: number; member: string; name: string; score: string; percent: number | null }[]; over: boolean; canEdit: boolean }>(`/api/gym/challenges/${props.record.id}`) })
const member = ref<string | null>(null)
const turn = ref(0)
const join = (o: { id: string } | null) => o && attempt(async () => { await post(`/api/gym/challenges/${props.record.id}/join`, { member: o.id }); member.value = null; turn.value++; await client.invalidateQueries({ queryKey: key.value }) })
const out = (id: string) => attempt(async () => { await remove(`/api/gym/challenges/${props.record.id}/members/${id}`); await client.invalidateQueries({ queryKey: key.value }) })
</script>

<template>
  <section v-if="d" class="panel p-4 text-sm" aria-label="Who is ahead"><h2 class="font-semibold">{{ d.over ? 'How it ended' : 'Who is ahead' }}</h2><p v-if="!d.places.length" class="mt-2 text-quiet">Nobody takes part yet.</p>
    <ol v-else class="mt-2 divide-y divide-line"><li v-for="p in d.places" :key="p.member" class="flex items-center gap-3 py-2"><span class="w-6 text-center font-semibold" :class="p.place === 1 && Number(p.score) > 0 ? 'text-brand' : 'text-quiet'">{{ p.place }}</span><span class="min-w-0 flex-1"><RouterLink :to="`/r/gym.member/${p.member}`" class="link block truncate">{{ p.name }}</RouterLink><span v-if="p.percent !== null" class="mt-1 block h-1.5 overflow-hidden rounded-full bg-line"><span class="block h-full rounded-full" :class="p.percent >= 100 ? 'bg-success' : 'bg-brand'" :style="{ width: `${p.percent}%` }" /></span></span><span class="text-right tabular-nums">{{ formatNumber(p.score) }} <span class="text-xs text-quiet">{{ COUNTS[String(record.values.kind)] }}</span></span><UButton v-if="d.canEdit && !d.over" size="xs" color="neutral" variant="ghost" icon="i-lucide-x" :aria-label="`Take ${p.name} out`" @click="out(p.member)" /></li></ol>
    <div v-if="d.canEdit && !d.over && !record.archived" class="mt-3"><LinkInput id="join-challenge" :key="turn" v-model="member" link-to="gym.member" placeholder="Add a member" name="Add a member" @picked="join" /></div></section>
</template>
