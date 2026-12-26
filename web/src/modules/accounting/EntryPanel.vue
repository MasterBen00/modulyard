<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { get } from '../../core/api'
import type { Rec, RecordType } from '../../core/records/types'

const props = defineProps<{ type: RecordType; record: Rec }>()
interface Source { type: string | null; id: string | null; number: string | null; reversedBy: string | null; reversedByNumber: string | null }
const { data } = useQuery({ queryKey: ['list', 'source', props.record.id], queryFn: () => get<Source>(`/api/accounting/entries/${props.record.id}/source`) })
</script>

<template>
  <section v-if="data && (data.type || data.reversedBy)" class="panel space-y-2 p-4 text-sm" aria-label="Where this comes from">
    <p v-if="data.type"><span class="text-quiet">Made by</span> <RouterLink :to="`/r/${data.type}/${data.id}`" class="link">{{ data.number }}</RouterLink></p>
    <p v-if="data.reversedBy"><span class="text-quiet">Reversed by</span> <RouterLink :to="`/r/accounting.entry/${data.reversedBy}`" class="link">{{ data.reversedByNumber }}</RouterLink></p>
  </section>
</template>
