<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed } from 'vue'
import { get } from '../../core/api'
import { formatDate } from '../../core/format'
import { newWith, type Rec, type RecordType } from '../../core/records/types'
import { can } from '../../core/session'
import { actionStates, type ActionLine } from './kit'

/** What is done about an incident, a finding, an inspection, a risk or a requirement. */
const props = defineProps<{ type: RecordType; record: Rec; name: string; closed?: boolean }>()
const field = computed(() => `${props.type.key.split('.')[1]}Id`)
const { data } = useQuery({ queryKey: computed(() => ['side', props.type.key, props.record.id, 'actions', props.record.version]), queryFn: () => get<ActionLine[]>(`/api/risk/actions/of/${props.type.key}/${props.record.id}`) })
</script>

<template>
  <section v-if="data && (data.length || can('risk.action.create'))" class="panel space-y-3 p-4 text-sm" aria-label="Actions">
    <h2 class="font-semibold">Actions</h2>
    <p v-if="!data.length" class="text-quiet">Nothing is planned.</p>
    <ul v-else class="space-y-2"><li v-for="a in data" :key="a.id"><RouterLink :to="`/r/risk.action/${a.id}`" class="link break-words">{{ a.title }}</RouterLink><span class="block text-xs" :class="a.late ? 'text-bad' : 'text-quiet'">{{ actionStates[a.state] }}{{ a.state === 'OPEN' ? `, ${a.late ? 'was due' : 'due'} ${formatDate(a.dueOn)}` : '' }}{{ a.assignee ? `, ${a.assignee}` : '' }}</span></li></ul>
    <UButton v-if="can('risk.action.create') && !closed && !record.archived" :to="newWith('risk.action', { [field]: record.id }, { [field]: name })" color="neutral" variant="outline" icon="i-lucide-plus">Plan an action</UButton>
  </section>
</template>
