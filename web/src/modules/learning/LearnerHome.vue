<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { get, post } from '../../core/api'
import { formatDate, formatNumber } from '../../core/format'
import PageHeader from '../../core/ui/PageHeader.vue'
import { attempt } from '../../core/ui/toast'
import { useLearner } from './learner'
import ProgressBar from './ProgressBar.vue'
import TextView from './TextView.vue'
import { certificateState, type Home } from './types'
import { requirementStatus, type RequirementStatus } from './requirements'

const { outside, api, home } = useLearner()
const router = useRouter()
const client = useQueryClient()
const { data, error } = useQuery({ queryKey: ['learning-my', api], queryFn: () => get<Home>(api), retry: false })
interface Requirement { issue: string; course: string; version: number; due: string; enrolment: string; state: RequirementStatus; renewal: string | null }
const { data: required } = useQuery({
  queryKey: ['learning-my', api, 'requirements'], queryFn: () => get<Requirement[]>('/api/m/learning/my/requirements'),
  enabled: !outside, retry: false,
})
if (outside) watch(data, (d) => { if (d) document.title = `My courses, ${d.company}` }, { immediate: true })
const active = computed(() => data.value?.courses.filter((c) => c.state === 'ACTIVE') ?? [])
const past = computed(() => data.value?.courses.filter((c) => c.state !== 'ACTIVE') ?? [])
const joining = ref('')
async function join(id: string) {
  joining.value = id
  await attempt(async () => {
    const made = await post<{ id: string }>(`${api}/join/${id}`)
    await client.invalidateQueries({ queryKey: ['learning-my'] })
    await router.push(`${home}/${made.id}`)
  })
  joining.value = ''
}
</script>

<template>
  <component :is="outside ? 'main' : 'div'" :class="outside && 'mx-auto min-h-dvh w-full max-w-4xl px-4 py-8 sm:py-12'">
    <div v-if="error" role="alert" :class="outside ? 'panel mx-auto max-w-lg p-6' : 'text-bad'"><template v-if="outside"><h1 class="text-lg font-semibold">This page is not available</h1><p class="mt-2 text-sm text-quiet">The link may be old or not complete. Open the newest email about your course, or ask the company for a new link.</p></template><template v-else>{{ error.message }}</template></div>
    <template v-else>
      <p v-if="outside && data" class="mb-1 text-sm text-quiet">{{ data.company }}</p>
      <PageHeader :title="outside ? 'My courses' : 'My learning'" />
      <USkeleton v-if="!data" class="h-64 w-full rounded-xl" aria-label="Loading" />
      <div v-else class="space-y-8">
        <section v-if="required?.length" aria-label="Mandatory learning">
          <h2 class="mb-3 font-semibold">Mandatory learning</h2>
          <ul class="panel divide-y divide-line text-sm">
            <li v-for="item in required" :key="item.issue" class="flex flex-wrap items-center justify-between gap-3 p-4">
              <div class="min-w-0 break-words">
                <RouterLink v-if="item.state !== 'EXEMPT'" class="link" :to="`${home}/${item.enrolment}`">{{ item.course }} · Version {{ item.version }}</RouterLink>
                <span v-else>{{ item.course }} · Version {{ item.version }}</span>
                <p class="text-quiet">Due {{ formatDate(item.due) }}<template v-if="item.renewal"> · Renew by {{ formatDate(item.renewal) }}</template></p>
              </div>
              <span :class="['OVERDUE', 'RENEWAL_DUE'].includes(item.state) && 'text-bad'">{{ requirementStatus[item.state] }}</span>
            </li>
          </ul>
        </section>
        <section aria-label="Courses to do">
          <ul v-if="active.length" class="grid gap-4 sm:grid-cols-2">
            <li v-for="c in active" :key="c.id" class="panel flex min-w-0 flex-col gap-3 p-4">
              <h2 class="font-semibold break-words"><RouterLink :to="`${home}/${c.id}`" class="hover:underline">{{ c.name }}</RouterLink></h2>
              <ProgressBar :value="c.progress" :label="`Progress in ${c.name}`" />
              <p v-if="c.due" class="text-sm" :class="c.overdue ? 'font-medium text-bad' : 'text-quiet'">{{ c.overdue ? 'Was due on' : 'Due on' }} {{ formatDate(c.due) }}</p>
              <p v-if="c.next" class="flex-1 text-sm break-words"><span class="text-quiet">Next: </span>{{ c.next }}</p>
              <UButton :to="`${home}/${c.id}?go=on`" class="self-start" :aria-label="`${c.progress ? 'Go on with' : 'Start'} ${c.name}`">{{ c.progress ? 'Go on' : 'Start' }}</UButton>
            </li>
          </ul>
          <UEmpty v-else icon="i-lucide-graduation-cap" title="Nothing to do" :description="data.open.length ? 'You have no course to finish. You can join one below.' : 'You have no course to finish right now.'" />
        </section>
        <section v-if="data.praise" class="panel p-4" aria-label="Points and badges">
          <div class="flex flex-wrap items-baseline justify-between gap-3"><h2 class="font-semibold">Points and badges</h2><p class="text-sm"><strong class="text-2xl font-semibold tabular-nums">{{ formatNumber(data.praise.points) }}</strong> <span class="text-quiet">points</span></p></div>
          <ul v-if="data.praise.badges.length" class="mt-3 flex flex-wrap gap-3">
            <li v-for="b in data.praise.badges" :key="b.name" class="flex min-w-0 items-center gap-3 rounded-lg border border-line p-3 text-sm"><UIcon name="i-lucide-medal" class="size-6 shrink-0 text-brand" /><div class="min-w-0"><p class="font-medium break-words">{{ b.name }}</p><p class="break-words text-quiet">{{ b.about || formatDate(b.givenOn) }}</p></div></li>
          </ul>
          <p v-else class="mt-1 text-sm text-quiet">Finish a course to get points. Badges appear here.</p>
        </section>
        <section v-if="data.open.length" aria-label="Courses you can join">
          <h2 class="mb-3 font-semibold">Courses you can join</h2>
          <ul class="panel divide-y divide-line">
            <li v-for="c in data.open" :key="c.id" class="flex flex-wrap items-center justify-between gap-x-4 gap-y-3 p-4"><div class="min-w-0 flex-1 basis-60 text-sm"><h3 class="font-medium break-words">{{ c.name }}</h3><TextView v-if="c.about" class="mt-1 text-quiet" :text="c.about" /></div><UButton color="neutral" variant="outline" :loading="joining === c.id" :disabled="!!joining" :aria-label="`${c.finished ? 'Take again' : 'Join'}: ${c.name}`" @click="join(c.id)">{{ c.finished ? 'Take again' : 'Join' }}</UButton></li>
          </ul>
        </section>
        <section v-if="data.certificates.length" aria-label="Certificates">
          <h2 class="mb-3 font-semibold">Certificates</h2>
          <ul class="panel divide-y divide-line text-sm">
            <li v-for="c in data.certificates" :key="c.id" class="flex flex-wrap items-center justify-between gap-3 p-4"><div class="min-w-0"><p class="font-medium break-words">{{ c.course }}</p><p class="text-quiet"><span :class="c.state !== 'VALID' && 'text-bad'">{{ certificateState[c.state] }}</span>, issued on {{ formatDate(c.issuedOn) }}<template v-if="c.expiresOn">, valid until {{ formatDate(c.expiresOn) }}</template></p></div><UButton v-if="c.state !== 'WITHDRAWN'" color="neutral" variant="outline" icon="i-lucide-file-down" :href="`${api}/certificates/${c.id}/pdf`" target="_blank" external :aria-label="`PDF of ${c.course}`">PDF</UButton></li>
          </ul>
        </section>
        <section v-if="past.length" aria-label="Finished and stopped">
          <h2 class="mb-3 font-semibold">Finished and stopped</h2>
          <ul class="panel divide-y divide-line text-sm"><li v-for="c in past" :key="c.id" class="flex flex-wrap items-center justify-between gap-3 p-4"><RouterLink :to="`${home}/${c.id}`" class="min-w-0 font-medium break-words hover:underline">{{ c.name }}</RouterLink><span class="text-quiet"><template v-if="c.state === 'DONE'">Finished on {{ formatDate(c.completedOn) }}<template v-if="c.score">, quiz score {{ formatNumber(c.score) }}%</template></template><template v-else>Stopped at {{ c.progress }}%</template></span></li></ul>
        </section>
      </div>
    </template>
  </component>
</template>
