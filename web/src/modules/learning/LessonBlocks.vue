<script setup lang="ts">
import { isLink, size } from './text'
import TextView from './TextView.vue'
import VideoPart from './VideoPart.vue'
import type { Block, FileNames } from './types'

/** @prop at where the files are, ending with a slash */
defineProps<{ blocks: Block[]; at: string; files?: FileNames }>()
</script>

<template>
  <div class="space-y-5">
    <template v-for="(b, i) in blocks" :key="i">
      <TextView v-if="b.type === 'TEXT' && b.text" :text="b.text" />
      <figure v-else-if="b.type === 'VIDEO' && b.file">
        <VideoPart :src="at + b.file" :title="b.text || 'Video'" :captions="b.captions ?? []" />
        <figcaption v-if="b.text" class="mt-1.5 text-sm text-quiet">{{ b.text }}</figcaption>
      </figure>
      <img v-else-if="b.type === 'PICTURE' && b.file" :src="at + b.file" :alt="b.text ?? ''" class="h-auto max-w-full rounded-lg" />
      <a v-else-if="b.type === 'FILE' && b.file" :href="at + b.file" target="_blank" class="panel flex items-center gap-3 px-4 py-3 text-sm hover:bg-raised"><UIcon name="i-lucide-paperclip" class="size-4 shrink-0 text-quiet" /><span class="min-w-0 flex-1 break-words"><span class="font-medium">{{ b.text || files?.[b.file]?.name || 'File' }}</span><span v-if="files?.[b.file]" class="block text-quiet">{{ files[b.file]!.name }}, {{ size(files[b.file]!.size) }}</span></span></a>
      <!-- Only a link: nothing from the other site is loaded before somebody opens it. -->
      <a v-else-if="b.type === 'LINK' && b.url && isLink(b.url)" :href="b.url" target="_blank" rel="noopener noreferrer" class="panel flex items-center gap-3 px-4 py-3 text-sm hover:bg-raised"><UIcon name="i-lucide-external-link" class="size-4 shrink-0 text-quiet" /><span class="min-w-0 flex-1"><span class="block font-medium break-words">{{ b.text || b.url }}</span><span class="block truncate text-quiet">{{ b.url }}</span></span></a>
    </template>
  </div>
</template>
