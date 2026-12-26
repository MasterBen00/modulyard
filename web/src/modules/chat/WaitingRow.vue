<script setup lang="ts">
import { me } from '../../core/session'
import type { Draft } from './chat'
import MarkedText from './MarkedText'

/** A message on its way, or one that did not arrive. */
defineProps<{ draft: Draft }>()
const emit = defineEmits<{ again: []; drop: [] }>()
</script>

<template>
  <article class="flex gap-3 px-2 pt-2 pb-0.5" :class="!draft.failed && 'opacity-60'" :aria-label="draft.failed ? 'Message not sent' : 'Message on its way'">
    <span class="w-8 shrink-0"><UAvatar :alt="me?.name" size="md" /></span>
    <div class="min-w-0 flex-1 text-sm leading-relaxed">
      <p class="flex gap-2"><span class="font-semibold">{{ me?.name }}</span><span v-if="!draft.failed" class="text-xs leading-6 text-quiet">Sending…</span></p>
      <div class="break-words"><MarkedText :text="draft.text" :names="draft.mentions.map((p) => p.name)" /></div>
      <p v-if="draft.files.length || draft.links.length" class="text-quiet">{{ [...draft.files, ...draft.links].map((f) => f.name).join(', ') }}</p>
      <p v-if="draft.failed" role="alert" class="flex flex-wrap items-center gap-x-3 text-bad"><span>Not sent. {{ draft.failed }}</span><button type="button" class="link" @click="emit('again')">Try again</button><button type="button" class="link" @click="emit('drop')">Remove</button></p>
    </div>
  </article>
</template>
