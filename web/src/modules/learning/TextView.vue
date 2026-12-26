<script setup lang="ts">
import { h, type FunctionalComponent } from 'vue'
import { parts, pieces } from './text'

defineProps<{ text: string }>()
/** Words with bold and links. Everything is text to the browser, so nothing typed can become a tag. */
const Words: FunctionalComponent<{ text: string }> = (p) => pieces(p.text).map((x) => (x.bold ? h('strong', x.text) : x.link ? h('a', { href: x.link, class: 'link', target: '_blank', rel: 'noopener noreferrer' }, x.text) : x.text))
Words.props = ['text']
</script>

<template>
  <div class="space-y-3 break-words">
    <template v-for="(p, i) in parts(text)" :key="i">
      <h3 v-if="p.kind === 'heading'" class="pt-1 text-lg font-semibold tracking-tight"><Words :text="p.lines[0]!" /></h3>
      <p v-else-if="p.kind === 'words'" class="whitespace-pre-line"><Words :text="p.lines.join('\n')" /></p>
      <component :is="p.kind === 'list' ? 'ul' : 'ol'" v-else class="space-y-1 pl-5" :class="p.kind === 'list' ? 'list-disc' : 'list-decimal'"><li v-for="(l, k) in p.lines" :key="k"><Words :text="l" /></li></component>
    </template>
  </div>
</template>
