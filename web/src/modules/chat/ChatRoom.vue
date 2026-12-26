<script setup lang="ts">
import type { DropdownMenuItem } from '@nuxt/ui'
import { useQuery } from '@tanstack/vue-query'
import { computed, nextTick, onBeforeUnmount, onMounted, ref, useTemplateRef, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { get, post, put } from '../../core/api'
import { me } from '../../core/session'
import { attempt } from '../../core/ui/toast'
import AboutPane from './AboutPane.vue'
import { api, day, dayTitle, icons, isOpen, useRefresh, type About, type Message } from './chat'
import { call, callOf, join as joinCall, joining } from './call'
import Composer from './Composer.vue'
import { connected } from './live'
import MessageRow from './MessageRow.vue'
import PlacesPane from './PlacesPane.vue'
import { useRoom } from './room'
import ThreadPane from './ThreadPane.vue'
import WaitingRow from './WaitingRow.vue'

/** One open chat. The page makes a new one for each chat. */
const props = defineProps<{ id: string }>()
const route = useRoute()
const router = useRouter()
const refresh = useRefresh()
const room = useRoom(props.id)
const about = useQuery({ queryKey: ['chat', 'about', props.id], queryFn: () => get<About>(`${api}/channels/${props.id}`), retry: false })
const here = computed(() => about.data.value)
const talk = useQuery({ ...callOf(props.id), enabled: computed(() => !!here.value?.mayWrite) })
const title = computed(() => {
  const a = here.value
  if (!a) return ''
  return a.name ?? (a.people.filter((p) => p.id !== me.value?.userId).map((p) => p.name).join(', ') || 'You')
})
const placeholder = computed(() => (here.value?.kind === 'DIRECT' && title.value === 'You' ? 'Write a note to yourself' : `Message ${here.value && isOpen(here.value.kind) ? '#' : ''}${title.value}`))
const readers = computed(() => {
  const a = here.value
  if (!a) return ''
  return isOpen(a.kind) ? 'Everyone who uses team chat can read this' : a.people.length === 1 ? 'Only you can read this' : a.kind === 'DIRECT' ? 'Only you two can read this' : `Only ${a.people.length} people can read this`
})
const side = ref<'thread' | 'about' | 'pinned' | 'files' | null>(null)
const sides = computed<DropdownMenuItem[]>(() => [
  { label: 'Pinned messages', icon: 'i-lucide-pin', onSelect: () => void (side.value = 'pinned') },
  { label: 'Files', icon: 'i-lucide-paperclip', onSelect: () => void (side.value = 'files') },
  { label: 'People and settings', icon: 'i-lucide-settings', onSelect: () => void (side.value = 'about') },
])

// Scrolling

const list = useTemplateRef<HTMLElement>('list')
const inner = useTemplateRef<HTMLElement>('inner')
const composer = useTemplateRef<InstanceType<typeof Composer>>('composer')
const atEnd = ref(true)
const marked = ref('')
const active = ref('')
const editing = ref('')
let loadingMore = false
const toEnd = () => { if (list.value) list.value.scrollTop = list.value.scrollHeight }
async function scrolled() {
  const el = list.value
  if (!el) return
  atEnd.value = el.scrollHeight - el.scrollTop - el.clientHeight < 60
  if (atEnd.value) markRead()
  if (loadingMore || !room.ready.value) return
  const where = el.scrollTop < 300 && room.older.value ? 'older' : atEnd.value && room.newer.value ? 'newer' : null
  if (!where) return
  loadingMore = true
  await attempt(async () => {
    const before = el.scrollHeight - el.scrollTop
    await room.more(where)
    await nextTick()
    // Keeps what is being read in its place while older messages come in above it.
    if (where === 'older') el.scrollTop = el.scrollHeight - before
  })
  loadingMore = false
}
let watcher: ResizeObserver | null = null

async function jump(message: string) {
  await attempt(async () => {
    const thread = await room.openThread(message)
    const root = thread.root
    const answer = root.id !== message
    if (answer) side.value = 'thread'
    else room.thread.value = null
    if (!room.messages.value.some((m) => m.id === root.id)) await room.load(root.seq)
    atEnd.value = false
    marked.value = message
    active.value = root.id
    await nextTick()
    document.getElementById(`m-${root.id}`)?.scrollIntoView({ block: 'center' })
    setTimeout(() => (marked.value = ''), 2500)
  })
  // The address may be opened again for the same message.
  await router.replace({ path: route.path })
}
async function newest() {
  if (room.newer.value) await room.load()
  await nextTick()
  toEnd()
}

// Reading

/** Where the person had read up to when they came in. New messages are marked from there. */
const cameAt = ref<number | null>(null)
let readTo = 0
let heldBack = false
function markRead() {
  const last = room.messages.value.at(-1)
  if (!last || room.newer.value || heldBack || !here.value?.member || document.visibilityState !== 'visible' || !document.hasFocus() || last.seq <= readTo) return
  readTo = last.seq
  put(`${api}/channels/${props.id}/read`, { seq: last.seq }).catch(() => (readTo = 0))
}
async function unread(message: Message) {
  heldBack = true
  cameAt.value = message.seq - 1
  readTo = 0
  if (await attempt(() => put(`${api}/channels/${props.id}/read`, { seq: message.seq - 1, back: true }), 'Marked as unread')) await refresh()
}
const firstNew = computed(() => (cameAt.value === null ? undefined : room.messages.value.find((m) => m.seq > cameAt.value! && m.personId !== me.value?.userId)?.id))
const spoken = ref('')
watch(room.messages, async (next, before) => {
  const last = next.at(-1)
  if (!last || last.id === before.at(-1)?.id || !before.length) return
  if (last.personId !== me.value?.userId) spoken.value = `${last.person}: ${last.text || 'sent a file'}`
  await nextTick()
  if (atEnd.value || last.personId === me.value?.userId) { toEnd(); markRead() }
})
watch(() => room.waiting.value.length, async (n, old) => { if (n > old) { atEnd.value = true; await nextTick(); toEnd() } })

const rows = computed(() => room.messages.value.map((m, i, all) => {
  const before = all[i - 1]
  const newDay = !before || day(before.at) !== day(m.at)
  return { m, newDay, follows: !newDay && before.personId === m.personId && !before.deleted && m.id !== firstNew.value && Date.parse(m.at) - Date.parse(before.at) < 300_000 }
}))
const current = computed(() => (room.messages.value.some((m) => m.id === active.value) ? active.value : room.messages.value.at(-1)?.id))
/** The arrow keys go from message to message, so the Tab key need not pass all of them. */
function move(event: KeyboardEvent) {
  if (!(event.target as HTMLElement).matches('article') || !['ArrowUp', 'ArrowDown'].includes(event.key)) return
  event.preventDefault()
  const all = room.messages.value
  const next = all[all.findIndex((m) => m.id === current.value) + (event.key === 'ArrowUp' ? -1 : 1)]
  if (!next) return
  active.value = next.id
  void nextTick(() => document.getElementById(`m-${next.id}`)?.focus())
}
function editLast() {
  const last = room.messages.value.findLast((m) => m.personId === me.value?.userId && !m.deleted)
  if (last) editing.value = last.id
}
function edited(open: boolean, message: Message) {
  editing.value = open ? message.id : ''
  if (!open) void nextTick(() => composer.value?.focus())
}

async function thread(message: Message) {
  if (await attempt(() => room.openThread(message.id))) side.value = 'thread'
}
const writers = computed(() => room.typing.value.filter((t) => !t.thread).map((t) => here.value?.people.find((p) => p.id === t.person)?.name ?? 'Somebody'))

async function join() {
  if (await attempt(() => post(`${api}/channels/${props.id}/join`))) await refresh()
}
const over = ref(false)
function dropped(event: DragEvent) {
  over.value = false
  if (event.dataTransfer?.files.length) void composer.value?.add([...event.dataTransfer.files])
}

const seen = () => { if (atEnd.value) markRead() }
onMounted(async () => {
  addEventListener('focus', seen)
  document.addEventListener('visibilitychange', seen)
  const [a] = await Promise.all([about.refetch(), route.query.m ? undefined : room.load()])
  cameAt.value = a.data?.member ? a.data.readSeq : null
  if (route.query.m) await jump(route.query.m as string)
  else {
    await nextTick()
    const line = document.getElementById('new-messages')
    if (line) line.scrollIntoView({ block: 'center' })
    else toEnd()
  }
  if (inner.value) {
    // Pictures and cards make the list longer after it is drawn.
    watcher = new ResizeObserver(() => { if (atEnd.value) toEnd() })
    watcher.observe(inner.value)
  }
  await scrolled()
})
watch(() => route.query.m, (m) => { if (m && room.ready.value) void jump(m as string) })
watch(side, (s) => { if (s !== 'thread') room.thread.value = null })
onBeforeUnmount(() => { removeEventListener('focus', seen); document.removeEventListener('visibilitychange', seen); watcher?.disconnect() })
</script>

<template>
  <section class="relative flex min-w-0 flex-1" :aria-label="title || 'Chat'">
    <div class="flex min-w-0 flex-1 flex-col" @dragover.prevent="over = !!here?.mayWrite" @dragleave.self="over = false" @drop.prevent="dropped">
      <header class="flex h-14 shrink-0 items-center gap-2 border-b border-line px-3">
        <UButton class="@3xl:hidden" color="neutral" variant="ghost" icon="i-lucide-arrow-left" to="/chat" aria-label="All chats" />
        <template v-if="here">
          <UIcon :name="icons[here.kind]" class="size-4 shrink-0 text-quiet" />
          <div class="min-w-0 flex-1">
            <h1 class="truncate text-sm leading-5 font-semibold">{{ title }}<span v-if="here.archived" class="font-normal text-quiet"> · Archived</span></h1>
            <button type="button" class="block max-w-full truncate text-xs text-quiet hover:text-ink hover:underline" @click="side = 'about'">{{ readers }}<template v-if="here.topic"> · {{ here.topic }}</template></button>
          </div>
          <UButton v-if="!here.member && !here.archived" size="sm" @click="join">Join</UButton>
          <UButton v-if="here.mayWrite && call?.channelId !== id && (here.people.length > 1 || talk.data.value)" :color="talk.data.value ? 'success' : 'neutral'" :variant="talk.data.value ? 'solid' : 'ghost'" icon="i-lucide-phone" :loading="joining" :disabled="!!call" :aria-label="talk.data.value ? 'Join the call' : 'Call'" :title="call ? 'You are in another call' : undefined" @click="joinCall(id)">{{ talk.data.value ? `Join, ${talk.data.value.people.length}` : '' }}</UButton>
          <UDropdownMenu :items="sides" :content="{ align: 'end' }"><UButton color="neutral" variant="ghost" icon="i-lucide-ellipsis-vertical" aria-label="More for this chat" /></UDropdownMenu>
        </template>
        <h1 v-else class="text-sm font-semibold">{{ about.error.value ? 'Chat' : 'Loading…' }}</h1>
      </header>
      <p v-if="!connected" role="status" class="border-b border-line bg-raised px-4 py-1.5 text-xs text-quiet">No live connection. New messages appear as soon as it is back.</p>
      <UEmpty v-if="about.error.value || room.problem.value" icon="i-lucide-lock" :title="room.problem.value && !about.error.value ? room.problem.value : 'You cannot open this chat'" description="It does not exist, or you are not in it." class="m-auto" variant="naked" />
      <template v-else>
        <div ref="list" class="relative min-h-0 flex-1 overflow-y-auto overscroll-contain [overflow-anchor:none]" :class="over && 'bg-brand/5'" @scroll.passive="scrolled" @keydown="move">
          <div ref="inner" class="flex min-h-full flex-col justify-end px-2 py-3">
            <p v-if="room.older.value" class="py-2 text-center text-xs text-quiet">Loading earlier messages…</p>
            <div v-else-if="room.ready.value && here" class="px-2 pt-6 pb-3 text-sm">
              <span class="mb-2 grid size-10 place-items-center rounded-xl bg-raised"><UIcon :name="icons[here.kind]" class="size-5 text-quiet" /></span>
              <p class="font-semibold">{{ here.kind === 'DIRECT' && title === 'You' ? 'Your own notes' : `This is the start of ${title}` }}</p>
              <p class="text-quiet">{{ readers }}. <button type="button" class="link" @click="side = 'about'">See why</button></p>
            </div>
            <div v-if="!room.ready.value" class="space-y-4 p-2" aria-label="Loading"><div v-for="n in 5" :key="n" class="flex gap-3"><USkeleton class="size-8 rounded-full" /><div class="flex-1 space-y-2"><USkeleton class="h-3 w-32" /><USkeleton class="h-3 w-2/3" /></div></div></div>
            <template v-for="{ m, newDay, follows } in rows" :key="m.id">
              <div v-if="newDay" class="my-2 flex items-center gap-3 px-2 text-xs font-medium text-quiet before:h-px before:flex-1 before:bg-line after:h-px after:flex-1 after:bg-line">{{ dayTitle(m.at) }}</div>
              <div v-if="m.id === firstNew" id="new-messages" class="my-1 flex items-center gap-3 px-2 text-xs font-medium text-brand after:h-px after:flex-1 after:bg-brand/50">New</div>
              <MessageRow :message="m" :follows :active="m.id === current" :marked="marked === m.id" :editing="editing === m.id" :everyone="here?.kind !== 'DIRECT'" :may-change="!!here?.member && !here.archived" :may-pin="!!here?.member && !here.archived && (here.kind !== 'ANNOUNCEMENT' || here.mayManage)" :may-answer="!!m.replies || (!!here?.mayAnswer && !m.deleted)" @focusin="active = m.id" @update:editing="edited($event, m)" @thread="thread(m)" @changed="room.take([$event])" @unread="unread(m)" />
            </template>
            <WaitingRow v-for="d in room.waiting.value.filter((w) => !w.replyTo)" :key="d.clientId" :draft="d" @again="room.send(d)" @drop="room.drop(d.clientId)" />
          </div>
        </div>
        <div class="relative shrink-0 px-3 pb-3">
          <UButton v-if="!atEnd || room.newer.value" class="absolute -top-11 left-1/2 -translate-x-1/2 shadow-md" size="sm" color="neutral" variant="outline" icon="i-lucide-arrow-down" @click="newest">Newest</UButton>
          <p class="h-5 truncate px-1 text-xs text-quiet" aria-live="off">{{ writers.length ? `${writers.slice(0, 3).join(', ')} ${writers.length === 1 ? 'is' : 'are'} writing…` : '' }}</p>
          <Composer v-if="here?.mayWrite" ref="composer" :channel="id" :placeholder :everyone="here.kind !== 'DIRECT'" @send="(d) => { heldBack = false; room.send(d) }" @edit-last="editLast" />
          <p v-else-if="here" class="rounded-xl border border-line bg-raised/50 px-4 py-3 text-sm text-quiet">{{ here.archived ? 'This chat is archived. You can read it, but nobody can write in it.' : !here.member ? 'You are reading along. Join to write here and to get its messages in your list.' : 'Only managers start messages here. You can answer in the thread of a message.' }}</p>
        </div>
      </template>
      <p class="sr-only" aria-live="polite">{{ spoken }}</p>
    </div>
    <div v-if="side" class="absolute inset-0 z-10 flex flex-col bg-panel @5xl:static @5xl:w-80 @5xl:shrink-0 @5xl:border-l @5xl:border-line" @keydown.esc="side = null">
      <ThreadPane v-if="side === 'thread' && room.thread.value && here" :key="room.thread.value.root.id" :room :about="here" :marked @close="side = null" />
      <AboutPane v-else-if="side === 'about' && here" :about="here" :title @close="side = null" />
      <PlacesPane v-else-if="side === 'pinned' || side === 'files'" :key="side" :channel="id" :what="side" @close="side = null" />
    </div>
  </section>
</template>
