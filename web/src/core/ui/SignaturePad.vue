<script setup lang="ts">
import { onMounted, ref } from 'vue'

/** A place to sign with a finger or a mouse. Gives a PNG as base64, or null while it is empty. */
const model = defineModel<string | null>({ required: true })
const canvas = ref<HTMLCanvasElement | null>(null)
let pen: CanvasRenderingContext2D
let last: { x: number; y: number } | null = null
onMounted(() => {
  const c = canvas.value!
  c.width = c.clientWidth * 2
  c.height = c.clientHeight * 2
  pen = c.getContext('2d')!
  clear()
})
function clear() {
  // Always dark on white, so it can be read later in any theme and on paper.
  pen.fillStyle = '#fff'
  pen.fillRect(0, 0, canvas.value!.width, canvas.value!.height)
  Object.assign(pen, { strokeStyle: '#111', lineWidth: 5, lineCap: 'round', lineJoin: 'round' })
  model.value = null
}
function spot(e: PointerEvent) {
  const box = canvas.value!.getBoundingClientRect()
  return { x: ((e.clientX - box.left) / box.width) * canvas.value!.width, y: ((e.clientY - box.top) / box.height) * canvas.value!.height }
}
function down(e: PointerEvent) {
  canvas.value!.setPointerCapture(e.pointerId)
  last = spot(e)
}
function move(e: PointerEvent) {
  if (!last) return
  const next = spot(e)
  pen.beginPath()
  pen.moveTo(last.x, last.y)
  pen.lineTo(next.x, next.y)
  pen.stroke()
  last = next
}
function up() {
  if (last) model.value = canvas.value!.toDataURL('image/png').split(',')[1]!
  last = null
}
</script>

<template>
  <div class="relative">
    <canvas ref="canvas" class="block h-44 w-full touch-none rounded-lg border border-edge bg-white" role="img" aria-label="Sign here" @pointerdown="down" @pointermove="move" @pointerup="up" @pointercancel="up" />
    <p v-if="!model" class="pointer-events-none absolute inset-x-6 top-32 border-t border-neutral-400 pt-1 text-center text-xs text-neutral-600" aria-hidden="true">Sign above this line</p>
    <UButton v-if="model" color="neutral" variant="ghost" class="mt-1 min-h-11" icon="i-lucide-eraser" @click="clear">Clear</UButton>
  </div>
</template>
