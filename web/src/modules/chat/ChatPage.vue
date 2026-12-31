<script setup lang="ts">
import { askTranslate } from './translate'
import type { DropdownMenuItem } from '@nuxt/ui'
import { useQuery } from '@tanstack/vue-query'
import { computed, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { get, post } from '../../core/api'
import NotFound from '../../core/NotFound.vue'
import { can, me } from '../../core/session'
import { usePageTitle } from '../../core/ui/title'
import BrowseDialog from './BrowseDialog.vue'
import CatchUp from './CatchUp.vue'
import { api, homeQuery, icons, linkTo, quietRow, shortWhen, titleOf, type Hit, type Place, type Row } from './chat'
import ChatRoom from './ChatRoom.vue'
import NewChatDialog from './NewChatDialog.vue'
import PlaceList from './PlaceList.vue'
import QuietDialog from './QuietDialog.vue'

const route = useRoute()
const allowed = computed(() => can('chat.message.create'))
const home = useQuery({ ...homeQuery, enabled: allowed })
const id = computed(() => (route.params.id as string) || '')
const view = computed(() => (id.value ? null : (route.query.view as 'threads' | 'saved' | 'catch-up' | undefined) ?? null))
const viewTitle = computed(() => (view.value === 'threads' ? 'Threads' : view.value === 'saved' ? 'Saved' : 'Catch up'))
usePageTitle(() => {
  const room = home.data.value?.channels.find((r) => r.id === id.value)
  return room ? titleOf(room) : view.value ? viewTitle.value : 'Team chat'
})
const dialog = ref<'MESSAGE' | 'CHANNEL' | 'browse' | 'quiet' | null>(null)

const search = ref('')
const wanted = ref('')
let timer = 0
watch(search, (text) => { clearTimeout(timer); timer = window.setTimeout(() => (wanted.value = text.trim()), 300) })
const hits = useQuery({ queryKey: computed(() => ['chat', 'search', wanted.value]), queryFn: () => post<Hit[]>(`${api}/search`, { text: wanted.value }), enabled: computed(() => wanted.value.length > 1), staleTime: 10_000 })
const places = useQuery({ queryKey: computed(() => ['chat', view.value]), queryFn: () => get<Place[]>(`${api}/${view.value}`), enabled: computed(() => !!view.value && view.value !== 'catch-up') })

const groups = computed(() => {
  const rows = home.data.value?.channels ?? []
  const channel = (r: Row) => r.kind !== 'DIRECT' && r.kind !== 'GROUP'
  return [
    { title: 'Channels', rows: rows.filter((r) => channel(r) && !r.archived) },
    { title: 'Direct messages', rows: rows.filter((r) => !channel(r) && !r.archived).sort((a, b) => b.lastAt.localeCompare(a.lastAt)) },
    { title: 'Archived', rows: rows.filter((r) => r.archived) },
  ].filter((g) => g.rows.length)
})
const more = computed<DropdownMenuItem[]>(() => home.data.value?.guest ? [{ label: 'Quiet hours', icon: 'i-lucide-moon', onSelect: () => void (dialog.value = 'quiet') }] : [
  { label: 'New message', icon: 'i-lucide-pencil', onSelect: () => void (dialog.value = 'MESSAGE') },
  ...(home.data.value?.mayStart ? [{ label: 'New channel', icon: 'i-lucide-plus', onSelect: () => void (dialog.value = 'CHANNEL') }] : []),
  { label: 'Browse channels', icon: 'i-lucide-compass', onSelect: () => void (dialog.value = 'browse') },
  { label: 'Quiet hours', icon: 'i-lucide-moon', onSelect: () => void (dialog.value = 'quiet') },
])
const number = (n: number) => (n > 99 ? '99+' : String(n))
/** Counted for the eye and for the ear alike. */
const countFor = (r: Row) => (quietRow(r) ? 0 : r.kind === 'DIRECT' || r.kind === 'GROUP' ? r.unread : r.mentions)
const label = (r: Row) => `${titleOf(r)}${r.unread ? `, ${number(r.unread)} unread` : ''}${r.mentions ? `, ${number(r.mentions)} for you` : ''}${quietRow(r) ? ', muted' : ''}`
const item = 'flex items-center gap-2.5 rounded-lg px-2.5 py-1.5 text-sm'
/** The part of a found message that was looked for. */
function parts(text: string) {
  const at = text.toLowerCase().indexOf(wanted.value.toLowerCase())
  return at < 0 ? [text, '', ''] : [text.slice(0, at), text.slice(at, at + wanted.value.length), text.slice(at + wanted.value.length)]
}
void askTranslate()
</script>

<template>
  <NotFound v-if="!allowed" />
  <div v-else class="@container -mx-4 -my-6 sm:-mx-6 lg:m-0">
    <div class="flex h-[calc(100dvh-3.5rem)] overflow-hidden bg-panel lg:h-[calc(100dvh-7.5rem)] lg:rounded-xl lg:border lg:border-line lg:shadow-xs">
      <nav class="w-full min-w-0 shrink-0 flex-col border-line @3xl:flex @3xl:w-64 @3xl:border-r" :class="id || view ? 'hidden' : 'flex'" aria-label="Chats">
        <div class="flex h-14 shrink-0 items-center gap-2 border-b border-line px-3">
          <component :is="id || view ? 'h2' : 'h1'" class="flex-1 px-1 font-semibold">Team chat</component>
          <UDropdownMenu :items="more" :content="{ align: 'end' }"><UButton size="sm" icon="i-lucide-plus" aria-label="New chat and more" /></UDropdownMenu>
        </div>
        <div class="px-3 pt-3"><input v-model="search" type="search" class="input" placeholder="Search messages" aria-label="Search messages" @keydown.esc="search = ''" /></div>
        <div v-if="search.trim().length > 1" class="min-h-0 flex-1 overflow-y-auto p-2" aria-live="polite">
          <p v-if="hits.error.value" role="alert" class="px-2 text-sm text-bad">{{ hits.error.value.message }}</p>
          <p v-else-if="!hits.data.value || wanted !== search.trim()" class="px-2 text-sm text-quiet">Searching…</p>
          <p v-else-if="!hits.data.value.length" class="px-2 text-sm text-quiet">Nothing found in the chats you can open.</p>
          <ul v-else class="space-y-0.5"><li v-for="h in hits.data.value" :key="h.id"><RouterLink :to="linkTo(h)" class="block rounded-lg px-2.5 py-2 text-sm hover:bg-raised">
            <span class="flex items-center gap-1.5 text-xs text-quiet"><UIcon :name="icons[h.kind]" class="size-3.5 shrink-0" /><span class="truncate">{{ h.chat }}</span><span class="ml-auto shrink-0">{{ shortWhen(h.at) }}</span></span>
            <span class="font-medium">{{ h.person }}</span>
            <span class="line-clamp-3 break-words text-quiet">{{ parts(h.snippet)[0] }}<mark v-if="parts(h.snippet)[1]" class="rounded bg-brand/15 text-ink">{{ parts(h.snippet)[1] }}</mark>{{ parts(h.snippet)[2] }}<span v-if="h.file" class="block truncate"><UIcon name="i-lucide-paperclip" class="mr-1 inline size-3.5 align-text-bottom" />{{ h.file }}</span></span>
          </RouterLink></li></ul>
        </div>
        <div v-else class="min-h-0 flex-1 overflow-y-auto p-2">
          <RouterLink to="/chat?view=catch-up" :class="[item, view === 'catch-up' ? 'bg-raised font-medium' : 'hover:bg-raised/60']"><UIcon name="i-lucide-list-checks" class="size-4 text-quiet" />Catch up</RouterLink>
          <RouterLink to="/chat?view=threads" :class="[item, view === 'threads' ? 'bg-raised font-medium' : 'hover:bg-raised/60']"><UIcon name="i-lucide-message-square-text" class="size-4 text-quiet" />Threads<UBadge v-if="home.data.value?.threads" size="sm" class="ml-auto rounded-full">{{ number(home.data.value.threads) }}</UBadge></RouterLink>
          <RouterLink to="/chat?view=saved" :class="[item, view === 'saved' ? 'bg-raised font-medium' : 'hover:bg-raised/60']"><UIcon name="i-lucide-bookmark" class="size-4 text-quiet" />Saved</RouterLink>
          <p v-if="home.error.value" role="alert" class="p-2.5 text-sm text-bad">{{ home.error.value.message }}</p>
          <div v-else-if="!home.data.value" class="space-y-2 p-2.5" aria-label="Loading"><USkeleton v-for="n in 6" :key="n" class="h-6" /></div>
          <section v-for="g in groups" :key="g.title" class="mt-4" :aria-label="g.title">
            <h2 class="px-2.5 pb-1 text-xs font-medium text-quiet">{{ g.title }}</h2>
            <RouterLink v-for="r in g.rows" :key="r.id" :to="`/chat/${r.id}`" :aria-label="label(r)" :aria-current="r.id === id ? 'page' : undefined" :class="[item, r.id === id ? 'bg-raised' : 'hover:bg-raised/60', r.unread && !quietRow(r) ? 'font-semibold' : r.id === id ? 'font-medium' : quietRow(r) && 'text-quiet']">
              <UAvatar v-if="r.kind === 'DIRECT'" :alt="r.with[0] ?? me?.name" size="3xs" /><UIcon v-else :name="icons[r.kind]" class="size-4 shrink-0 text-quiet" />
              <span class="min-w-0 flex-1 truncate">{{ titleOf(r) }}</span>
              <UIcon v-if="quietRow(r)" name="i-lucide-bell-off" class="size-3.5 text-quiet" />
              <UBadge v-if="countFor(r)" size="sm" class="rounded-full tabular-nums">{{ number(countFor(r)) }}</UBadge><span v-else-if="r.unread && !quietRow(r)" class="size-2 rounded-full bg-brand" />
            </RouterLink>
          </section>
          <p v-if="home.data.value && !groups.length" class="p-2.5 text-sm text-quiet">You are in no chat yet. <template v-if="!home.data.value.guest"><button type="button" class="link" @click="dialog = 'MESSAGE'">Write to somebody</button> or <button type="button" class="link" @click="dialog = 'browse'">browse the channels</button>.</template></p>
        </div>
      </nav>

      <ChatRoom v-if="id" :id :key="id" />
      <section v-else-if="view" class="flex min-w-0 flex-1 flex-col" :aria-label="viewTitle">
        <header class="flex h-14 shrink-0 items-center gap-2 border-b border-line px-3"><UButton class="@3xl:hidden" color="neutral" variant="ghost" icon="i-lucide-arrow-left" to="/chat" aria-label="All chats" /><h1 class="px-1 font-semibold">{{ viewTitle }}</h1></header>
        <div class="min-h-0 flex-1 overflow-y-auto p-3">
          <CatchUp v-if="view === 'catch-up'" />
          <USkeleton v-else-if="!places.data.value" class="h-20" aria-label="Loading" />
          <UEmpty v-else-if="!places.data.value.length" :icon="view === 'threads' ? 'i-lucide-message-square-text' : 'i-lucide-bookmark'" :title="view === 'threads' ? 'No threads yet' : 'Nothing saved'" :description="view === 'threads' ? 'Threads that you started, answered or were mentioned in appear here.' : 'Save a message to find it again. Only you see what you saved.'" variant="naked" />
          <PlaceList v-else :places="places.data.value" :answers="view === 'threads'" />
        </div>
      </section>
      <UEmpty v-else class="m-auto hidden @3xl:flex" icon="i-lucide-messages-square" title="Choose a chat" :description="home.data.value?.guest ? 'You see the chats you were invited to.' : 'Or write to somebody new.'" variant="naked" :actions="home.data.value?.guest ? [] : [{ label: 'New message', onClick: () => void (dialog = 'MESSAGE') }]" />
    </div>
    <NewChatDialog v-if="dialog === 'MESSAGE' || dialog === 'CHANNEL'" :kind="dialog" :may-announce="home.data.value?.mayAnnounce" @close="dialog = null" />
    <BrowseDialog v-else-if="dialog === 'browse'" @close="dialog = null" />
    <QuietDialog v-else-if="dialog === 'quiet' && home.data.value" :quiet="home.data.value.quiet" @close="dialog = null" />
  </div>
</template>
