<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get } from '../../core/api'
import type { Rec, RecordType } from '../../core/records/types'
import { can, me } from '../../core/session'
import { api, icons, linkTo, shortWhen, type Found, type Place } from './chat'
import NewChatDialog from './NewChatDialog.vue'

/** Chats about a record of any module, as far as this person can open them. */
const props = defineProps<{ type: RecordType; record: Rec }>()
const on = computed(() => can('chat.message.create') && !!me.value?.modules.includes('chat'))
const { data } = useQuery({ queryKey: computed(() => ['chat', 'of', props.record.id]), queryFn: () => get<{ chats: Found[]; messages: Place[] }>(`${api}/about/${props.type.key}/${props.record.id}`), enabled: on })
const starting = ref(false)
</script>

<template>
  <section v-if="on" class="panel p-4 text-sm" aria-label="Team chat">
    <div class="mb-1 flex items-center justify-between gap-2"><h2 class="font-semibold">Team chat</h2><UButton v-if="can('chat.channel.create')" size="sm" color="neutral" variant="outline" @click="starting = true">Start a chat</UButton></div>
    <USkeleton v-if="!data" class="h-8" aria-label="Loading" />
    <p v-else-if="!data.chats.length && !data.messages.length" class="text-quiet">No chat that you can open is about this.</p>
    <ul v-else class="divide-y divide-line">
      <li v-for="c in data.chats" :key="c.id" class="flex items-center gap-2 py-1.5"><UIcon :name="icons[c.kind]" class="size-4 shrink-0 text-quiet" /><RouterLink :to="`/chat/${c.id}`" class="link min-w-0 flex-1 truncate">{{ c.name }}</RouterLink><span class="text-quiet">{{ c.archived ? 'Archived' : `${c.people} ${c.people === 1 ? 'person' : 'people'}` }}</span></li>
      <li v-for="p in data.messages" :key="p.message.id" class="py-1.5"><RouterLink :to="linkTo(p.message)" class="link block truncate">{{ p.message.text || 'Shared record' }}</RouterLink><span class="text-quiet">{{ p.message.person }} in {{ p.chat }}, {{ shortWhen(p.message.at) }}</span></li>
    </ul>
    <NewChatDialog v-if="starting" kind="CHANNEL" :about="{ type: type.key, id: record.id, name: String(record.values[type.nameField] ?? '') }" @close="starting = false" />
  </section>
</template>
