<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { get } from '../../core/api'
import { formatDate, formatNumber } from '../../core/format'
import PageHeader from '../../core/ui/PageHeader.vue'
import { useLearner } from './learner'
import LessonView from './LessonView.vue'
import ProgressBar from './ProgressBar.vue'
import StarsForm from './StarsForm.vue'
import TextView from './TextView.vue'
import { kinds, type CourseView } from './types'

const { outside, api, home } = useLearner()
const route = useRoute()
const router = useRouter()
const client = useQueryClient()
const at = computed(() => `${api}/${route.params.enrolment as string}`)
const page = computed(() => `${home}/${route.params.enrolment as string}`)
const { data, error } = useQuery({ queryKey: computed(() => ['learning-my', at.value]), queryFn: () => get<CourseView>(at.value), retry: false })
const steps = computed(() => data.value?.parts.flatMap((p) => p.lessons) ?? [])
const key = computed(() => (typeof route.query.lesson === 'string' ? route.query.lesson : null))
const index = computed(() => steps.value.findIndex((s) => s.key === key.value))
const next = computed(() => (index.value < 0 ? undefined : steps.value[index.value + 1]))
watch(data, (d) => {
  if (outside && d) document.title = `${d.name}, ${d.company}`
  // "Go on" in the list leads straight to where they were.
  if (d && route.query.go && d.resume) void router.replace({ path: page.value, query: { lesson: d.resume } })
}, { immediate: true })
const refresh = () => client.invalidateQueries({ queryKey: ['learning-my'] })
const icon = { DONE: 'i-lucide-circle-check', OPEN: 'i-lucide-circle', LOCKED: 'i-lucide-lock' }
const words = { DONE: 'done', OPEN: 'open', LOCKED: 'locked' }

</script>

<template>
  <component :is="outside ? 'main' : 'div'" :class="outside && 'mx-auto min-h-dvh w-full max-w-5xl px-4 py-6 sm:py-10'">
    <div v-if="error" role="alert" :class="outside ? 'panel mx-auto max-w-lg p-6' : 'text-bad'"><h1 v-if="outside" class="mb-2 text-lg font-semibold">This page is not available</h1>{{ error.message }}</div>
    <USkeleton v-else-if="!data" class="h-96 w-full rounded-xl" aria-label="Loading" />
    <template v-else>
      <p v-if="outside" class="mb-1 text-sm text-quiet">{{ data.company }}</p>
      <PageHeader :title="data.name" :back="{ to: home, title: outside ? 'My courses' : 'My learning' }" />
      <div class="grid grid-cols-1 items-start gap-6 lg:grid-cols-[17rem_minmax(0,1fr)]">
        <nav class="panel min-w-0 p-3 text-sm lg:sticky lg:top-20" :class="key && 'max-lg:hidden'" aria-label="Lessons">
          <div class="px-2 pt-1 pb-3"><ProgressBar :value="data.progress" /></div>
          <div v-for="(p, i) in data.parts" :key="i" class="pb-2">
            <h2 class="px-2 py-1.5 font-semibold break-words">{{ p.title }}</h2>
            <ul>
              <li v-for="s in p.lessons" :key="s.key">
                <component :is="s.state === 'LOCKED' || data.state === 'STOPPED' ? 'span' : 'RouterLink'" :to="{ path: page, query: { lesson: s.key } }" class="flex min-h-9 items-start gap-2 rounded-md px-2 py-2" :class="[s.key === key && 'bg-raised font-medium', s.state === 'LOCKED' ? 'text-quiet' : data.state !== 'STOPPED' && 'hover:bg-raised']" :aria-current="s.key === key ? 'page' : undefined" :title="s.locked ?? undefined">
                  <UIcon :name="icon[s.state]" class="mt-0.5 size-4 shrink-0" :class="s.state === 'DONE' ? 'text-success' : 'text-quiet'" />
                  <span class="min-w-0 break-words">{{ s.title }}<span class="sr-only">, {{ words[s.state] }}</span><span class="block text-xs font-normal text-quiet">{{ kinds[s.kind].title }}<template v-if="s.minutes">, {{ s.minutes }} min</template><template v-if="!s.required">, not required</template></span></span>
                </component>
              </li>
            </ul>
          </div>
        </nav>

        <div class="min-w-0">
          <template v-if="key">
            <RouterLink :to="page" class="mb-3 inline-flex items-center gap-1 text-sm text-quiet hover:text-ink lg:hidden"><UIcon name="i-lucide-list" class="size-4" />All lessons</RouterLink>
            <LessonView :key="key" :at :api :lesson="key" :page :next @changed="refresh" />
          </template>
          <div v-else class="space-y-6">
            <section class="panel space-y-4 p-5" aria-label="Where you are">
              <UAlert v-if="data.state === 'STOPPED'" color="neutral" variant="subtle" icon="i-lucide-circle-stop" description="You no longer take this course. Ask your trainer if that is a mistake." />
              <p v-else-if="data.state === 'DONE'" class="flex items-start gap-2 font-medium"><UIcon name="i-lucide-circle-check" class="mt-0.5 size-5 shrink-0 text-success" />Finished on {{ formatDate(data.completedOn) }}<template v-if="data.score">, with a quiz score of {{ formatNumber(data.score) }}%</template></p>
              <p v-else-if="data.due" class="text-sm" :class="data.overdue ? 'font-medium text-bad' : 'text-quiet'">{{ data.overdue ? 'Was due on' : 'Due on' }} {{ formatDate(data.due) }}</p>
              <TextView v-if="data.about" :text="data.about" />
              <div v-if="data.state !== 'STOPPED' && data.resume" class="flex flex-wrap gap-2">
                <UButton :to="{ path: page, query: { lesson: data.resume } }" :color="data.state === 'DONE' ? 'neutral' : 'primary'" :variant="data.state === 'DONE' ? 'outline' : 'solid'">{{ data.state === 'DONE' ? 'Read again' : data.progress ? 'Go on' : 'Start' }}</UButton>
                <UButton v-if="data.issued && data.issued.state !== 'WITHDRAWN'" icon="i-lucide-award" :href="`${api}/certificates/${data.issued.id}/pdf`" target="_blank" external>Certificate</UButton>
              </div>
            </section>
            <section v-if="data.state === 'ACTIVE' && data.missing.length" class="panel p-5 text-sm" aria-label="Still needed">
              <h2 class="mb-3 font-semibold">Still needed to finish</h2>
              <ul class="space-y-2"><li v-for="(m, i) in data.missing" :key="i" class="flex gap-2"><UIcon name="i-lucide-circle-dashed" class="mt-0.5 size-4 shrink-0 text-quiet" /><span class="min-w-0 break-words">{{ m }}</span></li></ul>
              <p v-if="data.certificate" class="mt-3 text-quiet">You get a certificate when all of this is done.</p>
            </section>
            <StarsForm v-if="data.later" title="Does this course help you in your work?" ask="What do you use, and what was missing?" name="later-stars" :path="`${at}/later`" :given="data.later" @saved="refresh" />
            <StarsForm v-if="data.state === 'DONE'" title="What do you think of this course?" ask="What was good, and what could be better?" name="stars" :path="`${at}/feedback`" :given="data.feedback" @saved="refresh" />
          </div>
        </div>
      </div>
    </template>
  </component>
</template>
