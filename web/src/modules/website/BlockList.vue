<script setup lang="ts">
import { computed, nextTick, ref, useTemplateRef, watch } from 'vue'
import BlockFields from './BlockFields.vue'
import { fresh, kinds, moved, summary, wrongBlocks, type Block, type Kind } from './blocks'

/** The blocks of a page in order. Drag them, or use the arrow keys on the handle. */
const props = defineProps<{ fields: Record<string, string> }>()
const blocks = defineModel<Block[]>({ required: true })
const open = ref<number | null>(null)
const dragged = ref<number | null>(null)
const over = ref<number | null>(null)
const said = ref('')
const list = useTemplateRef<HTMLUListElement>('list')
const wrong = computed(() => wrongBlocks(props.fields))
watch(wrong, (w) => { if (w.size) open.value = [...w][0]! })
const items = (Object.keys(kinds) as Kind[]).map((k) => ({ label: kinds[k].title, icon: kinds[k].icon, onSelect: () => add(k) }))

function add(kind: Kind) {
  const at = open.value === null ? blocks.value.length : open.value + 1
  blocks.value = [...blocks.value.slice(0, at), fresh(kind), ...blocks.value.slice(at)]
  open.value = at
}
function move(from: number, to: number) {
  if (to < 0 || to >= blocks.value.length || from === to) return
  const shown = open.value === null ? null : blocks.value[open.value]
  blocks.value = moved(blocks.value, from, to)
  open.value = shown ? blocks.value.indexOf(shown) : null
  said.value = `Moved to place ${to + 1} of ${blocks.value.length}`
}
async function key(event: KeyboardEvent, i: number) {
  const to = event.key === 'ArrowUp' ? i - 1 : event.key === 'ArrowDown' ? i + 1 : null
  if (to === null) return
  event.preventDefault()
  move(i, to)
  await nextTick()
  if (to >= 0 && to < blocks.value.length) list.value?.querySelectorAll<HTMLElement>('[data-handle]')[to]?.focus()
}
function drop(to: number) {
  if (dragged.value !== null) move(dragged.value, to)
  dragged.value = over.value = null
}
function drag(event: DragEvent, i: number) {
  dragged.value = i
  event.dataTransfer?.setData('text/plain', '')
}
function copy(i: number) { blocks.value = [...blocks.value.slice(0, i + 1), JSON.parse(JSON.stringify(blocks.value[i])) as Block, ...blocks.value.slice(i + 1)]; open.value = i + 1 }
function remove(i: number) { blocks.value = blocks.value.filter((_, k) => k !== i); open.value = null }
</script>

<template>
  <div>
    <ul ref="list" class="space-y-2" aria-label="Blocks">
      <li v-for="(b, i) in blocks" :key="i" class="rounded-lg border bg-panel" :class="[over === i && dragged !== null && dragged !== i ? 'border-brand' : wrong.has(i) ? 'border-bad' : 'border-line', dragged === i && 'opacity-50']" @dragover.prevent="over = i" @drop.prevent="drop(i)">
        <div class="flex items-center gap-1 p-1.5">
          <button type="button" data-handle draggable="true" class="grid size-8 shrink-0 cursor-grab place-items-center rounded-md text-quiet hover:bg-raised hover:text-ink" :aria-label="`Move ${kinds[b.kind].title.toLowerCase()}, place ${i + 1}. Use the up and down keys`" @keydown="key($event, i)" @dragstart="drag($event, i)" @dragend="dragged = over = null"><UIcon name="i-lucide-grip-vertical" class="size-4" /></button>
          <button type="button" class="flex min-h-8 min-w-0 flex-1 items-center gap-2 rounded-md px-1.5 text-left text-sm" :aria-expanded="open === i" @click="open = open === i ? null : i">
            <UIcon :name="kinds[b.kind].icon" class="size-4 shrink-0 text-quiet" /><span class="shrink-0 font-medium">{{ kinds[b.kind].title }}</span><span class="min-w-0 truncate text-quiet">{{ summary(b) }}</span>
          </button>
          <UButton size="xs" color="neutral" variant="ghost" icon="i-lucide-copy" :aria-label="`Copy ${kinds[b.kind].title.toLowerCase()}, place ${i + 1}`" @click="copy(i)" />
          <UButton size="xs" color="neutral" variant="ghost" icon="i-lucide-trash-2" :aria-label="`Remove ${kinds[b.kind].title.toLowerCase()}, place ${i + 1}`" @click="remove(i)" />
        </div>
        <div v-if="open === i" class="border-t border-line p-3"><BlockFields :block="b" :at="i" :fields /></div>
      </li>
    </ul>
    <p class="sr-only" role="status">{{ said }}</p>
    <UDropdownMenu :items><UButton class="mt-3" color="neutral" variant="outline" icon="i-lucide-plus">Add a block</UButton></UDropdownMenu>
  </div>
</template>
