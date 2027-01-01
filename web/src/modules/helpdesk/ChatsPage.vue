<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, nextTick, onBeforeUnmount, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { get, post, remove } from '../../core/api'
import { formatMoment } from '../../core/format'
import PageHeader from '../../core/ui/PageHeader.vue'
import { attempt } from '../../core/ui/toast'

/** All live chats side by side. Whoever has this page open takes chats. */
interface Chat { id: string; number: string; name: string | null; state: string; person: string | null; here: boolean; writing: boolean; page: string | null; last: string; waits: boolean; at: string }
interface Message { id: string; kind: 'CUSTOMER' | 'REPLY' | 'NOTE'; name: string | null; text: string; sentTo: string | null; at: string }
const route = useRoute()
const router = useRouter()
const client = useQueryClient()
const { data, error } = useQuery({ queryKey: ['helpdesk', 'chats'], queryFn: () => post<Chat[]>('/api/m/helpdesk/chats'), refetchInterval: 4000, refetchIntervalInBackground: true })
onBeforeUnmount(() => { void remove('/api/m/helpdesk/chats').catch(() => undefined) })
const id = computed(() => (typeof route.query.chat === 'string' ? route.query.chat : ''))
const chat = computed(() => data.value?.find((c) => c.id === id.value))
const open = (next: string) => router.replace({ query: next ? { chat: next } : {} })
const talk = useQuery({ queryKey: computed(() => ['ticket', id.value]), queryFn: () => get<{ messages: Message[] }>(`/api/m/helpdesk/tickets/${id.value}`), enabled: computed(() => !!id.value), refetchInterval: 4000 })
const list = ref<HTMLElement>()
watch(() => talk.data.value?.messages.length, async () => { await nextTick(); list.value?.scrollTo({ top: list.value.scrollHeight }) })

const drafts = ref<Record<string, string>>({})
const text = computed({ get: () => drafts.value[id.value] ?? '', set: (value) => { drafts.value[id.value] = value } })
let told = 0
function typing() {
  if (Date.now() - told < 5000) return
  told = Date.now()
  void post(`/api/m/helpdesk/tickets/${id.value}/here`, { writing: true }).catch(() => undefined)
}
const busy = ref(false)
async function send(then: 'WAITING' | 'SOLVED') {
  if (!text.value.trim() || busy.value) return
  busy.value = true
  const on = id.value
  if (await attempt(() => post(`/api/m/helpdesk/tickets/${on}/reply`, { text: drafts.value[on], then }))) { delete drafts.value[on]; if (then === 'SOLVED') void open('') }
  told = 0
  void post(`/api/m/helpdesk/tickets/${on}/here`, { writing: false }).catch(() => undefined)
  busy.value = false
  await Promise.all([client.invalidateQueries({ queryKey: ['helpdesk', 'chats'] }), client.invalidateQueries({ queryKey: ['ticket', on] })])
}
</script>

<template>
  <PageHeader title="Live chats" note="While this page is open, customers see that somebody is here." />
  <p v-if="error" role="alert" class="panel p-5 text-bad">{{ error.message }}</p>
  <USkeleton v-else-if="!data" class="h-96 rounded-xl" aria-label="Loading" />
  <div v-else class="panel grid h-[calc(100dvh-13rem)] min-h-96 overflow-hidden text-sm md:grid-cols-[18rem_minmax(0,1fr)]">
    <ul class="divide-y divide-line overflow-y-auto border-line md:border-r" :class="id && 'max-md:hidden'" aria-label="Chats">
      <li v-for="c in data" :key="c.id"><button type="button" class="block w-full px-4 py-3 text-left hover:bg-raised" :class="c.id === id && 'bg-raised'" :aria-current="c.id === id" @click="open(c.id)">
        <span class="flex items-center gap-2"><span class="size-2 shrink-0 rounded-full" :class="c.here ? 'bg-success' : 'bg-edge'" :title="c.here ? 'Is here' : 'Left'" /><span class="min-w-0 flex-1 truncate font-medium">{{ c.name }}</span><UBadge v-if="c.waits" size="sm" color="warning" variant="subtle" class="rounded-full">Waits</UBadge></span>
        <span class="mt-0.5 block truncate text-quiet">{{ c.writing ? 'is typing…' : c.last }}</span><span v-if="c.person" class="block truncate text-xs text-quiet">{{ c.person }}</span>
      </button></li>
      <li v-if="!data.length" class="p-6 text-center text-quiet">No chats now. They appear here by themselves.</li>
    </ul>
    <div v-if="id" class="flex min-h-0 flex-col">
      <header class="flex items-center gap-3 border-b border-line px-4 py-2.5"><UButton class="md:hidden" color="neutral" variant="ghost" icon="i-lucide-arrow-left" aria-label="All chats" @click="open('')" /><div class="min-w-0 flex-1"><p class="truncate font-semibold">{{ chat?.name }}</p><p class="truncate text-quiet">{{ chat ? (chat.here ? 'Is here' : 'Left. Your answer goes out by email.') : '' }}{{ chat?.page ? ` ${chat.page}` : '' }}</p></div><RouterLink class="link shrink-0" :to="`/r/helpdesk.ticket/${id}`">{{ chat?.number ?? 'Open ticket' }}</RouterLink></header>
      <div ref="list" class="flex-1 space-y-3 overflow-y-auto p-4" role="log" aria-label="Messages">
        <div v-for="m in talk.data.value?.messages" :key="m.id" class="flex flex-col" :class="m.kind === 'CUSTOMER' ? 'items-start' : 'items-end'">
          <p class="max-w-[80%] rounded-2xl px-3.5 py-2 break-words whitespace-pre-wrap" :class="m.kind === 'CUSTOMER' ? 'bg-raised' : m.kind === 'NOTE' ? 'border border-warning/40 bg-warning/10' : 'bg-brand text-white dark:text-black'">{{ m.text }}</p>
          <p class="mt-0.5 px-1 text-xs text-quiet">{{ m.kind === 'NOTE' ? 'Private note, ' : m.name ? `${m.name}, ` : '' }}{{ formatMoment(m.at) }}</p>
        </div>
        <p v-if="chat?.writing" role="status" class="text-quiet">{{ chat.name }} is typing…</p>
      </div>
      <form class="border-t border-line p-3" @submit.prevent="send('WAITING')"><textarea v-model="text" class="input max-h-40 min-h-16" maxlength="20000" aria-label="Your answer" placeholder="Write an answer" @input="typing" @keydown.enter.exact.prevent="send('WAITING')" /><div class="mt-2 flex flex-wrap gap-2"><UButton type="submit" icon="i-lucide-send" :disabled="!text.trim()" :loading="busy">Send</UButton><UButton color="neutral" variant="outline" :disabled="!text.trim() || busy" @click="send('SOLVED')">Send and end</UButton></div></form>
    </div>
    <p v-else class="self-center text-center text-quiet max-md:hidden">Choose a chat.</p>
  </div>
</template>
