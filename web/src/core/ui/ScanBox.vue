<script setup lang="ts">
import { onBeforeUnmount, ref } from 'vue'

/** Reads barcodes with the camera where the browser can, and with a scanner or by hand everywhere. */
defineProps<{ button?: string }>()
const emit = defineEmits<{ scan: [code: string] }>()
interface Detector { detect: (from: HTMLVideoElement) => Promise<{ rawValue: string }[]> }
const Reader = (window as unknown as { BarcodeDetector?: new () => Detector }).BarcodeDetector
const canFilm = !!Reader && !!navigator.mediaDevices
const code = ref('')
const video = ref<HTMLVideoElement | null>(null)
const filming = ref(false)
const problem = ref('')
let stream: MediaStream | null = null
let timer = 0
let seen = ''
function submit() {
  if (code.value.trim()) emit('scan', code.value.trim())
  code.value = ''
}
async function start() {
  problem.value = ''
  try {
    stream = await navigator.mediaDevices.getUserMedia({ video: { facingMode: 'environment' } })
  } catch {
    problem.value = 'The camera is not available. Allow it in your browser, or type the code.'
    return
  }
  filming.value = true
  video.value!.srcObject = stream
  await video.value!.play()
  const reader = new Reader!()
  timer = window.setInterval(async () => {
    const found = (await reader.detect(video.value!).catch(() => []))[0]?.rawValue
    if (!found || found === seen) return
    seen = found
    navigator.vibrate?.(40)
    emit('scan', found)
  }, 300)
}
function stop() {
  clearInterval(timer)
  stream?.getTracks().forEach((t) => t.stop())
  filming.value = false
}
onBeforeUnmount(stop)
</script>

<template>
  <div class="space-y-2">
    <video v-show="filming" ref="video" class="aspect-video w-full rounded-lg bg-black object-cover" muted playsinline aria-label="Camera" />
    <!-- Not a form of its own, as it is used inside one. -->
    <div class="flex gap-2"><input v-model="code" class="input min-h-11 min-w-0 flex-1" autocapitalize="characters" autocomplete="off" placeholder="Scan or type the code" aria-label="Barcode" @keydown.enter.prevent="submit" /><UButton color="neutral" variant="outline" class="min-h-11" @click="submit">{{ button ?? 'Add' }}</UButton></div>
    <UButton v-if="canFilm" color="neutral" variant="outline" icon="i-lucide-camera" class="min-h-11" @click="filming ? stop() : start()">{{ filming ? 'Stop the camera' : 'Use the camera' }}</UButton>
    <p v-if="problem" role="alert" class="text-sm text-bad">{{ problem }}</p>
  </div>
</template>
