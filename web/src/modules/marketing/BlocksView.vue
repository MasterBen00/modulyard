<script setup lang="ts">
import { isLink, pieces, type Block } from './blocks'

/** Blocks on a page of our own. An email is drawn by the server instead. */
defineProps<{ blocks: Block[]; pictures: string }>()
const headings = { SMALL: 'text-base', MEDIUM: 'text-xl', LARGE: 'text-2xl' }
const widths = { SMALL: 'w-1/3', MEDIUM: 'w-2/3', LARGE: 'w-full' }
const spaces = { SMALL: 'h-1', MEDIUM: 'h-5', LARGE: 'h-10' }
</script>

<template>
  <div class="space-y-4">
    <div v-for="(b, i) in blocks" :key="i" :class="b.align === 'CENTER' && 'text-center'">
      <h2 v-if="b.type === 'HEADING'" class="font-semibold tracking-tight break-words" :class="headings[b.size ?? 'MEDIUM']">{{ b.text }}</h2>
      <p v-else-if="b.type === 'TEXT'" class="whitespace-pre-wrap break-words"><template v-for="(p, k) in pieces(b.text ?? '')" :key="k"><strong v-if="p.bold">{{ p.text }}</strong><a v-else-if="p.link" :href="p.link" class="link" rel="noopener">{{ p.text }}</a><template v-else>{{ p.text }}</template></template></p>
      <img v-else-if="b.type === 'IMAGE' && (b.picture || b.src?.startsWith('https://'))" :src="b.picture ? pictures + b.picture : b.src!" :alt="b.alt ?? ''" class="inline-block h-auto rounded-lg" :class="widths[b.size ?? 'MEDIUM']" />
      <UButton v-else-if="b.type === 'BUTTON' && b.link && isLink(b.link)" external :to="b.link">{{ b.text }}</UButton>
      <div v-else-if="b.type === 'COLUMNS'" class="grid gap-4 sm:grid-cols-2"><BlocksView :blocks="b.left ?? []" :pictures /><BlocksView :blocks="b.right ?? []" :pictures /></div>
      <hr v-else-if="b.type === 'DIVIDER'" class="border-line" />
      <div v-else-if="b.type === 'SPACE'" :class="spaces[b.size ?? 'MEDIUM']" />
    </div>
  </div>
</template>
