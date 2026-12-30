<script setup lang="ts">
import { post } from '../../core/api'
import type { Rec } from '../../core/records/types'
import { can } from '../../core/session'
import { attempt } from '../../core/ui/toast'
import { useRefresh } from './side'

const props = defineProps<{ record: Rec }>()
const refresh = useRefresh()
async function act(what: 'done' | 'cancel') { if (await attempt(() => post(`/api/storerooms/orders/${props.record.id}/${what}`), what === 'done' ? 'Done' : 'Cancelled')) await refresh() }
</script>

<template>
  <section v-if="record.values.state === 'ASKED' && can('storerooms.store.work')" class="panel space-y-3 p-4 text-sm" aria-label="This task"><h2 class="font-semibold">This task</h2><p class="text-quiet">{{ record.values.kind === 'DESTROY' ? 'When the boxes are destroyed, press Done. The certificate is written then.' : 'When the customer has the boxes, press Done. The price goes on their bill.' }}</p><div class="flex gap-2"><UButton size="sm" @click="act('done')">Done</UButton><UButton size="sm" color="neutral" variant="outline" @click="act('cancel')">Cancel it</UButton></div></section>
</template>
