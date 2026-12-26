<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { get } from '../../core/api'
import { api, linkTo, shortWhen, type Place, type Shared } from './chat'
import MessageFiles from './MessageFiles.vue'
import PaneHead from './PaneHead.vue'
import PlaceList from './PlaceList.vue'

const props = defineProps<{ channel: string; what: 'pinned' | 'files' }>()
defineEmits<{ close: [] }>()
const pinned = useQuery({ queryKey: ['chat', 'pinned', props.channel], queryFn: () => get<Place[]>(`${api}/channels/${props.channel}/pinned`), enabled: props.what === 'pinned' })
const files = useQuery({ queryKey: ['chat', 'files', props.channel], queryFn: () => get<Shared[]>(`${api}/channels/${props.channel}/files`), enabled: props.what === 'files' })
</script>

<template>
  <PaneHead :title="what === 'pinned' ? 'Pinned messages' : 'Files'" @close="$emit('close')" />
  <div class="min-h-0 flex-1 overflow-y-auto p-2">
    <template v-if="what === 'pinned'"><UEmpty v-if="pinned.data.value && !pinned.data.value.length" icon="i-lucide-pin" title="Nothing pinned" description="Pin a message to keep it at hand for everyone here." variant="naked" /><PlaceList :places="pinned.data.value ?? []" plain /></template>
    <template v-else>
      <UEmpty v-if="files.data.value && !files.data.value.length" icon="i-lucide-paperclip" title="No files yet" variant="naked" />
      <ul class="divide-y divide-line"><li v-for="f in files.data.value" :key="f.id" class="px-2 py-2.5 text-sm"><MessageFiles :files="[f]" /><RouterLink :to="linkTo({ id: f.messageId, channelId: channel, replyTo: null })" class="mt-1 block text-xs text-quiet hover:underline">{{ f.person }}, {{ shortWhen(f.at) }}</RouterLink></li></ul>
    </template>
  </div>
</template>
