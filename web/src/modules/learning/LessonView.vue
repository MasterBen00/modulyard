<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { get, post } from '../../core/api'
import { attempt } from '../../core/ui/toast'
import LessonBlocks from './LessonBlocks.vue'
import PackagePart from './PackagePart.vue'
import QuizPart from './QuizPart.vue'
import QuizRun from './QuizRun.vue'
import SessionPart from './SessionPart.vue'
import { kinds, type LessonData, type Step } from './types'
import TalkPart from './TalkPart.vue'
import WorkPart from './WorkPart.vue'

/** @prop at the enrolment in the API; @prop page the course's own page */
const props = defineProps<{ at: string; api: string; lesson: string; page: string; next?: Step }>()
const emit = defineEmits<{ changed: [] }>()
const route = useRoute()
const router = useRouter()
const { data, error } = useQuery({ queryKey: ['learning-my', props.at, 'lesson', props.lesson], queryFn: () => get<LessonData>(`${props.at}/lessons/${props.lesson}`), retry: false })
const running = computed(() => (typeof route.query.attempt === 'string' ? route.query.attempt : null))
const show = (id: string | null) => router.push({ path: props.page, query: { lesson: props.lesson, ...(id ? { attempt: id } : {}) } })
const busy = ref(false)
const forward = () => router.push({ path: props.page, query: props.next && props.next.state !== 'LOCKED' ? { lesson: props.next.key } : {} })
async function done() {
  busy.value = true
  const next = props.next
  if (await attempt(() => post(`${props.at}/lessons/${props.lesson}/done`))) {
    emit('changed')
    // The next one may just have opened, so its old state says nothing.
    await router.push({ path: props.page, query: next ? { lesson: next.key } : {} })
  }
  busy.value = false
}
</script>

<template>
  <div v-if="error" role="alert" class="panel p-5"><p>{{ error.message }}</p><UButton class="mt-3" color="neutral" variant="outline" :to="page">Back to the course</UButton></div>
  <USkeleton v-else-if="!data" class="h-80 w-full rounded-xl" aria-label="Loading" />
  <QuizRun v-else-if="running" :key="running" :id="running" :api @close="show(null)" @changed="emit('changed')" />
  <div v-else><article class="panel space-y-6 p-5 sm:p-7">
    <header>
      <p class="flex flex-wrap items-center gap-x-2 text-sm text-quiet"><UIcon :name="kinds[data.step.kind].icon" class="size-4" />{{ kinds[data.step.kind].title }}<template v-if="data.step.minutes">, about {{ data.step.minutes }} minutes</template><template v-if="!data.step.required">, not required</template></p>
      <h2 class="mt-1 text-xl font-semibold tracking-tight break-words">{{ data.step.title }}</h2>
    </header>
    <LessonBlocks v-if="data.blocks.length" :blocks="data.blocks" :at="`${at}/files/`" :files="data.files" />
    <PackagePart v-if="data.step.kind === 'PACKAGE'" :at :lesson :title="data.step.title" :done="data.step.state === 'DONE'" :active="data.active" :played="data.played" @changed="emit('changed')" />
    <QuizPart v-if="data.quiz" :quiz="data.quiz" :active="data.active" :at :lesson @open="show" @changed="emit('changed')" />
    <WorkPart v-if="data.task" :task="data.task" :active="data.active" :at :lesson @changed="emit('changed')" />
    <p v-if="data.step.kind === 'PRACTICE' && data.active && data.step.state !== 'DONE'" class="panel p-4 text-sm">{{ data.step.note }}.</p>
    <SessionPart v-if="data.step.kind === 'SESSION'" :sessions="data.sessions" :active="data.active && data.step.state !== 'DONE'" :at @changed="emit('changed')" />
    <footer class="flex flex-wrap items-center gap-3 border-t border-line pt-5">
      <UButton v-if="data.step.kind === 'PAGE' && data.active && data.step.state !== 'DONE'" icon="i-lucide-check" :loading="busy" @click="done">{{ next ? 'Done, go on' : 'Done' }}</UButton>
      <template v-else>
        <p v-if="data.step.state === 'DONE'" class="flex items-center gap-2 text-sm font-medium"><UIcon name="i-lucide-circle-check" class="size-4 text-success" />Done</p>
        <UButton v-if="next && next.state !== 'LOCKED'" :color="data.step.state === 'DONE' ? 'primary' : 'neutral'" :variant="data.step.state === 'DONE' ? 'solid' : 'outline'" trailing-icon="i-lucide-arrow-right" @click="forward">Next lesson</UButton>
        <UButton v-else color="neutral" variant="outline" :to="page">Back to the course</UButton>
      </template>
    </footer>
  </article>
  <TalkPart v-if="data.talk" :at :lesson :active="data.active" /></div>
</template>
