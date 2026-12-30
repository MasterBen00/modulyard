<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get, post } from '../../core/api'
import { formatMoment, today } from '../../core/format'
import { listWith } from '../../core/records/address'
import { records } from '../../core/records/client'
import type { Rec, RecordType } from '../../core/records/types'
import { can } from '../../core/session'
import { attempt } from '../../core/ui/toast'
import EnrolDialog from './EnrolDialog.vue'
import SessionDialog from './SessionDialog.vue'
import RequirementsPanel from './RequirementsPanel.vue'
import { count } from './text'
import type { Editor } from './types'

const props = defineProps<{ type: RecordType; record: Rec }>()
const id = props.record.id
const client = useQueryClient()
const { data } = useQuery({ queryKey: ['learning-course-view', id, computed(() => props.record.version)], queryFn: () => get<Editor>(`/api/m/learning/courses/${id}`) })
const newest = computed(() => data.value?.versions[0])
const learning = computed(() => data.value?.versions.reduce((n, v) => n + v.learning, 0) ?? 0)
const done = computed(() => data.value?.versions.reduce((n, v) => n + v.done, 0) ?? 0)
const older = computed(() => data.value?.versions.slice(1).reduce((n, v) => n + v.learning, 0) ?? 0)
const meets = computed(() => data.value?.versions.length && data.value.content.sections.some((s) => s.lessons.some((l) => l.kind === 'SESSION')))
const { data: dates, error: datesError } = useQuery({ queryKey: ['learning-sessions', id], queryFn: () => records('learning.session').find({ filters: [{ field: 'courseId', operator: 'is', value: id }, { field: 'state', operator: 'is', value: 'PLANNED' }, { field: 'date', operator: 'at_least', value: today() }], sort: 'date', size: 5 }), enabled: computed(() => can('learning.session.view')) })
const refresh = () => Promise.all([client.invalidateQueries({ queryKey: ['learning-course-view', id] }), client.invalidateQueries({ queryKey: ['learning-sessions', id] }), client.invalidateQueries({ queryKey: ['list'] })])
const adding = ref(false)
const planning = ref(false)
const moving = ref(false)
const stayed = ref<string[]>([])
async function move() {
  if (!window.confirm(`Move ${count(older.value, 'learner')} to version ${newest.value!.number}? Lessons that are in both versions stay done. New lessons have to be done, too.`)) return
  moving.value = true
  await attempt(async () => { stayed.value = (await post<{ moved: number; stayed: string[] }>(`/api/m/learning/courses/${id}/move`)).stayed }, 'Moved')
  moving.value = false
  await refresh()
}
</script>

<template>
  <section class="panel space-y-3 p-4 text-sm" aria-label="Content">
    <h2 class="font-semibold">Content</h2>
    <USkeleton v-if="!data" class="h-16 w-full" aria-label="Loading" />
    <template v-else>
      <p v-if="!newest">Nobody can start before it is published.</p>
      <p v-else>Version {{ newest.number }}, published {{ formatMoment(newest.publishedAt) }}.<span v-if="data.changed" class="block text-warning">There are changes that are not published yet.</span></p>
      <UButton :to="`/learning/courses/${id}`" :color="newest ? 'neutral' : 'primary'" :variant="newest ? 'outline' : 'solid'" icon="i-lucide-pencil">{{ data.canEdit ? 'Lessons and rules' : 'Look at the lessons' }}</UButton>
    </template>
  </section>
  <RequirementsPanel v-if="newest && data && can('learning.requirements.view')" :course="id" :version="newest.number" :editable="data.canEdit && data.state === 'LIVE'" />
  <section v-if="data?.versions.length" class="panel space-y-3 p-4 text-sm" aria-label="Learners">
    <h2 class="font-semibold">Learners</h2>
    <p><RouterLink :to="listWith('learning.enrolment', [{ field: 'courseId', operator: 'is', value: id }])" class="link">{{ count(learning, 'person', 'people') }} learning, {{ done }} finished</RouterLink></p>
    <UButton v-if="data.canEdit && data.state === 'LIVE' && can('learning.enrolment.create')" icon="i-lucide-user-plus" @click="adding = true">Add people</UButton>
    <div v-if="older && data.canEdit && can('learning.enrolment.edit')" class="space-y-2 border-t border-line pt-3"><p>{{ count(older, 'learner') }} {{ older === 1 ? 'is' : 'are' }} still on an older version. They can finish it as it is.</p><UButton color="neutral" variant="outline" :loading="moving" @click="move">Move to version {{ newest!.number }}</UButton></div>
    <ul v-if="stayed.length" class="space-y-1 text-quiet"><li v-for="s in stayed" :key="s" class="break-words">{{ s }}</li></ul>
  </section>
  <section v-if="meets && can('learning.session.view')" class="panel space-y-3 p-4 text-sm" aria-label="Sessions to come">
    <h2 class="font-semibold">Sessions to come</h2>
    <ul v-if="dates?.rows.length" class="space-y-2"><li v-for="s in dates.rows" :key="s.id" class="flex justify-between gap-3"><RouterLink :to="`/r/learning.session/${s.id}`" class="link min-w-0 break-words">{{ s.values.name }}</RouterLink><span class="shrink-0 text-quiet tabular-nums">{{ s.values.taken ?? 0 }} of {{ s.values.places }}</span></li></ul>
    <p v-else-if="datesError" role="alert" class="text-bad">{{ datesError.message }}</p>
    <p v-else-if="dates" class="text-quiet">No date is planned.</p>
    <UButton v-if="data?.canEdit && can('learning.session.create')" color="neutral" variant="outline" icon="i-lucide-calendar-plus" @click="planning = true">Plan a session</UButton>
  </section>
  <section v-if="data && data.versions.length > 1" class="panel p-4 text-sm" aria-label="Versions">
    <h2 class="mb-2 font-semibold">Versions</h2>
    <ul class="space-y-2"><li v-for="v in data.versions" :key="v.number"><span class="font-medium">Version {{ v.number }}</span><span class="text-quiet">, {{ formatMoment(v.publishedAt) }}<template v-if="v.person">, {{ v.person }}</template>. {{ v.learning }} learning, {{ v.done }} finished.</span><span v-if="v.note" class="block break-words">{{ v.note }}</span></li></ul>
  </section>
  <EnrolDialog v-if="adding" :course="id" @close="adding = false" @added="refresh" />
  <SessionDialog v-if="planning" :course="id" @close="planning = false" @planned="planning = false; refresh()" />
</template>
