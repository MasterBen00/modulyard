<script setup lang="ts">
import { icons, linkTo, shortWhen, type Place } from './chat'
import MarkedText from './MarkedText'

/** Messages out of their chat, each with the way there. @prop plain without the name of the chat, when all are from the same */
defineProps<{ places: Place[]; plain?: boolean; answers?: boolean }>()
</script>

<template>
  <ul class="space-y-1">
    <li v-for="p in places" :key="p.message.id" class="relative rounded-lg px-3 py-2.5 text-sm hover:bg-raised/60">
      <p v-if="!plain" class="mb-0.5 flex items-center gap-1.5 text-xs text-quiet"><UIcon :name="icons[p.kind]" class="size-3.5" />{{ p.chat }}</p>
      <p class="flex flex-wrap items-baseline gap-x-2"><RouterLink :to="linkTo(p.message)" class="font-semibold after:absolute after:inset-0">{{ p.message.person }}</RouterLink><span class="text-xs text-quiet">{{ shortWhen(p.message.at) }}</span></p>
      <p v-if="p.message.deleted" class="text-quiet italic">Message deleted</p>
      <div v-else class="line-clamp-4 break-words"><MarkedText :text="p.message.text || p.message.files.map((f) => f.name).join(', ') || 'Shared record'" :names="p.message.mentions.map((m) => m.name)" /></div>
      <p v-if="answers" class="mt-1 text-xs font-medium text-brand">{{ p.message.replies }} {{ p.message.replies === 1 ? 'answer' : 'answers' }}<span class="font-normal text-quiet">, last {{ shortWhen(p.message.lastReplyAt!) }}</span></p>
    </li>
  </ul>
</template>
