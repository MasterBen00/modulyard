<script setup lang="ts">
import { ref } from 'vue'
import { post } from '../../core/api'
import { today } from '../../core/format'
import type { Rec } from '../../core/records/types'
import { can } from '../../core/session'
import { toast } from '../../core/ui/toast'
import AskDialog from './AskDialog.vue'
import type { Asking } from './ask'
import { many } from './kit'
import { useRefresh } from './side'

const props = defineProps<{ record: Rec }>()
const refresh = useRefresh()
const asking = ref<Asking | null>(null)
const start = () => { asking.value = { title: 'Start a round', text: 'Each room of this floor gets a task for the caretaker.', button: 'Start', fields: [{ key: 'name', label: 'What to look at', value: 'Locks and lights', required: true }, { key: 'dueOn', label: 'Until', kind: 'date', value: today(), required: true }, { key: 'note', label: 'More words', kind: 'long' }], save: async (v) => { const { rooms } = await post<{ rooms: number }>('/api/storerooms/rounds', { floorId: props.record.id, ...v, dueOn: v.dueOn || null }); toast(`${many(rooms, 'task')} added`) } } }
</script>

<template>
  <section class="panel space-y-3 p-4 text-sm" aria-label="Rounds"><h2 class="font-semibold">Rounds</h2><p class="text-quiet">See the rooms on the <RouterLink :to="{ path: '/storage/plan', query: { house: String(record.values.houseId) } }" class="link">plan</RouterLink>.</p><UButton v-if="can('storerooms.floor.work')" size="sm" color="neutral" variant="outline" @click="start">Start a round</UButton>
    <AskDialog v-if="asking" v-bind="asking" @close="asking = null" @done="asking = null; refresh()" /></section>
</template>
