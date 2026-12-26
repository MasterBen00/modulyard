<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get } from '../../core/api'
import { formatMoment } from '../../core/format'
import type { Rec } from '../../core/records/types'

/** Who read a news post, and who still has to confirm it. */
interface Reader { name: string; readAt: string | null; confirmedAt: string | null }
const props = defineProps<{ record: Rec }>()
const out = computed(() => props.record.values.state !== 'DRAFT')
const { data } = useQuery({ queryKey: computed(() => ['news', 'readers', props.record.id]), queryFn: () => get<Reader[]>(`/api/news/${props.record.id}/readers`), enabled: out })
const asks = computed(() => !!props.record.values.confirm)
const done = (r: Reader) => (asks.value ? r.confirmedAt : r.readAt)
const count = computed(() => data.value?.filter(done).length ?? 0)
const all = ref(false)
const shown = computed(() => (all.value ? data.value : data.value?.slice(0, 10)) ?? [])
</script>

<template>
  <section v-if="out && data" class="panel p-4 text-sm" aria-label="Readers">
    <h2 class="font-semibold">{{ count }} of {{ data.length }} {{ asks ? 'confirmed it' : 'read it' }}</h2>
    <ul class="mt-2 divide-y divide-line"><li v-for="(r, i) in shown" :key="i" class="flex justify-between gap-3 py-2"><span class="min-w-0 truncate">{{ r.name }}</span><span class="shrink-0 text-quiet">{{ done(r) ? formatMoment(done(r)!) : asks ? 'Not confirmed' : 'Not read' }}</span></li></ul>
    <UButton v-if="data.length > 10" class="mt-2" size="sm" color="neutral" variant="ghost" @click="all = !all">{{ all ? 'Show fewer' : `Show all ${data.length}` }}</UButton>
  </section>
</template>
