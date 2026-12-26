<script setup lang="ts">
import { computed, ref } from 'vue'
import FileButton from '../../core/ui/FileButton.vue'
import FormField from '../../core/ui/FormField.vue'
import { useForm } from '../../core/ui/form'
import { blockKinds, type Block } from './types'
import { clock, readCaptions } from './captions'
import { sendFile } from './upload'

const props = defineProps<{ blocks: Block[]; course: string; names: Record<string, string> }>()
type Usual = Exclude<Block['type'], 'PACKAGE'>
// A course package has a place of its own on the page of its lesson, and always stands last.
const shown = computed(() => props.blocks.filter((b): b is Block & { type: Usual } => b.type !== 'PACKAGE'))
const items = (Object.keys(blockKinds) as Block['type'][]).filter((t) => t !== 'PACKAGE').map((t) => ({ label: blockKinds[t].title, icon: blockKinds[t].icon, onSelect: () => props.blocks.splice(shown.value.length, 0, { type: t, text: '', file: null, url: null }) }))
const accept = { VIDEO: '.mp4,.m4v,.webm', PICTURE: '.png,.jpg,.jpeg,.gif,.webp', FILE: '.pdf,.txt,.csv,.docx,.xlsx,.pptx,.doc,.xls,.ppt,.zip,.png,.jpg,.jpeg' }
const labels = { VIDEO: 'What the video is about', PICTURE: 'What the picture shows, for people who cannot see it', FILE: 'Name of the file for learners', LINK: 'Words of the link' }
function move(from: number, by: number) { const [b] = props.blocks.splice(from, 1); props.blocks.splice(from + by, 0, b!) }
const sending = ref<{ block: Block; percent: number }>()
const form = useForm()
async function send(event: Event, block: Block) {
  const input = event.target as HTMLInputElement
  const file = input.files?.[0]
  input.value = ''
  if (!file) return
  sending.value = { block, percent: 0 }
  await form.submit(async () => {
    const id = await sendFile(`/api/m/learning/courses/${props.course}/files`, '/api/m/learning/files', file, (percent) => (sending.value = { block, percent }))
    props.names[id] = file.name
    block.file = id
    if (!block.text && block.type !== 'PICTURE') block.text = file.name.replace(/\.[^.]+$/, '')
  })
  sending.value = undefined
}
async function captions(event: Event, block: Block) {
  const input = event.target as HTMLInputElement
  const file = input.files?.[0]
  input.value = ''
  if (!file) return
  await form.submit(async () => { block.captions = readCaptions(await file.text()) })
}
</script>

<template>
  <div class="space-y-3">
    <div v-for="(b, i) in shown" :key="i" class="rounded-lg border border-line p-3" role="group" :aria-label="`${blockKinds[b.type].title}, place ${i + 1}`">
      <div class="mb-2 flex items-center gap-1"><UIcon :name="blockKinds[b.type].icon" class="size-4 text-quiet" /><span class="flex-1 text-sm font-medium">{{ blockKinds[b.type].title }}</span>
        <UButton size="xs" color="neutral" variant="ghost" icon="i-lucide-arrow-up" :disabled="!i" :aria-label="`Move block ${i + 1} up`" @click="move(i, -1)" /><UButton size="xs" color="neutral" variant="ghost" icon="i-lucide-arrow-down" :disabled="i === shown.length - 1" :aria-label="`Move block ${i + 1} down`" @click="move(i, 1)" /><UButton size="xs" color="neutral" variant="ghost" icon="i-lucide-trash-2" :aria-label="`Remove block ${i + 1}`" @click="blocks.splice(i, 1)" /></div>
      <template v-if="b.type === 'TEXT'"><textarea v-model="b.text" class="input min-h-36" maxlength="20000" :aria-label="`Text of block ${i + 1}`" /><p class="mt-1.5 text-sm text-quiet">Use ## for a heading, - for a list, 1. for steps, **bold** and [words](https://example.com).</p></template>
      <div v-else class="space-y-3">
        <FormField v-if="b.type === 'LINK'" v-slot="x" label="Address" help="A video on another site works as a link, too. Nothing is loaded from there before somebody opens it."><input :id="x.id" v-model="b.url" type="url" class="input" maxlength="2000" placeholder="https://" :aria-describedby="x.describedby" /></FormField>
        <div v-else class="flex flex-wrap items-center gap-3 text-sm"><span v-if="b.file" class="min-w-0 break-words">{{ names[b.file] ?? 'File' }}</span><FileButton :label="sending?.block === b ? `Sending, ${sending.percent}%` : b.file ? 'Replace' : 'Choose a file'" :accept="accept[b.type]" :busy="!!sending" @change="send($event, b)" /><span v-if="b.type === 'VIDEO' && !b.file" class="text-quiet">MP4 or WebM, up to 1 GB.</span></div>
        <FormField v-slot="x" :label="labels[b.type]"><input :id="x.id" v-model="b.text" class="input" maxlength="300" /></FormField>
        <div v-if="b.type === 'VIDEO'" class="text-sm">
          <div class="flex flex-wrap items-center gap-3"><FileButton :label="b.captions?.length ? 'Replace the captions' : 'Add captions'" icon="i-lucide-captions" accept=".vtt,.srt" @change="captions($event, b)" />
            <UButton v-if="b.captions?.length" color="neutral" variant="ghost" @click="b.captions = null">Remove the captions</UButton><span v-else class="text-quiet">A .vtt or .srt file. Learners can read along, too.</span></div>
          <details v-if="b.captions?.length" class="mt-3"><summary class="cursor-pointer">{{ b.captions.length }} captions, to correct</summary>
            <ol class="mt-2 max-h-80 space-y-2 overflow-y-auto pr-1"><li v-for="(c, n) in b.captions" :key="n" class="flex items-start gap-2"><span class="w-14 shrink-0 pt-2 text-quiet tabular-nums">{{ clock(c.at) }}</span><input v-model="c.text" class="input" maxlength="500" :aria-label="`Caption at ${clock(c.at)}`" /></li></ol>
          </details>
        </div>
      </div>
    </div>
    <p v-if="form.problem.value" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
    <UDropdownMenu :items><UButton color="neutral" variant="outline" icon="i-lucide-plus">Add a block</UButton></UDropdownMenu>
  </div>
</template>
