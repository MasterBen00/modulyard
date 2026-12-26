<script setup lang="ts">
import { iconOf } from '../../core/menu'
import type { Card } from './chat'

/** A record as this person may see it, which can differ from what others in the chat see. */
defineProps<{ card: Card }>()
const made = { TASK: 'Turned into a task', TICKET: 'Turned into a ticket', NOTE: 'Noted' }
</script>

<template>
  <div v-if="!card.open" class="flex w-fit max-w-full items-center gap-2.5 rounded-lg border border-dashed border-edge px-3 py-2 text-sm text-quiet"><UIcon name="i-lucide-lock" class="size-4 shrink-0" />A record is shared here. You cannot open this.</div>
  <RouterLink v-else :to="`/r/${card.type}/${card.id}`" class="flex w-fit max-w-full items-start gap-2.5 rounded-lg border border-line bg-panel px-3 py-2 text-sm hover:bg-raised">
    <UIcon :name="iconOf(card.type)" class="mt-0.5 size-4 shrink-0 text-brand" />
    <span class="min-w-0">
      <span class="block text-xs text-quiet">{{ card.made ? `${made[card.made]} · ` : '' }}{{ card.typeTitle }}{{ card.archived ? ' · Archived' : '' }}</span>
      <span class="block font-medium break-words">{{ card.name }}</span>
      <span v-if="card.lines.length" class="block text-xs break-words text-quiet">{{ card.lines.map((l) => `${l.title}: ${l.value}`).join(' · ') }}</span>
    </span>
  </RouterLink>
</template>
