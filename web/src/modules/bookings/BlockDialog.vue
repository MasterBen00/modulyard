<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed } from 'vue'
import { get, post } from '../../core/api'
import { formatMoney } from '../../core/format'
import type { One } from '../../core/records/types'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import { attempt } from '../../core/ui/toast'
import type { Block } from './times'
import { clock, longDay, useRefresh } from './times'

/** One booking or class from the calendar, with what can be done now. */
const props = defineProps<{ block: Block }>()
const emit = defineEmits<{ close: []; move: []; cancel: [] }>()
const refresh = useRefresh()
const type = props.block.kind === 'SESSION' ? 'bookings.session' : 'bookings.booking'
const path = `/api/records/${type}/${props.block.id}`
const { data, error } = useQuery({ queryKey: ['record', type, props.block.id], queryFn: () => get<One>(path) })
const v = computed(() => (data.value?.record.values ?? {}) as Record<string, string>)
const names = computed(() => ((data.value?.record.values.resources ?? []) as { resourceIdLabel?: string }[]).map((l) => l.resourceIdLabel).filter(Boolean).join(', '))
const states: Record<string, string> = { BOOKED: 'Booked', ARRIVED: 'Checked in', DONE: 'Finished', NO_SHOW: 'Did not come', PLANNED: 'Planned' }
// Cancelling asks for a reason, so it has its own dialog.
const actions = computed(() => data.value?.actions.filter((a) => a.key !== 'cancel') ?? [])
const mayCancel = computed(() => type === 'bookings.booking' && data.value?.actions.some((a) => a.key === 'cancel'))
async function act(key: string, title: string) {
  if (!(await attempt(() => post(`${path}/actions/${key}`), `${title}: done`))) return
  await refresh()
  emit('close')
}
</script>

<template>
  <ModalDialog :title="block.title" @close="emit('close')">
    <div class="space-y-4 text-sm">
      <div><p class="font-medium break-words">{{ block.about }}</p><p>{{ longDay(block.date) }}, {{ clock(block.from) }} to {{ clock(block.to) }}</p><p v-if="names" class="break-words text-quiet">{{ names }}</p></div>
      <p v-if="error" role="alert" class="text-bad">{{ error.message }}</p>
      <template v-if="data">
        <p><UBadge color="neutral" variant="subtle" class="rounded-full">{{ states[v.state!] }}</UBadge><span v-if="Number(v.price)" class="ml-2 text-quiet">{{ formatMoney(v.price) }}</span></p>
        <p v-if="v.customerNote" class="whitespace-pre-wrap break-words"><span class="text-quiet">The customer wrote: </span>{{ v.customerNote }}</p>
        <p v-if="v.note" class="whitespace-pre-wrap break-words"><span class="text-quiet">Note: </span>{{ v.note }}</p>
      </template>
      <div class="flex flex-wrap gap-2 border-t border-line pt-4">
        <UButton v-for="(a, i) in actions" :key="a.key" :color="i ? 'neutral' : 'primary'" :variant="i ? 'outline' : 'solid'" @click="act(a.key, a.title)">{{ a.title }}</UButton>
        <UButton v-if="block.canMove" color="neutral" variant="outline" icon="i-lucide-calendar-clock" @click="emit('move')">Move</UButton>
        <UButton v-if="mayCancel" color="neutral" variant="outline" icon="i-lucide-calendar-x" @click="emit('cancel')">Cancel</UButton>
        <UButton color="neutral" variant="outline" icon="i-lucide-arrow-right" :to="`/r/${type}/${block.id}`">Everything about it</UButton>
      </div>
    </div>
  </ModalDialog>
</template>
