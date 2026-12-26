<script setup lang="ts">
import { computed, onMounted, ref, useTemplateRef, watch } from 'vue'
import { clock } from './captions'
import type { Cue } from './types'

/** A video with captions, and everything that is said below it as text. A click or Enter on a line goes to that moment. */
const props = defineProps<{ src: string; title: string; captions: Cue[] }>()
const video = useTemplateRef<HTMLVideoElement>('video')
const now = ref(-1)
const search = ref('')
const shown = computed(() => props.captions.map((c, i) => ({ ...c, i })).filter((c) => c.text.toLowerCase().includes(search.value.trim().toLowerCase())))
let track: TextTrack | undefined
function fill() {
  if (!video.value || (!track && !props.captions.length)) return
  // Made here and not from a file, so the words come with the lesson and need no address of their own.
  track ??= video.value.addTextTrack('captions', 'Captions')
  track.mode = 'showing'
  for (const cue of [...(track.cues ?? [])]) track.removeCue(cue)
  for (const c of props.captions) track.addCue(new VTTCue(c.at, c.to, c.text))
}
onMounted(fill)
watch(() => props.captions, fill)
const tick = () => { const at = video.value?.currentTime ?? 0; now.value = props.captions.findIndex((c) => at >= c.at && at < c.to) }
function go(at: number) {
  if (!video.value) return
  video.value.currentTime = at
  void video.value.play().catch(() => undefined)
}
</script>

<template>
  <video ref="video" :src controls preload="metadata" playsinline class="max-h-[32rem] w-full rounded-lg bg-black" :aria-label="title" @timeupdate="tick" @seeked="tick" />
  <details v-if="captions.length" class="panel mt-3 text-sm">
    <summary class="cursor-pointer px-4 py-3 font-medium">Read what is said</summary>
    <div class="border-t border-line p-3">
      <input v-model="search" type="search" class="input" placeholder="Find a word" aria-label="Find a word in what is said" />
      <ol class="mt-2 max-h-80 overflow-y-auto"><li v-for="c in shown" :key="c.i"><button type="button" class="flex w-full gap-3 rounded-md px-2 py-1.5 text-left hover:bg-raised" :class="c.i === now && 'bg-raised font-medium'" :aria-current="c.i === now ? 'true' : undefined" @click="go(c.at)"><span class="w-14 shrink-0 text-quiet tabular-nums">{{ clock(c.at) }}</span><span class="min-w-0 break-words whitespace-pre-line">{{ c.text }}</span></button></li></ol>
      <p v-if="!shown.length" class="px-2 py-1.5 text-quiet">This word is not said.</p>
    </div>
  </details>
</template>
