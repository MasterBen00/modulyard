<script setup lang="ts">
import { nextTick, onBeforeUnmount, ref } from 'vue'
import FormField from '../../core/ui/FormField.vue'

defineProps<{ button: string; error?: string }>()
const emit = defineEmits<{ code: [text: string] }>()
const code = ref('')
const box = ref<HTMLInputElement | null>(null)
function submit() {
  if (code.value.trim()) emit('code', code.value.trim())
  code.value = ''
  void nextTick(() => box.value?.focus())
}

interface Detector { detect(source: HTMLVideoElement): Promise<{ rawValue: string }[]> }
const Reader = (window as unknown as { BarcodeDetector?: new () => Detector }).BarcodeDetector
const canFilm = !!Reader && !!navigator.mediaDevices
const video = ref<HTMLVideoElement | null>(null)
const filming = ref(false)
const refused = ref(false)
let film: MediaStream | null = null
async function start() {
  refused.value = false
  try {
    film = await navigator.mediaDevices.getUserMedia({ video: { facingMode: 'environment' } })
  } catch {
    refused.value = true
    return
  }
  filming.value = true
  await nextTick()
  if (!video.value) return stop()
  video.value.srcObject = film
  await video.value.play()
  const reader = new Reader!()
  let before = ''
  while (filming.value && video.value) {
    const seen = (await reader.detect(video.value).catch(() => []))[0]?.rawValue ?? ''
    // A label stays in view for a while and counts once.
    if (seen && seen !== before) emit('code', seen)
    if (seen) before = seen
    await new Promise((done) => setTimeout(done, 250))
  }
}
function stop() {
  filming.value = false
  film?.getTracks().forEach((t) => t.stop())
  film = null
}
onBeforeUnmount(stop)
defineExpose({ stop })
</script>

<template>
  <form class="space-y-3" @submit.prevent="submit">
    <video v-if="filming" ref="video" class="max-h-72 w-full rounded-lg bg-black object-cover" muted playsinline aria-label="Camera" />
    <FormField v-slot="x" label="Scan or type the number" :error help="The number is under the QR picture. A serial number works too."><input :id="x.id" ref="box" v-model="code" class="input" autocomplete="off" autocapitalize="characters" enterkeyhint="go" autofocus :aria-invalid="x.invalid" :aria-describedby="x.describedby" /></FormField>
    <p v-if="refused" role="alert" class="text-sm text-bad">The camera is not available. Allow it in your browser, or type the number.</p>
    <div class="flex flex-wrap gap-2">
      <UButton type="submit">{{ button }}</UButton>
      <UButton v-if="canFilm" color="neutral" variant="outline" icon="i-lucide-camera" @click="filming ? stop() : start()">{{ filming ? 'Stop the camera' : 'Use the camera' }}</UButton>
    </div>
  </form>
</template>
