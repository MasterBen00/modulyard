<script setup lang="ts">
import { computed, nextTick, onMounted, ref, useTemplateRef, watch } from 'vue'
import { put } from '../../core/api'
import { attempt } from '../../core/ui/toast'
import { api, useRefresh, type About, type Message } from './chat'
import Composer from './Composer.vue'
import MessageRow from './MessageRow.vue'
import PaneHead from './PaneHead.vue'
import type { Room } from './room'
import WaitingRow from './WaitingRow.vue'

const props = defineProps<{ room: Room; about: About; marked: string }>()
const emit = defineEmits<{ close: [] }>()
const refresh = useRefresh()
const thread = computed(() => props.room.thread.value!)
const list = useTemplateRef<HTMLElement>('list')
const editing = ref('')
const may = computed(() => props.about.member && !props.about.archived)
const shown = (m: Message) => ({ message: m, inThread: true, active: true, mayChange: may.value, mayPin: may.value && (props.about.kind !== 'ANNOUNCEMENT' || props.about.mayManage), mayAnswer: false, marked: props.marked === m.id, editing: editing.value === m.id })
const writers = computed(() => props.room.typing.value.filter((t) => t.thread === thread.value.root.id).map((t) => props.about.people.find((p) => p.id === t.person)?.name ?? 'Somebody'))

async function read() {
  const last = thread.value.replies.at(-1)
  if (!last || last.seq <= thread.value.readSeq || !thread.value.following || document.visibilityState !== 'visible') return
  thread.value.readSeq = last.seq
  await put(`${api}/messages/${thread.value.root.id}/thread`, { read: last.seq }).catch(() => { /* It stays unread and is tried again with the next answer. */ })
}
async function follow() {
  const following = !thread.value.following
  if (await attempt(() => put(`${api}/messages/${thread.value.root.id}/thread`, { following }), following ? 'You get alerts for this thread' : 'No more alerts for this thread')) {
    props.room.thread.value = { ...thread.value, following }
    await refresh()
  }
}
watch(() => thread.value.replies.length + props.room.waiting.value.length, async () => { await nextTick(); if (list.value) list.value.scrollTop = list.value.scrollHeight; void read() })
onMounted(async () => {
  await nextTick()
  if (props.marked) document.getElementById(`m-${props.marked}`)?.scrollIntoView({ block: 'center' })
  else if (list.value) list.value.scrollTop = list.value.scrollHeight
  void read()
})
function send(draft: Parameters<Room['send']>[0]) {
  // Whoever answers follows, as the server does too.
  props.room.thread.value = { ...thread.value, following: true }
  void props.room.send(draft)
}
</script>

<template>
  <PaneHead title="Thread" @close="emit('close')"><UButton size="sm" color="neutral" variant="ghost" :icon="thread.following ? 'i-lucide-bell' : 'i-lucide-bell-off'" :aria-label="thread.following ? 'Stop following' : 'Follow'" :title="thread.following ? 'You follow this thread' : 'You do not follow this thread'" @click="follow" /></PaneHead>
  <div ref="list" class="min-h-0 flex-1 overflow-y-auto px-2 py-3">
    <MessageRow v-bind="shown(thread.root)" :id="undefined" :everyone="about.kind !== 'DIRECT'" @update:editing="editing = $event ? thread.root.id : ''" @changed="room.take([$event])" />
    <p class="my-2 flex items-center gap-3 px-2 text-xs text-quiet after:h-px after:flex-1 after:bg-line">{{ thread.root.replies || 'No' }} {{ thread.root.replies === 1 ? 'answer' : 'answers' }}</p>
    <MessageRow v-for="m in thread.replies" :key="m.id" v-bind="shown(m)" :everyone="about.kind !== 'DIRECT'" @update:editing="editing = $event ? m.id : ''" @changed="room.take([$event])" />
    <WaitingRow v-for="d in room.waiting.value.filter((w) => w.replyTo === thread.root.id)" :key="d.clientId" :draft="d" @again="room.send(d)" @drop="room.drop(d.clientId)" />
  </div>
  <div class="shrink-0 px-3 pb-3">
    <p class="h-5 truncate px-1 text-xs text-quiet">{{ writers.length ? `${writers.join(', ')} ${writers.length === 1 ? 'is' : 'are'} writing…` : '' }}</p>
    <Composer v-if="about.mayAnswer" :channel="about.id" :thread="thread.root.id" placeholder="Answer" :everyone="about.kind !== 'DIRECT'" @send="send" />
  </div>
</template>
