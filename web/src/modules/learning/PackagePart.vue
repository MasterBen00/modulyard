<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref, useTemplateRef } from 'vue'
import { post } from '../../core/api'
import { formatNumber } from '../../core/format'
import { useForm } from '../../core/ui/form'
import type { LessonData } from './types'

/** A course that somebody else made. It runs in a frame that cannot reach this app. */
const props = defineProps<{ at: string; lesson: string; title: string; done: boolean; active: boolean; played: LessonData['played'] }>()
const emit = defineEmits<{ changed: [] }>()
const start = ref<{ address: string; sealed: boolean } | null>(null)
const frame = useTemplateRef<HTMLIFrameElement>('frame')
const form = useForm()
const open = () => form.submit(async () => { start.value = await post(`${props.at}/lessons/${props.lesson}/play`) })
// It only makes us look again. What counts is what the server knows.
const heard = (event: MessageEvent) => { if (start.value && (event.data as { modulyard?: string } | null)?.modulyard === 'package') emit('changed') }
onMounted(() => addEventListener('message', heard))
onBeforeUnmount(() => removeEventListener('message', heard))
function close() { start.value = null; setTimeout(() => emit('changed'), 800) }
</script>

<template>
  <div>
    <template v-if="start">
      <iframe ref="frame" :src="start.address" :title class="h-[75dvh] w-full rounded-lg border border-line bg-white" :sandbox="`allow-scripts allow-forms allow-popups allow-modals${start.sealed ? '' : ' allow-same-origin'}`" allow="fullscreen; autoplay" referrerpolicy="no-referrer" />
      <div class="mt-3 flex flex-wrap gap-2"><UButton color="neutral" variant="outline" icon="i-lucide-maximize" @click="frame?.requestFullscreen()">Full screen</UButton><UButton color="neutral" variant="outline" icon="i-lucide-x" @click="close">Close the course</UButton></div>
    </template>
    <div v-else class="rounded-lg border border-line p-5">
      <p v-if="played?.state === 'FAILED' && !done" class="mb-3 text-sm font-medium text-bad">Not passed yet<template v-if="played.score">, with {{ formatNumber(played.score) }}%</template>. You can try again.</p>
      <p v-else-if="played?.score" class="mb-3 text-sm">Your best score is {{ formatNumber(played.score) }}%.</p>
      <UButton icon="i-lucide-play" :loading="form.busy.value" :disabled="!active && !done" @click="open">{{ played ? (done ? 'Open again' : 'Go on') : 'Start' }}</UButton>
      <p v-if="form.problem.value" role="alert" class="mt-2 text-sm text-bad">{{ form.problem.value }}</p>
    </div>
  </div>
</template>
