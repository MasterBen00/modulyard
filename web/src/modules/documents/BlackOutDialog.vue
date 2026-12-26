<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { useRouter } from 'vue-router'
import { get, post } from '../../core/api'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import { attempt } from '../../core/ui/toast'
import { api } from './documents'

/** Drag over what nobody may read. A copy is made; the document itself stays as it is. */
interface Box { page: number; x: number; y: number; width: number; height: number }
const props = defineProps<{ version: string }>()
const emit = defineEmits<{ close: [] }>()
const router = useRouter()
const { data, error } = useQuery({ queryKey: ['pages', props.version], queryFn: () => get<{ pages: number }>(`${api}/versions/${props.version}/pages`), retry: false })
const boxes = ref<Box[]>([])
const page = ref(1)
const here = computed(() => boxes.value.filter((b) => b.page === page.value))
const sheet = ref<HTMLElement | null>(null)
const start = ref<{ x: number; y: number } | null>(null)
const drawing = ref<Box | null>(null)
function spot(e: PointerEvent) {
  const box = sheet.value!.getBoundingClientRect()
  const part = (n: number) => Math.min(1, Math.max(0, n))
  return { x: part((e.clientX - box.left) / box.width), y: part((e.clientY - box.top) / box.height) }
}
function down(e: PointerEvent) {
  sheet.value!.setPointerCapture(e.pointerId)
  start.value = spot(e)
}
function move(e: PointerEvent) {
  if (!start.value) return
  const at = spot(e)
  drawing.value = { page: page.value, x: Math.min(at.x, start.value.x), y: Math.min(at.y, start.value.y), width: Math.abs(at.x - start.value.x), height: Math.abs(at.y - start.value.y) }
}
function up() {
  // A click without a drag marks nothing.
  if (drawing.value && drawing.value.width > 0.004 && drawing.value.height > 0.004) boxes.value.push(drawing.value)
  start.value = drawing.value = null
}
const style = (b: Box) => ({ left: `${b.x * 100}%`, top: `${b.y * 100}%`, width: `${b.width * 100}%`, height: `${b.height * 100}%` })
const busy = ref(false)
async function make() {
  busy.value = true
  let id = ''
  const worked = await attempt(async () => { id = (await post<{ id: string }>(`${api}/versions/${props.version}/black`, { boxes: boxes.value })).id }, 'The copy is ready')
  busy.value = false
  if (!worked) return
  emit('close')
  await router.push(`/r/documents.document/${id}`)
}
</script>

<template>
  <ModalDialog title="Black out parts" wide @close="emit('close')">
    <p v-if="error" role="alert" class="text-sm text-bad">{{ error.message }}</p>
    <USkeleton v-else-if="!data" class="h-96 w-full" aria-label="Loading" />
    <div v-else class="space-y-4 text-sm">
      <p class="text-quiet">Drag over what nobody may read. You get a copy in the same folder, in which every page is a picture, so the covered text is gone and cannot be copied out. This document stays as it is: share only the copy.</p>
      <div class="flex flex-wrap items-center gap-2">
        <UButton color="neutral" variant="outline" icon="i-lucide-chevron-left" aria-label="Page before" :disabled="page === 1" @click="page--" /><span>Page {{ page }} of {{ data.pages }}</span><UButton color="neutral" variant="outline" icon="i-lucide-chevron-right" aria-label="Next page" :disabled="page === data.pages" @click="page++" />
        <UButton class="ml-auto" color="neutral" variant="ghost" icon="i-lucide-undo-2" :disabled="!boxes.length" @click="boxes.pop()">Take back the last</UButton>
      </div>
      <div ref="sheet" class="relative mx-auto w-full max-w-2xl cursor-crosshair touch-none border border-line bg-white select-none" @pointerdown="down" @pointermove="move" @pointerup="up" @pointercancel="up">
        <img :src="`${api}/versions/${version}/pages/${page}`" :alt="`Page ${page}`" class="block min-h-40 w-full" draggable="false" />
        <span v-for="(b, i) in here" :key="i" class="absolute bg-black/80" :style="style(b)" />
        <span v-if="drawing" class="absolute bg-black/50" :style="style(drawing)" />
      </div>
      <div class="flex flex-wrap items-center gap-3"><UButton :disabled="!boxes.length" :loading="busy" @click="make">Make the copy</UButton><span class="text-quiet">{{ boxes.length === 1 ? 'One part marked' : `${boxes.length} parts marked` }}</span></div>
    </div>
  </ModalDialog>
</template>
