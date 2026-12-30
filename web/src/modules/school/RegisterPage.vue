<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref, watch } from 'vue'
import { onBeforeRouteLeave, onBeforeRouteUpdate, useRoute, useRouter } from 'vue-router'
import { get, put } from '../../core/api'
import { formatDate, today } from '../../core/format'
import PageHeader from '../../core/ui/PageHeader.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'
import { REASONS, STATES, plus, type TodayLesson } from './kit'

interface Pupil { enrolment: string; student: string; name: string; knownAs: string | null; roll: number | null; photo: boolean; state: string | null; minutes: number | null; note: string | null; excuse: string | null; asked: boolean; health: string | null; birthday: boolean }
interface Register { klass: string; name: string; date: string; closed: string | null; byLesson: boolean; lessons: TodayLesson[]; period: string | null; pupils: Pupil[]; canEdit: boolean }
interface Row { state: string; minutes: string; note: string }
const route = useRoute()
const router = useRouter()
const client = useQueryClient()
const klass = computed(() => String(route.params.klass))
const date = computed(() => (/^\d{4}-\d{2}-\d{2}$/.test(String(route.query.date ?? '')) ? String(route.query.date) : today()))
const period = computed(() => String(route.query.period ?? ''))
const { data: d, error } = useQuery({ queryKey: computed(() => ['school', 'register', klass.value, date.value, period.value]), queryFn: () => get<Register>(`/api/school/register?klass=${klass.value}&date=${date.value}${period.value ? `&period=${period.value}` : ''}`), refetchOnWindowFocus: false })
const rows = ref<Record<string, Row>>({})
const changed = ref(false)
const taken = computed(() => !!d.value?.pupils.some((p) => p.state))
// Everybody is here until somebody says otherwise, except children whose family wrote to us.
watch(d, (r) => { if (r) { rows.value = Object.fromEntries(r.pupils.map((p) => [p.enrolment, { state: p.state ?? (p.excuse ? (p.asked ? 'ABSENT' : 'EXCUSED') : 'HERE'), minutes: String(p.minutes ?? ''), note: p.note ?? '' }])); changed.value = false } }, { immediate: true })
const count = (state: string) => Object.values(rows.value).filter((r) => r.state === state).length
function set(id: string, state: string) { rows.value[id]!.state = state; changed.value = true }
const form = useForm()
async function save() {
  const r = d.value!
  const marks = r.pupils.map((p) => { const x = rows.value[p.enrolment]!; return { enrolment: p.enrolment, state: x.state, minutes: x.state === 'LATE' && /^\d+$/.test(x.minutes.trim()) ? Number(x.minutes) : null, note: x.note.trim() || null } })
  if (!(await form.submit(() => put('/api/school/register', { klass: r.klass, date: r.date, period: r.byLesson ? r.period : null, marks })))) return
  changed.value = false
  toast('Register saved')
  await client.invalidateQueries({ queryKey: ['school'] })
}
const go = (query: Record<string, string | undefined>) => void router.replace({ query: { ...route.query, ...query } })
const leave = () => !changed.value || window.confirm('Leave without saving the register?')
onBeforeRouteLeave(leave)
onBeforeRouteUpdate(leave)
</script>

<template>
  <PageHeader :title="d ? `Register of ${d.name}` : 'Register'" :note="formatDate(date)" :back="{ to: date === today() ? '/school/day' : `/school/day?date=${date}`, title: 'School day' }">
    <div class="flex items-center gap-1" role="group" aria-label="Day">
      <UButton color="neutral" variant="outline" icon="i-lucide-chevron-left" aria-label="The day before" @click="go({ date: plus(date, -1), period: undefined })" />
      <input :value="date" type="date" :max="today()" class="input w-auto" aria-label="Day" @change="go({ date: ($event.target as HTMLInputElement).value || undefined, period: undefined })">
      <UButton color="neutral" variant="outline" icon="i-lucide-chevron-right" aria-label="The next day" :disabled="date >= today()" @click="go({ date: plus(date, 1), period: undefined })" />
    </div>
    <select v-if="d?.byLesson && d.lessons.length" :value="d.period" class="input w-auto" aria-label="Lesson" @change="go({ period: ($event.target as HTMLSelectElement).value })"><option v-for="l in d.lessons" :key="l.lesson.slot" :value="l.lesson.period">{{ l.starts }} {{ l.lesson.subject }}</option></select>
  </PageHeader>
  <p v-if="error && !d" role="alert" class="text-bad">{{ error.message }}</p>
  <USkeleton v-else-if="!d" class="h-96 w-full rounded-xl" aria-label="Loading" />
  <p v-else-if="d.closed" class="panel p-6 text-sm">No school on this day: {{ d.closed }}.</p>
  <p v-else-if="d.byLesson && !d.lessons.length" class="panel p-6 text-sm">This class has no lesson on this day.</p>
  <p v-else-if="!d.pupils.length" class="panel p-6 text-sm">There are no students in this class on this day.</p>
  <form v-else class="max-w-3xl" novalidate @submit.prevent="save">
    <p class="mb-3 text-sm" aria-live="polite"><span v-if="!taken" class="font-medium">Everybody is here until you say otherwise.</span> {{ count('HERE') }} here, {{ count('LATE') }} late, {{ count('ABSENT') + count('EXCUSED') }} missing</p>
    <ul class="panel divide-y divide-line text-sm" aria-label="Students">
      <li v-for="p in d.pupils" :key="p.enrolment" class="p-3 sm:px-4" :aria-label="p.name">
        <div class="flex flex-wrap items-center justify-between gap-x-4 gap-y-2">
          <div class="flex min-w-0 items-center gap-3"><span class="w-6 shrink-0 text-right text-quiet tabular-nums">{{ p.roll }}</span><span class="min-w-0"><RouterLink :to="`/r/school.student/${p.student}`" class="font-medium hover:underline">{{ p.name }}</RouterLink><span v-if="p.knownAs" class="text-quiet"> ({{ p.knownAs }})</span><UIcon v-if="p.birthday" name="i-lucide-cake" class="ml-1.5 inline-block size-4 align-text-bottom text-brand" aria-label="Birthday" />
            <span v-if="p.excuse" class="block text-xs text-warning">{{ REASONS[p.excuse] }}{{ p.asked ? ', the family asks to excuse this' : ', excused' }}</span><span v-if="p.health" class="flex items-start gap-1 text-xs text-bad"><UIcon name="i-lucide-heart-pulse" class="mt-0.5 size-3.5 shrink-0" />{{ p.health }}</span></span></div>
          <div class="ml-9 flex gap-1 sm:ml-0" role="group" :aria-label="`Is ${p.name} here?`">
            <button v-for="(title, s) in STATES" :key="s" type="button" class="min-h-10 rounded-md border px-2.5 text-sm sm:px-3" :disabled="!d.canEdit" :aria-pressed="rows[p.enrolment]?.state === s" :class="rows[p.enrolment]?.state !== s ? 'border-line text-quiet hover:text-ink' : s === 'HERE' ? 'border-success bg-success/15 font-medium text-success' : s === 'ABSENT' ? 'border-bad bg-bad/15 font-medium text-bad' : 'border-warning bg-warning/15 font-medium text-warning'" @click="set(p.enrolment, s)">{{ title }}</button>
          </div>
        </div>
        <div v-if="rows[p.enrolment] && rows[p.enrolment]!.state !== 'HERE'" class="mt-2 ml-9 flex gap-2">
          <input v-if="rows[p.enrolment]!.state === 'LATE'" v-model="rows[p.enrolment]!.minutes" class="input w-24" inputmode="numeric" placeholder="Minutes" :aria-label="`Minutes ${p.name} was late`" :disabled="!d.canEdit" @input="changed = true">
          <input v-model="rows[p.enrolment]!.note" class="input min-w-0 flex-1" maxlength="500" placeholder="Note" :aria-label="`Note about ${p.name}`" :disabled="!d.canEdit" @input="changed = true">
        </div>
      </li>
    </ul>
    <p v-if="form.problem.value" role="alert" class="mt-3 text-sm text-bad">{{ form.problem.value }}</p>
    <div v-if="d.canEdit" class="sticky bottom-0 mt-4 flex items-center gap-3 bg-canvas/95 py-3"><UButton type="submit" size="lg" :loading="form.busy.value">Save register</UButton><span v-if="!changed && taken" class="flex items-center gap-1.5 text-sm text-success"><UIcon name="i-lucide-check" class="size-4" />Saved</span></div>
    <p v-else class="mt-4 text-sm text-quiet">{{ date > today() ? 'This day has not come yet.' : `Only the teachers of ${d.name} take this register.` }}</p>
  </form>
</template>
