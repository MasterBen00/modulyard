<script setup lang="ts">
import { ref, type Component } from 'vue'
import PageHeader from '../../core/ui/PageHeader.vue'
import { attempt } from '../../core/ui/toast'

// Each example is a file of its own. It runs here, and its text is shown, so the two are always the same.
const running = import.meta.glob<{ default: Component }>('./examples/*.vue', { eager: true })
const texts = import.meta.glob<string>('./examples/*.vue', { eager: true, query: '?raw', import: 'default' })
const all = Object.keys(running).sort().map((path) => {
  const [, about = '', code = ''] = /^<!-- (.*?) -->\s*([\s\S]*)$/.exec(texts[path]!) ?? []
  // An example lies one folder deeper than the page of a module.
  return { title: path.replace(/^.*\/\d+ |\.vue$/g, ''), about, code: code.trim().replaceAll("'../../../core/", "'../../core/"), part: running[path]!.default }
})
const copy = (text: string) => attempt(() => navigator.clipboard.writeText(text), 'Copied')
const open = ref<string | null>(null)
const anchor = (title: string) => title.toLowerCase().replaceAll(' ', '-')
</script>

<template>
  <PageHeader title="Screen parts" note="What the screens of this app are made of. Copy the text of a part into a page of your own module." />
  <div class="grid gap-6 lg:grid-cols-[12rem_minmax(0,1fr)]">
    <nav class="hidden lg:block" aria-label="Parts"><ul class="sticky top-4 space-y-2 text-sm"><li v-for="p in all" :key="p.title"><a class="text-quiet hover:text-ink" :href="`#${anchor(p.title)}`">{{ p.title }}</a></li></ul></nav>
    <div class="min-w-0 space-y-6">
      <section v-for="p in all" :id="anchor(p.title)" :key="p.title" class="panel scroll-mt-4" :aria-label="p.title">
        <div class="p-5 sm:p-6">
          <h2 class="font-semibold">{{ p.title }}</h2>
          <p class="mt-1 mb-5 text-sm text-quiet">{{ p.about }}</p>
          <component :is="p.part" />
        </div>
        <div class="flex flex-wrap gap-2 border-t border-line px-5 py-3 sm:px-6">
          <UButton size="sm" color="neutral" variant="outline" icon="i-lucide-code-xml" :aria-expanded="open === p.title" @click="open = open === p.title ? null : p.title">{{ open === p.title ? 'Hide the text' : 'Show the text' }}</UButton>
          <UButton size="sm" color="neutral" variant="ghost" icon="i-lucide-copy" @click="copy(p.code)">Copy</UButton>
        </div>
        <pre v-if="open === p.title" class="overflow-x-auto border-t border-line bg-raised/50 p-5 text-xs leading-relaxed sm:p-6" tabindex="0"><code>{{ p.code }}</code></pre>
      </section>
    </div>
  </div>
</template>
