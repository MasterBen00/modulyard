<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { formatDate } from '../../core/format'
import OfflinePage from '../../core/ui/OfflinePage.vue'
import KeptPicture from './KeptPicture.vue'
import { closed, keepPictures, lessons, type KeptCourse, type KeptLesson } from './phone'
import TextView from './TextView.vue'
import { kinds } from './types'

/** Lessons to read on a train or a building site. What was read counts as soon as there is a connection. */
const work = lessons()
const at = ref<{ course: string; lesson: string } | null>(null)
const course = computed(() => work.shown.value?.courses.find((c) => c.id === at.value?.course))
const lesson = computed(() => course.value?.lessons.find((l) => l.key === at.value?.lesson && !closed(course.value!, l)))
watch(work.shown, (known) => { if (known && work.online.value) void keepPictures(known).catch(() => {}) })
function open(c: KeptCourse, l: KeptLesson) { at.value = { course: c.id, lesson: l.key }; scrollTo(0, 0) }
const count = (c: KeptCourse) => c.lessons.filter((l) => l.done).length
async function done() {
  const c = course.value!, l = lesson.value!
  if (!l.done) await work.add(`${l.title}, ${c.name}`, c.id, { lesson: l.key })
  const now = course.value, next = now?.lessons.slice(now.lessons.findIndex((x) => x.key === l.key) + 1).find((x) => !closed(now, x))
  if (now && next) open(now, next)
  else at.value = null
}
</script>

<template>
  <OfflinePage v-slot="{ known }" title="Lessons" :note="lesson && course?.name" :work :back="!!lesson" @back="at = null">
    <article v-if="lesson && course" class="panel space-y-5 p-5">
      <h2 class="text-xl font-semibold tracking-tight break-words">{{ lesson.title }}</h2>
      <template v-for="(b, i) in lesson.blocks" :key="`${lesson.key}${i}`">
        <TextView v-if="b.type === 'TEXT' && b.text" :text="b.text" />
        <KeptPicture v-else-if="b.type === 'PICTURE' && b.file" :path="`/api/m/learning/my/${course.id}/files/${b.file}`" :text="b.text ?? ''" />
        <p v-else-if="b.type !== 'TEXT'" class="rounded-lg border border-line p-3 text-sm text-quiet"><UIcon name="i-lucide-wifi-off" class="mr-2 inline-block size-4 align-text-bottom" />{{ b.text || (b.type === 'VIDEO' ? 'A video' : b.type === 'FILE' ? 'A file' : 'A link') }}. Open this with a connection, in My learning.</p>
      </template>
      <UButton block size="lg" icon="i-lucide-check" @click="done">{{ lesson.done ? 'Next' : 'Done, go on' }}</UButton>
    </article>
    <template v-else>
      <p v-if="!known.courses.length" class="panel p-5 text-sm">You have no course to read right now.</p>
      <section v-for="c in known.courses" :key="c.id" class="panel p-4" :aria-label="c.name">
        <h2 class="font-semibold break-words">{{ c.name }}</h2>
        <p class="text-sm text-quiet">{{ count(c) }} of {{ c.lessons.length }} done<template v-if="c.due">, due {{ formatDate(c.due) }}</template></p>
        <ul class="mt-2 divide-y divide-line text-sm">
          <li v-for="l in c.lessons" :key="l.key"><button type="button" class="flex min-h-12 w-full items-center gap-3 py-2 text-left disabled:text-quiet" :disabled="!!closed(c, l)" @click="open(c, l)">
            <UIcon :name="l.done ? 'i-lucide-circle-check' : closed(c, l) ? 'i-lucide-lock' : 'i-lucide-circle'" class="size-4 shrink-0" :class="l.done ? 'text-success' : 'text-quiet'" />
            <span class="min-w-0 flex-1 break-words">{{ l.title }}<span v-if="l.done" class="sr-only">, done</span><span class="block text-xs text-quiet">{{ closed(c, l) && !l.done ? closed(c, l) : kinds[l.kind].title }}</span></span>
          </button></li>
        </ul>
      </section>
    </template>
  </OfflinePage>
</template>
