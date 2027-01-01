<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { onBeforeRouteLeave, useRoute } from 'vue-router'
import { get, post, put } from '../../core/api'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import PageHeader from '../../core/ui/PageHeader.vue'
import PageProblem from '../../core/ui/PageProblem.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'
import LessonEditor from './LessonEditor.vue'
import { count, newKey } from './text'
import { kinds, type Block, type Content, type Editor, type Kind, type Lesson, type Section } from './types'

/** Where a trainer writes a course. Learners see nothing of it before it is published. */
const route = useRoute()
const id = route.params.id as string
const path = `/api/m/learning/courses/${id}`
const client = useQueryClient()
const { data, error } = useQuery({ queryKey: ['learning-course', id], queryFn: () => get<Editor>(path), refetchOnWindowFocus: false, refetchOnReconnect: false, staleTime: Infinity, gcTime: 0 })
const form = useForm()
const content = ref<Content>()
const names = ref<Record<string, string>>({})
const banks = ref<Record<string, string>>({})
/** An empty field is nothing, not an empty text. */
const plain = (c?: Content) => JSON.stringify(c, (_, v: unknown) => (v === '' ? null : v))
const savedText = ref('')
const saved = ref(0)
function take(c: Content, n: number) { content.value = JSON.parse(JSON.stringify(c)) as Content; savedText.value = plain(content.value); saved.value = n }
watch(data, (d) => { if (d) { take(d.content, d.saved); names.value = { ...d.files }; banks.value = { ...d.banks }; issues.value = d.issues; changed.value = d.changed; chosen.value ??= d.content.sections.flatMap((s) => s.lessons)[0]?.key ?? null } })
const issues = ref<Editor['issues']>([])
const changed = ref(false)
const chosen = ref<string | null>(null)
const lessons = computed(() => content.value?.sections.flatMap((s) => s.lessons) ?? [])
const lesson = computed(() => lessons.value.find((l) => l.key === chosen.value))
const sectionOf = computed(() => content.value?.sections.findIndex((s) => s.lessons.some((l) => l.key === chosen.value)) ?? -1)
const dirty = computed(() => !!data.value?.canEdit && !!content.value && plain(content.value) !== savedText.value)
const stops = computed(() => issues.value.filter((x) => x.stop))

async function save() {
  const sent = plain(content.value)
  const worked = await form.submit(async () => {
    const r = await put<{ saved: number; changed: boolean; content: Content; issues: Editor['issues'] }>(path, { saved: saved.value, content: JSON.parse(sent) as Content })
    // What was typed meanwhile stays, and is saved the next time.
    if (plain(content.value) === sent) take(r.content, r.saved)
    else { saved.value = r.saved; savedText.value = plain(r.content) }
    issues.value = r.issues
    changed.value = r.changed
  })
  if (worked) toast('Saved')
  return worked
}
onBeforeRouteLeave(() => !dirty.value || window.confirm('Leave without saving your changes?'))
const warn = (event: BeforeUnloadEvent) => { if (dirty.value) event.preventDefault() }
const shortcut = (event: KeyboardEvent) => { if ((event.ctrlKey || event.metaKey) && event.key === 's') { event.preventDefault(); if (dirty.value && !form.busy.value) void save() } }
onMounted(() => { addEventListener('beforeunload', warn); addEventListener('keydown', shortcut) })
onBeforeUnmount(() => { removeEventListener('beforeunload', warn); removeEventListener('keydown', shortcut) })

function addSection() { content.value!.sections.push({ key: newKey(), title: '', lessons: [] }) }
function add(section: Section, kind: Kind) {
  const l: Lesson = { key: newKey(), kind, title: '', required: true, minutes: null, blocks: [], task: kind === 'ASSIGNMENT' ? { most: '100', pass: '50', files: true } : null, quiz: kind === 'QUIZ' ? { draws: [{ bank: null, count: null }], minutes: null, attempts: null, pass: '80', shuffle: true, show: 'ANSWERS' } : null }
  section.lessons.push(l)
  chosen.value = l.key
}
const menu = (s: Section) => (Object.keys(kinds) as Kind[]).map((k) => ({ label: kinds[k].title, icon: kinds[k].icon, onSelect: () => add(s, k) }))
/** Up or down, and into the section beside it at the edge. */
function move(section: number, at: number, by: -1 | 1) {
  const all = content.value!.sections
  const from = all[section]!.lessons
  const [l] = from.splice(at, 1)
  if (at + by >= 0 && at + by <= from.length) from.splice(at + by, 0, l!)
  else if (by < 0) all[section - 1]!.lessons.push(l!)
  else all[section + 1]!.lessons.unshift(l!)
}
const canMove = (section: number, at: number, by: -1 | 1) => (by < 0 ? at > 0 || section > 0 : at < content.value!.sections[section]!.lessons.length - 1 || section < content.value!.sections.length - 1)
function moveSection(at: number, by: -1 | 1) { const all = content.value!.sections; const [s] = all.splice(at, 1); all.splice(at + by, 0, s!) }
function removeSection(at: number) {
  const s = content.value!.sections[at]!
  if (!s.lessons.length || window.confirm(`Remove this section and ${count(s.lessons.length, 'lesson')}?`)) content.value!.sections.splice(at, 1)
}
function removeLesson() {
  const s = content.value!.sections[sectionOf.value]!
  s.lessons = s.lessons.filter((l) => l.key !== chosen.value)
  chosen.value = null
}
/** The other parts of a package, right behind the lesson that is open. */
function addParts(parts: { title: string; block: Block }[]) {
  const all = content.value!.sections[sectionOf.value]!.lessons
  all.splice(all.findIndex((l) => l.key === chosen.value) + 1, 0, ...parts.map((p): Lesson => ({ key: newKey(), kind: 'PACKAGE', title: p.title, required: true, minutes: null, blocks: [p.block], task: null, quiz: null })))
}
function toSection(to: number) {
  const l = lesson.value!
  const from = content.value!.sections[sectionOf.value]!
  from.lessons = from.lessons.filter((x) => x.key !== l.key)
  content.value!.sections[to]!.lessons.push(l)
}

const publishing = ref(false)
const note = ref('')
const publishForm = useForm()
async function ready() { if (dirty.value && !(await save())) return; if (stops.value.length) toast('Fix what is listed under “To look at” first.', true); else publishing.value = true }
async function publish() {
  if (!(await publishForm.submit(async () => { const r = await post<{ number: number }>(`${path}/publish`, { saved: saved.value, note: note.value }); toast(`Version ${r.number} is published`) }))) return
  publishing.value = false
  note.value = ''
  changed.value = false
  await Promise.all([client.invalidateQueries({ queryKey: ['record', 'learning.course', id] }), client.invalidateQueries({ queryKey: ['learning-course', id] }), client.invalidateQueries({ queryKey: ['list'] })])
}
</script>

<template>
  <PageProblem v-if="error" :text="error.message" />
  <template v-else>
    <PageHeader :title="data?.name ?? 'Course'" :back="{ to: `/r/learning.course/${id}`, title: 'Course' }">
      <template v-if="data?.canEdit">
        <UButton :disabled="!dirty" color="neutral" variant="outline" :loading="form.busy.value" @click="save">Save</UButton>
        <UButton icon="i-lucide-send" :disabled="!dirty && !changed" @click="ready">Publish</UButton>
      </template>
    </PageHeader>
    <p v-if="form.problem.value" role="alert" class="panel mb-4 px-4 py-3 text-sm text-bad">{{ form.problem.value }}</p>
    <USkeleton v-if="!data || !content" class="h-[32rem] w-full rounded-xl" aria-label="Loading" />
    <div v-else class="grid grid-cols-1 items-start gap-6 lg:grid-cols-[minmax(0,22rem)_minmax(0,1fr)]">
      <div class="min-w-0 space-y-6" :inert="!data.canEdit">
        <section v-for="(s, i) in content.sections" :key="s.key" class="panel p-3" :aria-label="`Section ${i + 1}`">
          <div class="flex items-center gap-1">
            <input v-model="s.title" class="input min-w-0 flex-1 font-medium" maxlength="200" placeholder="Title of the section" :aria-label="`Title of section ${i + 1}`" />
            <UButton size="xs" color="neutral" variant="ghost" icon="i-lucide-arrow-up" :disabled="!i" :aria-label="`Move section ${i + 1} up`" @click="moveSection(i, -1)" />
            <UButton size="xs" color="neutral" variant="ghost" icon="i-lucide-arrow-down" :disabled="i === content.sections.length - 1" :aria-label="`Move section ${i + 1} down`" @click="moveSection(i, 1)" />
            <UButton size="xs" color="neutral" variant="ghost" icon="i-lucide-trash-2" :aria-label="`Remove section ${i + 1}`" @click="removeSection(i)" />
          </div>
          <ul class="mt-2 space-y-0.5">
            <li v-for="(l, k) in s.lessons" :key="l.key" class="flex items-center rounded-md" :class="l.key === chosen ? 'bg-raised' : 'hover:bg-raised'">
              <button type="button" class="flex min-h-10 min-w-0 flex-1 items-center gap-2 px-2 text-left text-sm" :aria-current="l.key === chosen ? 'true' : undefined" @click="chosen = l.key"><UIcon :name="kinds[l.kind].icon" class="size-4 shrink-0" :class="stops.some((x) => x.lesson === l.key) ? 'text-bad' : 'text-quiet'" /><span class="min-w-0 truncate" :class="!l.title && 'text-quiet'">{{ l.title || `New ${kinds[l.kind].title.toLowerCase()}` }}</span></button>
              <UButton size="xs" color="neutral" variant="ghost" icon="i-lucide-arrow-up" :disabled="!canMove(i, k, -1)" :aria-label="`Move ${l.title || 'lesson'} up`" @click="move(i, k, -1)" />
              <UButton size="xs" color="neutral" variant="ghost" icon="i-lucide-arrow-down" :disabled="!canMove(i, k, 1)" :aria-label="`Move ${l.title || 'lesson'} down`" @click="move(i, k, 1)" />
            </li>
          </ul>
          <UDropdownMenu :items="menu(s)"><UButton class="mt-2" size="sm" color="neutral" variant="ghost" icon="i-lucide-plus" :aria-label="`Add a lesson to section ${i + 1}`">Add a lesson</UButton></UDropdownMenu>
        </section>
        <UButton color="neutral" variant="outline" icon="i-lucide-plus" @click="addSection">Add a section</UButton>
        <section class="panel space-y-4 p-4 text-sm" aria-label="Rules">
          <h2 class="font-semibold">Rules</h2>
          <label class="flex cursor-pointer items-start gap-3"><input v-model="content.inOrder" type="checkbox" class="mt-0.5" /><span>Lessons open one after the other<span class="block text-quiet">Every required lesson has to be done before the next one opens.</span></span></label>
          <label class="flex cursor-pointer items-start gap-3"><input v-model="content.certificate" type="checkbox" class="mt-0.5" /><span>Give a certificate<span class="block text-quiet">Only when all required lessons and courses are done.</span></span></label>
          <FormField v-if="content.certificate" v-slot="x" label="Months it is valid" help="Empty for always."><input :id="x.id" v-model.number="content.validMonths" type="number" min="1" max="600" class="input" :aria-describedby="x.describedby" /></FormField>
        </section>
        <section v-if="issues.length" class="panel p-4 text-sm" aria-label="To look at">
          <h2 class="mb-2 font-semibold">To look at</h2>
          <ul class="space-y-2"><li v-for="(x, i) in issues" :key="i" class="flex gap-2"><UIcon :name="x.stop ? 'i-lucide-circle-x' : 'i-lucide-triangle-alert'" class="mt-0.5 size-4 shrink-0" :class="x.stop ? 'text-bad' : 'text-warning'" /><button v-if="x.lesson" type="button" class="min-w-0 text-left break-words hover:underline" @click="chosen = x.lesson">{{ x.text }}</button><span v-else class="min-w-0 break-words">{{ x.text }}</span></li></ul>
          <p v-if="dirty" class="mt-3 text-quiet">Looked at when you save.</p>
        </section>
      </div>
      <LessonEditor v-if="lesson" :key="lesson.key" :lesson :course="id" :can-edit="data.canEdit" :names :banks :sections="content.sections.map((s, i) => s.title || `Section ${i + 1}`)" :section="sectionOf" @remove="removeLesson" @section="toSection" @more="addParts" />
      <UEmpty v-else class="panel" icon="i-lucide-book-open" :title="lessons.length ? 'Choose a lesson' : 'Nothing here yet'" :description="lessons.length ? 'Choose one on the left to change it.' : 'Add a section, and then lessons: pages, quizzes, assignments and sessions.'" />
    </div>
    <ModalDialog v-if="publishing" title="Publish this course?" @close="publishing = false">
      <form class="space-y-4" novalidate @submit.prevent="publish">
        <p class="text-sm">New learners get this version, with the questions as they are now. Whoever is learning already stays on the version they started, until you move them.</p>
        <FormField v-slot="x" label="What is new?" help="For your own history."><textarea :id="x.id" v-model="note" class="input min-h-20" maxlength="1000" :aria-describedby="x.describedby" /></FormField>
        <p v-if="publishForm.problem.value" role="alert" class="text-sm text-bad">{{ publishForm.problem.value }}</p>
        <UButton type="submit" :loading="publishForm.busy.value">Publish</UButton>
      </form>
    </ModalDialog>
  </template>
</template>
