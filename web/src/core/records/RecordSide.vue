<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get, post, put, remove } from '../api'
import { formatDate, formatMoment, today } from '../format'
import { me } from '../session'
import FileButton from '../ui/FileButton.vue'
import { attempt } from '../ui/toast'
import LinkInput from './LinkInput.vue'
import type { RecordType } from './types'

const props = defineProps<{ type: RecordType; id: string }>()
const client = useQueryClient()
const tabs = ['Comments', 'Tasks', 'Files', 'Linked', 'Timeline', 'History'] as const
const icons = { Comments: 'i-lucide-message-square', Tasks: 'i-lucide-list-checks', Files: 'i-lucide-paperclip', Linked: 'i-lucide-link', Timeline: 'i-lucide-clock', History: 'i-lucide-history' }
const tab = ref<(typeof tabs)[number]>('Comments')
const base = `/api/records/${props.type.key}/${props.id}`
const files = `/api/files/of/${props.type.key}/${props.id}`
const load = <T,>(name: (typeof tabs)[number], path: string) => useQuery({ queryKey: ['side', props.type.key, props.id, name], queryFn: () => get<T>(path), enabled: computed(() => tab.value === name) })
const refresh = () => client.invalidateQueries({ queryKey: ['side', props.type.key, props.id] })
const doing = async (work: () => Promise<unknown>, done?: string) => { const ok = await attempt(work, done); await refresh(); return ok }

interface Comment { id: string; text: string; userId: string; person: string; at: string }
interface Task { id: string; title: string; assignee: string; dueOn: string | null; done: boolean }
interface Stored { id: string; name: string; size: number; person: string | null; at: string; preview: boolean }
interface Event { action: string; person: string | null; at: string; changes: Record<string, { from: unknown; to: unknown }> }
const comments = load<Comment[]>('Comments', `${base}/comments`)
const tasks = load<Task[]>('Tasks', `${base}/tasks`)
const stored = load<Stored[]>('Files', files)
const events = load<Event[]>('History', `${base}/history`)
interface Moment { kind: 'CHANGE' | 'COMMENT' | 'TASK' | 'FILE' | 'RECORD'; title: string; text: string | null; person: string | null; at: string; link: string | null }
const moments = load<Moment[]>('Timeline', `${base}/timeline`)
const momentIcons = { CHANGE: 'i-lucide-pencil', COMMENT: 'i-lucide-message-square', TASK: 'i-lucide-list-checks', FILE: 'i-lucide-paperclip', RECORD: 'i-lucide-file-plus' }
interface Linked { type: string; title: string; field: string; total: number; latest: { id: string; label: string }[] }
const linked = load<Linked[]>('Linked', `${base}/linked`)
const follow = useQuery({ queryKey: ['side', props.type.key, props.id, 'follow'], queryFn: () => get<{ following: boolean }>(`${base}/follow`) })

const text = ref('')
const mentioned = ref<{ id: string; label: string }[]>([])
const mentionKey = ref(0)
function mention(person: { id: string; label: string } | null) {
  if (person && !mentioned.value.some((m) => m.id === person.id)) mentioned.value.push(person)
  mentionKey.value++
}
async function comment() {
  if (await doing(() => post(`${base}/comments`, { text: text.value, mentions: mentioned.value.map((m) => m.id) }))) { text.value = ''; mentioned.value = [] }
}
const title = ref('')
const due = ref('')
const assignee = ref<string | null>(null)
const taskKey = ref(0)
async function addTask() {
  if (await doing(() => post(`${base}/tasks`, { title: title.value, dueOn: due.value || null, assigneeId: assignee.value }))) { title.value = due.value = ''; assignee.value = null; taskKey.value++ }
}
async function upload(event: globalThis.Event) {
  const input = event.target as HTMLInputElement
  for (const file of input.files ?? []) {
    const form = new FormData()
    form.append('file', file)
    await doing(() => post(files, form), `${file.name} added`)
  }
  input.value = ''
}
const size = (n: number) => (n < 1024 ? `${n} B` : n < 1048576 ? `${Math.round(n / 1024)} KB` : `${(n / 1048576).toFixed(1)} MB`)
const plain = (v: unknown) => (v === null || v === undefined || v === '' ? 'empty' : typeof v === 'object' ? JSON.stringify(v) : String(v))
</script>

<template>
  <aside class="panel" aria-label="About this record">
    <!-- All of them stay in sight: side by side, or in two rows where there is little room. -->
    <div class="@container border-b border-line"><div class="grid grid-cols-3 px-1 @xs:grid-cols-6" role="tablist" aria-label="About this record">
      <button v-for="t in tabs" :key="t" type="button" role="tab" :aria-selected="tab === t" class="-mb-px flex min-w-0 flex-col items-center gap-1 border-b-2 py-2.5 text-xs transition-colors" :class="tab === t ? 'border-brand font-medium text-brand' : 'border-transparent text-quiet hover:text-ink'" @click="tab = t"><UIcon :name="icons[t]" class="size-4" />{{ t }}</button>
    </div></div>
    <div class="p-4 text-sm" role="tabpanel" :aria-label="tab">
      <template v-if="tab === 'Comments'">
        <form class="space-y-2" @submit.prevent="comment">
          <textarea v-model="text" class="input min-h-20" aria-label="Write a comment" placeholder="Write a comment" />
          <p v-if="mentioned.length">Telling {{ mentioned.map((m) => m.label).join(', ') }} <button type="button" class="link" @click="mentioned = []">Clear</button></p>
          <LinkInput id="mention" :key="mentionKey" placeholder="Mention someone" :model-value="null" link-to="platform.member" name="Mention someone" @picked="mention" />
          <div class="flex justify-between gap-2">
            <UButton type="submit" icon="i-lucide-send"  :disabled="!text.trim()">Comment</UButton>
            <UButton color="neutral" variant="ghost"   :aria-pressed="follow.data.value?.following" @click="doing(() => put(`${base}/follow`, { following: !follow.data.value?.following }))">{{ follow.data.value?.following ? 'Stop following' : 'Follow' }}</UButton>
          </div>
        </form>
        <ul class="mt-4 space-y-4">
          <li v-for="c in comments.data.value" :key="c.id" class="flex gap-3">
            <UAvatar :alt="c.person" size="xs" class="mt-0.5" /><div class="min-w-0 flex-1">
            <p class="text-quiet"><span class="font-medium text-ink">{{ c.person }}</span> {{ formatMoment(c.at) }}</p>
            <p class="mt-0.5 whitespace-pre-wrap break-words">{{ c.text }}</p>
            <button v-if="c.userId === me?.userId" type="button" class="link mt-1 text-quiet" @click="doing(() => remove(`/api/comments/${c.id}`))">Remove</button></div>
          </li>
        </ul>
        <p v-if="comments.data.value?.length === 0" class="mt-4 text-quiet">No comments yet.</p>
      </template>

      <template v-else-if="tab === 'Tasks'">
        <form class="space-y-2" @submit.prevent="addTask">
          <input v-model="title" class="input" aria-label="Task" placeholder="What needs doing?" maxlength="500" />
          <div class="grid grid-cols-2 gap-2">
            <LinkInput id="assignee" :key="taskKey" v-model="assignee" placeholder="For you" link-to="platform.member" name="Who does it (you, if empty)" />
            <input v-model="due" type="date" class="input" aria-label="Due date" />
          </div>
          <UButton type="submit" icon="i-lucide-plus"  :disabled="!title.trim()">Add task</UButton>
        </form>
        <ul class="mt-4 space-y-3">
          <li v-for="t in tasks.data.value" :key="t.id">
            <label class="flex items-start gap-3">
              <input type="checkbox" class="mt-0.5 size-4 accent-brand" :checked="t.done" @change="doing(() => put(`/api/tasks/${t.id}`, { done: !t.done }))" />
              <span><span :class="t.done && 'text-quiet line-through'">{{ t.title }}</span><br /><span class="text-quiet">{{ t.assignee }}<template v-if="t.dueOn">, <span :class="!t.done && t.dueOn < today() && 'text-bad'">due {{ formatDate(t.dueOn) }}</span></template></span></span>
            </label>
          </li>
        </ul>
        <p v-if="tasks.data.value?.length === 0" class="mt-4 text-quiet">No tasks yet.</p>
      </template>

      <template v-else-if="tab === 'Files'">
        <FileButton v-if="type.canEdit" label="Add files" multiple @change="upload" />
        <ul class="mt-4 space-y-3">
          <li v-for="f in stored.data.value" :key="f.id">
            <a :href="`/api/files/${f.id}?preview=${f.preview}`" :target="f.preview ? '_blank' : undefined" class="link break-all">{{ f.name }}</a>
            <p class="text-quiet">{{ size(f.size) }}, {{ f.person }}, {{ formatMoment(f.at) }} <button v-if="type.canEdit" type="button" class="link" @click="doing(() => remove(`/api/files/${f.id}`), 'File removed')">Remove</button></p>
          </li>
        </ul>
        <p v-if="stored.data.value?.length === 0" class="mt-4 text-quiet">No files yet.</p>
      </template>

      <template v-else-if="tab === 'Linked'">
        <section v-for="l in linked.data.value" :key="`${l.type} ${l.field}`" class="mb-4 last:mb-0">
          <h3 class="mb-1 font-medium">{{ l.title }} <span class="font-normal text-quiet">as {{ l.field.toLowerCase() }}, {{ l.total }}</span></h3>
          <ul class="space-y-1"><li v-for="r in l.latest" :key="r.id"><RouterLink :to="`/r/${l.type}/${r.id}`" class="link">{{ r.label }}</RouterLink></li></ul>
        </section>
        <p v-if="linked.data.value?.length === 0" class="text-quiet">Nothing links to this yet.</p>
      </template>

      <ul v-else-if="tab === 'Timeline'" class="space-y-4">
        <li v-for="(m, i) in moments.data.value" :key="i" class="flex gap-3">
          <span class="grid size-7 shrink-0 place-items-center rounded-full bg-raised text-quiet"><UIcon :name="momentIcons[m.kind]" class="size-4" /></span>
          <div class="min-w-0"><p v-if="m.kind === 'RECORD'">{{ m.title }} <RouterLink class="link" :to="m.link!">{{ m.text }}</RouterLink></p>
            <template v-else><p><span class="font-medium">{{ m.person ?? 'The system' }}</span> {{ m.title }}</p><p v-if="m.text" class="break-words whitespace-pre-wrap"><a v-if="m.link" class="link" :href="m.link">{{ m.text }}</a><template v-else>{{ m.text }}</template></p></template>
            <p class="text-xs text-quiet">{{ formatMoment(m.at) }}</p></div>
        </li>
      </ul>

      <ul v-else class="ml-1.5 border-l border-line">
        <li v-for="(e, i) in events.data.value" :key="i" class="relative pb-5 pl-5 last:pb-0 before:absolute before:top-1.5 before:-left-[4.5px] before:size-2 before:rounded-full before:bg-brand">
          <p><span class="font-medium">{{ e.person ?? 'The system' }}</span> {{ e.action }}<span class="text-quiet">, {{ formatMoment(e.at) }}</span></p>
          <p v-for="(change, field) in e.changes" :key="field" class="mt-0.5 break-words text-quiet">{{ field }}: {{ plain(change.from) }} → {{ plain(change.to) }}</p>
        </li>
      </ul>
    </div>
  </aside>
</template>
