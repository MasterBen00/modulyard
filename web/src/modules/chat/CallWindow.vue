<script setup lang="ts">
import { onBeforeUnmount, ref, watch, type ObjectDirective } from 'vue'
import { useRouter } from 'vue-router'
import { get } from '../../core/api'
import { api } from './chat'
import { call, join, leave, mute, muted, others, own, show, showing, streams, type Call } from './call'
import { hear } from './live'

/** Stays on every page: who calls, and the call this window is in. */
const router = useRouter()
const large = ref(false)
const ringing = ref<Call | null>(null)
let timer = 0
const stopRinging = () => { ringing.value = null; clearTimeout(timer) }
const quiet = hear(async (signal) => {
  if (signal.kind !== 'CALL' || !signal.channel || call.value?.channelId === signal.channel) return
  const now = await get<Call | null>(`${api}/channels/${signal.channel}/call`).catch(() => null)
  if (now?.rings && !call.value) {
    if (ringing.value?.id === now.id) return
    stopRinging()
    ringing.value = now
    timer = window.setTimeout(stopRinging, 45_000)
  } else if (ringing.value?.channelId === signal.channel) stopRinging()
})
async function answer() {
  const channel = ringing.value!.channelId
  stopRinging()
  await router.push(`/chat/${channel}`)
  await join(channel)
}
watch(call, (now) => { if (now) stopRinging() })
onBeforeUnmount(() => { quiet(); stopRinging(); void leave() })

const play: ObjectDirective<HTMLMediaElement, MediaStream | null> = { mounted: (el, { value }) => void (el.srcObject = value), updated: (el, { value }) => { if (el.srcObject !== value) el.srcObject = value } }
const vPlay = play
const seconds = ref(0)
let clock = 0
watch(() => call.value?.id, (id) => {
  clearInterval(clock)
  if (!id) return
  const tick = () => (seconds.value = Math.max(0, Math.floor((Date.now() - Date.parse(call.value!.startedAt)) / 1000)))
  tick()
  clock = window.setInterval(tick, 1000)
})
onBeforeUnmount(() => clearInterval(clock))
const since = () => `${Math.floor(seconds.value / 60)}:${String(seconds.value % 60).padStart(2, '0')}`
const canShare = 'getDisplayMedia' in (navigator.mediaDevices ?? {})
</script>

<template>
  <div v-if="ringing" role="alertdialog" aria-label="Incoming call" class="fixed right-4 bottom-4 z-50 w-72 rounded-xl border border-line bg-panel p-4 shadow-lg">
    <p class="flex items-center gap-2 text-sm font-semibold"><UIcon name="i-lucide-phone-incoming" class="size-4 animate-pulse text-success" />{{ ringing.starter }} calls you</p>
    <div class="mt-3 flex gap-2"><UButton icon="i-lucide-phone" @click="answer">Answer</UButton><UButton color="neutral" variant="outline" @click="stopRinging">Not now</UButton></div>
  </div>
  <section v-if="call" aria-label="Call" class="fixed z-50 flex flex-col rounded-xl border border-line bg-panel shadow-lg" :class="large ? 'inset-2 sm:inset-6' : 'top-16 right-3 max-h-[70vh] w-64 sm:w-80'">
    <header class="flex items-center gap-2 border-b border-line px-3 py-2 text-sm"><UIcon name="i-lucide-phone-call" class="size-4 text-success" /><RouterLink :to="`/chat/${call.channelId}`" class="font-semibold hover:underline">Call</RouterLink><span class="text-quiet tabular-nums">{{ since() }}</span><UButton class="ml-auto" size="xs" color="neutral" variant="ghost" :icon="large ? 'i-lucide-minimize-2' : 'i-lucide-maximize-2'" :aria-label="large ? 'Make the call smaller' : 'Make the call larger'" @click="large = !large" /></header>
    <ul class="grid min-h-0 flex-1 gap-2 overflow-y-auto p-2" :class="large && ['auto-rows-fr', others.length + (own ? 1 : 0) > 1 && 'sm:grid-cols-2']" aria-label="In the call">
      <li v-if="own" class="relative min-h-0 overflow-hidden rounded-lg bg-ink"><video v-play="own" autoplay muted playsinline class="size-full max-h-full object-contain" :class="showing === 'camera' && '-scale-x-100'" /><span class="absolute bottom-1 left-1 rounded bg-black/60 px-1.5 text-xs text-white">You</span></li>
      <li v-for="p in others" :key="p.place" class="relative min-h-0 overflow-hidden rounded-lg" :class="streams.get(p.place)?.picture ? 'bg-ink' : 'bg-raised'">
        <video v-if="streams.get(p.place)" v-show="streams.get(p.place)!.picture" v-play="streams.get(p.place)!.stream" autoplay playsinline class="size-full max-h-full object-contain" :aria-label="`Picture of ${p.person}`" />
        <div v-if="!streams.get(p.place)?.picture" class="flex h-full items-center gap-3 p-3 text-sm"><UAvatar :alt="p.person" /><span class="min-w-0"><span class="block truncate font-medium">{{ p.person }}</span><span class="text-xs text-quiet">{{ streams.get(p.place)?.state === 'connected' ? 'Connected' : streams.get(p.place)?.state === 'failed' ? 'No way to reach them' : 'Connecting…' }}</span></span></div>
        <span v-else class="absolute bottom-1 left-1 rounded bg-black/60 px-1.5 text-xs text-white">{{ p.person }}</span>
      </li>
      <li v-if="!others.length" class="p-3 text-sm text-quiet">Waiting for others to join.</li>
    </ul>
    <footer class="flex justify-center gap-2 border-t border-line p-2">
      <UButton color="neutral" :variant="muted ? 'solid' : 'outline'" :icon="muted ? 'i-lucide-mic-off' : 'i-lucide-mic'" :aria-label="muted ? 'Turn the microphone on' : 'Turn the microphone off'" @click="mute" />
      <UButton color="neutral" :variant="showing === 'camera' ? 'solid' : 'outline'" :icon="showing === 'camera' ? 'i-lucide-video' : 'i-lucide-video-off'" :aria-label="showing === 'camera' ? 'Turn the camera off' : 'Turn the camera on'" @click="show('camera')" />
      <UButton v-if="canShare" color="neutral" :variant="showing === 'screen' ? 'solid' : 'outline'" icon="i-lucide-monitor-up" :aria-label="showing === 'screen' ? 'Stop sharing the screen' : 'Share the screen'" @click="show('screen')" />
      <UButton color="error" icon="i-lucide-phone-off" aria-label="Leave the call" @click="leave" />
    </footer>
  </section>
</template>
