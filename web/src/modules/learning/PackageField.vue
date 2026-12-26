<script setup lang="ts">
import { computed, ref } from 'vue'
import { post, Problem } from '../../core/api'
import FileButton from '../../core/ui/FileButton.vue'
import type { Block, Pack } from './types'
import { sendFile } from './upload'

/** The zip file that another tool exported. @prop names what files are called, by id */
const props = defineProps<{ blocks: Block[]; course: string; names: Record<string, string> }>()
const emit = defineEmits<{ title: [string]; more: [{ title: string; block: Block }[]] }>()
const block = computed(() => props.blocks.find((b) => b.type === 'PACKAGE'))
const pack = ref<Pack | null>(null)
const percent = ref<number | null>(null)
const problem = ref('')
const API = '/api/m/learning'
const make = (p: Pack, i: number): Block => ({ type: 'PACKAGE', text: p.items[i]!.title, file: p.file, url: p.items[i]!.address })
function use(i: number) {
  const old = props.blocks.findIndex((b) => b.type === 'PACKAGE')
  if (old >= 0) props.blocks.splice(old, 1)
  props.blocks.push(make(pack.value!, i))
  emit('title', pack.value!.items[i]!.title)
}
async function choose(event: Event) {
  const input = event.target as HTMLInputElement
  const file = input.files?.[0]
  input.value = ''
  if (!file) return
  problem.value = ''
  percent.value = 0
  try {
    const id = await sendFile(`${API}/courses/${props.course}/files`, `${API}/files`, file, (p) => { percent.value = p })
    pack.value = await post<Pack>(`${API}/courses/${props.course}/packages`, { file: id })
    props.names[id] = file.name
    use(0)
  } catch (e) {
    problem.value = e instanceof Problem ? (e.fields.file ?? e.message) : 'The file could not be sent.'
  }
  percent.value = null
}
const rest = () => { emit('more', pack.value!.items.slice(1).map((x, i) => ({ title: x.title, block: make(pack.value!, i + 1) }))); use(0); pack.value = { ...pack.value!, items: pack.value!.items.slice(0, 1) } }
</script>

<template>
  <div class="space-y-3 border-t border-line pt-5">
    <h3 class="text-sm font-semibold">Course package</h3>
    <p class="text-sm text-quiet">A zip file that another course tool exported as SCORM 1.2, SCORM 2004 or xAPI, up to 100 MB. The lesson is done when the course itself says so.</p>
    <p v-if="block" class="flex items-center gap-2 text-sm"><UIcon name="i-lucide-package-check" class="size-4 shrink-0 text-success" /><span class="min-w-0 break-words">{{ block.text }}<span v-if="names[block.file!]" class="text-quiet">, {{ names[block.file!] }}</span></span></p>
    <FileButton :label="block ? 'Choose another package' : 'Choose the zip file'" accept=".zip" :busy="percent !== null" @change="choose" />
    <p v-if="percent !== null" role="status" class="text-sm text-quiet">{{ percent < 100 ? `${percent}% sent` : 'Looking into the package' }}</p>
    <p v-if="problem" role="alert" class="text-sm text-bad">{{ problem }}</p>
    <div v-if="pack && pack.items.length > 1" class="rounded-lg border border-line p-3 text-sm"><p>This package has {{ pack.items.length }} parts. This lesson is the first one.</p><UButton class="mt-2" size="sm" color="neutral" variant="outline" icon="i-lucide-plus" @click="rest">Add a lesson for each of the others</UButton></div>
  </div>
</template>
