<script setup lang="ts">
import { nextTick, useTemplateRef } from 'vue'
import FormField from '../../core/ui/FormField.vue'

/** Text with a few marks: headings, bold, lists and links. */
defineProps<{ label: string; short?: boolean; error?: string }>()
const model = defineModel<string | null>({ required: true })
const area = useTemplateRef<HTMLTextAreaElement>('area')
async function write(make: (chosen: string) => string, line = false) {
  const at = area.value!
  const text = model.value ?? ''
  const end = at.selectionEnd
  const from = line ? text.lastIndexOf('\n', at.selectionStart - 1) + 1 : at.selectionStart
  const added = make(text.slice(from, end))
  model.value = text.slice(0, from) + added + text.slice(end)
  await nextTick()
  at.focus()
  at.setSelectionRange(from + added.length, from + added.length)
}
const list = (t: string) => t.split('\n').map((l) => `- ${l.replace(/^- /, '')}`).join('\n')
</script>

<template>
  <div>
    <FormField v-slot="x" :label :error><textarea :id="x.id" ref="area" v-model="model" class="input" :class="short ? 'min-h-20' : 'min-h-40'" maxlength="20000" :aria-describedby="x.describedby" /></FormField>
    <div class="mt-1.5 flex flex-wrap gap-1.5">
      <UButton size="xs" color="neutral" variant="outline" icon="i-lucide-bold" @click="write((t) => `**${t || 'bold words'}**`)">Bold</UButton>
      <UButton size="xs" color="neutral" variant="outline" icon="i-lucide-link" @click="write((t) => `[${t || 'words to press'}](/about)`)">Link</UButton>
      <UButton size="xs" color="neutral" variant="outline" icon="i-lucide-list" @click="write(list, true)">List</UButton>
      <UButton v-if="!short" size="xs" color="neutral" variant="outline" icon="i-lucide-heading" @click="write((t) => `## ${t || 'Heading'}`, true)">Heading</UButton>
    </div>
  </div>
</template>
