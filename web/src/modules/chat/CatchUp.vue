<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { ref } from 'vue'
import { get, put } from '../../core/api'
import { attempt } from '../../core/ui/toast'
import { api, icons, linkTo, shortWhen, useRefresh, type Kind, type Message, type Place } from './chat'
import MarkedText from './MarkedText'
import PlaceList from './PlaceList.vue'

/** What was missed, chat by chat, with the way to each message. */
interface Missed { id: string; chat: string; kind: Kind; unread: number; upTo: number; people: string[]; points: { message: Message; why: string }[] }
const refresh = useRefresh()
const missed = useQuery({ queryKey: ['chat', 'catch-up'], queryFn: () => get<{ chats: Missed[]; threads: Place[] }>(`${api}/catch-up`) })
const busy = ref(false)
async function read(chats: Missed[]) {
  busy.value = true
  await attempt(async () => { for (const c of chats) await put(`${api}/channels/${c.id}/read`, { seq: c.upTo, back: false }) })
  await refresh()
  busy.value = false
}
const wrote = (c: Missed) => `${c.unread} ${c.unread === 1 ? 'message' : 'messages'} from ${c.people.slice(0, 5).join(', ')}${c.people.length > 5 ? ' and others' : ''}`
</script>

<template>
  <USkeleton v-if="!missed.data.value && !missed.error.value" class="h-40" aria-label="Loading" />
  <p v-else-if="missed.error.value" role="alert" class="text-sm text-bad">{{ missed.error.value.message }}</p>
  <UEmpty v-else-if="!missed.data.value!.chats.length && !missed.data.value!.threads.length" icon="i-lucide-check-check" title="You are up to date" description="What you miss appears here, with the messages that matter most first. Muted chats stay out." variant="naked" />
  <div v-else class="mx-auto max-w-3xl space-y-4">
    <div v-if="missed.data.value!.chats.length" class="flex items-center gap-3 text-sm"><p class="flex-1 text-quiet">The messages that most likely matter to you, from each chat with something new.</p><UButton size="sm" color="neutral" variant="outline" icon="i-lucide-check-check" :loading="busy" @click="read(missed.data.value!.chats)">Mark all as read</UButton></div>
    <section v-for="c in missed.data.value!.chats" :key="c.id" class="panel p-4 text-sm" :aria-label="c.chat">
      <header class="flex items-start gap-2">
        <UIcon :name="icons[c.kind]" class="mt-0.5 size-4 shrink-0 text-quiet" />
        <div class="min-w-0 flex-1"><RouterLink :to="`/chat/${c.id}`" class="font-semibold hover:underline">{{ c.chat }}</RouterLink><p class="text-xs text-quiet">{{ wrote(c) }}</p></div>
        <UButton size="xs" color="neutral" variant="ghost" icon="i-lucide-check" :aria-label="`Mark ${c.chat} as read`" :disabled="busy" @click="read([c])" />
      </header>
      <ul class="mt-3 space-y-1">
        <li v-for="p in c.points" :key="p.message.id" class="relative rounded-lg border-l-2 border-brand/40 px-3 py-1.5 hover:bg-raised/60">
          <p class="flex flex-wrap items-baseline gap-x-2"><RouterLink :to="linkTo(p.message)" class="font-medium after:absolute after:inset-0">{{ p.message.person }}</RouterLink><span class="text-xs text-quiet">{{ shortWhen(p.message.at) }}</span><span class="ml-auto text-xs text-brand">{{ p.why }}</span></p>
          <div class="line-clamp-3 break-words"><MarkedText :text="p.message.text || p.message.files.map((f) => f.name).join(', ') || 'Shared record'" :names="p.message.mentions.map((m) => m.name)" /></div>
        </li>
      </ul>
    </section>
    <section v-if="missed.data.value!.threads.length" class="panel p-2" aria-label="Threads with new answers"><h2 class="px-3 pt-2 text-sm font-semibold">Threads with new answers</h2><PlaceList :places="missed.data.value!.threads" answers /></section>
  </div>
</template>
