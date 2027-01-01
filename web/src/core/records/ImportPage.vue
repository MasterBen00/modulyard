<script setup lang="ts">
import { useQueryClient } from '@tanstack/vue-query'
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { get, post } from '../api'
import FileButton from '../ui/FileButton.vue'
import PageHeader from '../ui/PageHeader.vue'
import { useForm } from '../ui/form'
import { attempt, toast } from '../ui/toast'
import FormField from '../ui/FormField.vue'
import LinkInput from './LinkInput.vue'
import { useRoute, useRouter } from 'vue-router'
import { importWorking, type ImportStatus } from './importRun'
import type { Field, RecordType } from './types'

const props = defineProps<{ type: RecordType }>()
interface Uploaded { id: string; headers: string[]; firstRows: string[][]; rowCount: number; suggested: Record<string, string>; source: string | null; fixed: Record<string, string>; together: boolean; extra: string[] }

const client = useQueryClient()
const route = useRoute()
const router = useRouter()
const form = useForm()
const uploaded = ref<Uploaded | null>(null)
const mapping = ref<Record<string, string>>({})
const status = ref<ImportStatus | null>(null)
const runId = ref(typeof route.query.run === 'string' ? route.query.run : '')
let timer = 0
let gone = false
const fields = computed(() => props.type.fields.filter((f) => (!f.readOnly || uploaded.value?.extra.includes(f.name)) && f.kind !== 'LINES'))
// Fields inside lines, such as the items of an order. Rows with the same value in the "#same" column become one record.
const lists = computed(() => props.type.fields.filter((f) => !f.readOnly && f.kind === 'LINES'))
// The same for every row, such as the warehouse of a list of stock.
const fixed = ref<Record<string, string>>({})
const together = ref(false)
const every = computed(() => [...fields.value, ...lists.value.flatMap((l) => (l.lines ?? []).filter((f) => !f.readOnly).map((f) => ({ ...f, name: `${l.name}.${f.name}` })))])
const fixing = computed(() => every.value.filter((f) => f.name in fixed.value))
const free = computed(() => fields.value.filter((f) => !(f.name in fixed.value) && !Object.values(mapping.value).includes(f.name) && ['TEXT', 'CHOICE', 'YES_NO', 'LINK', 'DATE', 'TAGS'].includes(f.kind)))
const set = (name: string, value: string | null) => (fixed.value = { ...fixed.value, [name]: value ?? '' })
const drop = (field: Field) => (fixed.value = Object.fromEntries(Object.entries(fixed.value).filter(([name]) => name !== field.name)))
const SOURCES: Record<string, string> = { SUITE: 'another business suite', SHEET: 'your own list' }
const missing = computed(() => fields.value.filter((f) => f.required && !Object.values(mapping.value).includes(f.name) && !fixed.value[f.name]))

async function upload(event: Event) {
  const input = event.target as HTMLInputElement
  const file = input.files?.[0]
  if (!file) return
  await form.submit(() => send(file))
  // Otherwise the browser says nothing when somebody mends the file and chooses it again.
  input.value = ''
}
async function send(file: File) {
  const body = new FormData()
  body.append('file', file)
  uploaded.value = await post<Uploaded>(`/api/imports/${props.type.key}${route.query.from ? `?source=${encodeURIComponent(String(route.query.from))}` : ''}`, body)
  mapping.value = { ...uploaded.value.suggested }
  fixed.value = { ...uploaded.value.fixed }
  together.value = uploaded.value.together
}
const path = () => `/api/imports/run/${encodeURIComponent(runId.value)}`
const start = (action: 'check' | 'start') => form.submit(async () => {
  const id = uploaded.value!.id
  await post(`/api/imports/run/${id}/${action}`, { mapping: Object.fromEntries(Object.entries(mapping.value).filter(([, name]) => name)), source: uploaded.value!.source, fixed: Object.fromEntries(Object.entries(fixed.value).filter(([, value]) => value)), together: together.value })
  if (gone) return
  runId.value = id
  await router.replace({ query: { ...route.query, run: id } })
  await refresh()
})
async function refresh() {
  const answer = await get<ImportStatus>(path())
  if (gone || answer.recordType !== props.type.key || answer.status === 'uploaded') return
  status.value = answer
  if (importWorking(answer.status)) timer = window.setTimeout(() => attempt(refresh), 1000)
  else if (answer.status === 'done' || answer.status === 'undone') await client.invalidateQueries({ queryKey: ['list'] })
}
const importRight = () => form.submit(async () => {
  await post(`${path()}/import-right`)
  await refresh()
})
async function again() {
  clearTimeout(timer)
  status.value = null
  uploaded.value = null
  runId.value = ''
  await router.replace({ query: { ...route.query, run: undefined } })
}
async function undo() {
  await attempt(async () => {
    const { kept } = await post<{ kept: number }>(`${path()}/undo`)
    toast(kept ? `Undone. ${kept} changed records were kept.` : 'Undone')
    await refresh()
  })
}
onMounted(() => { if (runId.value) void attempt(refresh) })
onBeforeUnmount(() => { gone = true; clearTimeout(timer) })
</script>

<template>
  <PageHeader :title="`Import ${type.pluralTitle.toLowerCase()}`" :back="{ to: `/r/${type.key}`, title: type.pluralTitle }" />
  <p v-if="form.problem.value" role="alert" class="panel mb-4 px-4 py-3 text-sm text-bad">{{ form.fields.value.file ?? form.problem.value }}</p>

  <section v-if="!uploaded && !status" class="panel max-w-xl p-5">
    <p class="mb-4 text-sm">Choose a .csv or .xlsx file with headings in the first row. You can check it before anything is added.</p>
    <div class="flex flex-wrap gap-2">
    <FileButton main :busy="form.busy.value" :label="form.busy.value ? 'Reading…' : 'Choose file'" accept=".csv,.xlsx" @change="upload" />
    <UButton color="neutral" variant="outline" external icon="i-lucide-download" :to="`/api/imports/${type.key}/empty.xlsx`">Empty file with headings</UButton>
    </div>
  </section>

  <section v-else-if="uploaded && !status" class="panel p-5">
    <h2 class="font-semibold">Match the columns</h2>
    <p v-if="uploaded.source" class="mt-1 text-sm">This file looks like one from {{ SOURCES[uploaded.source.split('.')[0]!] ?? uploaded.source }}. Its words are changed into ours, such as the kind of a record.</p>
    <p class="mt-1 mb-4 text-sm text-quiet">{{ uploaded.rowCount }} rows found. Columns you skip are left out.<template v-if="lists.length"> To give one {{ type.title.toLowerCase() }} several lines, use one row for each line and choose "Rows with the same value belong together" for a column they share, such as a number.</template></p>
    <div class="overflow-x-auto">
      <table class="table">
        <thead><tr><th scope="col">Column in your file</th><th scope="col">Examples</th><th scope="col">Goes into</th></tr></thead>
        <tbody>
          <tr v-for="(header, i) in uploaded.headers" :key="i">
            <th scope="row">{{ header || `Column ${i + 1}` }}</th>
            <td class="max-w-72 truncate text-quiet">{{ uploaded.firstRows.map((r) => r[i]).filter(Boolean).slice(0, 3).join(', ') }}</td>
            <td><select v-model="mapping[i]" class="input" :aria-label="`${header} goes into`"><option :value="undefined">Skip</option><option v-for="f in fields" :key="f.name" :value="f.name">{{ f.title }}{{ f.required ? ' (required)' : '' }}</option><optgroup v-for="l in lists" :key="l.name" :label="`${l.title}, one for each row`"><option v-for="f in l.lines.filter((x) => !x.readOnly)" :key="f.name" :value="`${l.name}.${f.name}`">{{ f.title }}</option></optgroup><option v-if="lists.length" value="#same">Rows with the same value belong together</option></select></td>
          </tr>
        </tbody>
      </table>
    </div>
    <fieldset class="mt-6 border-t border-line pt-5">
      <legend class="sr-only">The same for every row</legend>
      <h3 class="text-sm font-medium">The same for every row</h3>
      <p class="mt-1 text-sm text-quiet">A row that has its own value keeps it.</p>
      <div class="mt-3 grid gap-4 sm:grid-cols-2 lg:grid-cols-3">
        <div v-for="f in fixing" :key="f.name" class="flex items-end gap-1">
          <FormField v-slot="x" :label="f.title" class="min-w-0 flex-1">
            <select v-if="f.kind === 'CHOICE' || f.kind === 'YES_NO'" :id="x.id" class="input" :value="fixed[f.name]" @change="set(f.name, ($event.target as HTMLSelectElement).value)">
              <option value="">Choose…</option><option v-for="c in f.kind === 'CHOICE' ? f.choices : [{ value: 'yes', title: 'Yes' }, { value: 'no', title: 'No' }]" :key="c.value" :value="c.value">{{ c.title }}</option>
            </select>
            <LinkInput v-else-if="f.kind === 'LINK'" :id="x.id" :model-value="fixed[f.name] || null" :link-to="f.linkTo!" :where="f.linkWhere" @update:model-value="set(f.name, $event)" />
            <input v-else :id="x.id" class="input" :type="f.kind === 'DATE' ? 'date' : 'text'" :value="fixed[f.name]" @input="set(f.name, ($event.target as HTMLInputElement).value)" />
          </FormField>
          <UButton color="neutral" variant="ghost" icon="i-lucide-x" :aria-label="`Leave out ${f.title}`" @click="drop(f)" />
        </div>
        <FormField v-if="free.length" v-slot="x" label="Add a field">
          <select :id="x.id" class="input" value="" @change="set(($event.target as HTMLSelectElement).value, '')"><option value="">Choose…</option><option v-for="f in free" :key="f.name" :value="f.name">{{ f.title }}</option></select>
        </FormField>
      </div>
      <label v-if="lists.length" class="mt-4 flex items-center gap-2.5 text-sm"><input v-model="together" type="checkbox" />All rows together make one {{ type.title.toLowerCase() }}</label>
    </fieldset>
    <p v-if="missing.length" class="mt-4 text-sm text-bad">Still to match: {{ missing.map((f) => f.title).join(', ') }}</p>
    <div class="mt-4 flex flex-wrap gap-2">
      <UButton :disabled="form.busy.value || missing.length > 0" @click="start('check')">Check first</UButton>
      <UButton color="neutral" variant="outline" :disabled="form.busy.value || missing.length > 0" @click="start('start')">Import {{ uploaded.rowCount }} rows</UButton>
    </div>
  </section>

  <section v-else-if="status" class="panel max-w-2xl p-5" aria-live="polite">
    <template v-if="importWorking(status.status)">
      <h2 class="font-semibold">{{ status.status === 'checking' ? 'Checking…' : 'Importing…' }}</h2>
      <UProgress class="mt-3" :model-value="status.nextRow" :max="status.rowCount" />
      <p class="mt-1 text-sm text-quiet">{{ status.nextRow }} of {{ status.rowCount }} rows. You can leave this page and come back.</p>
    </template>
    <template v-else-if="status.status === 'check_failed'">
      <h2 class="font-semibold">The check could not finish</h2>
      <UButton class="mt-4" @click="again">Choose a file</UButton>
    </template>
    <template v-else>
      <h2 class="font-semibold">{{ status.status === 'checked' ? `${status.right} of ${status.rowCount} rows are right` : status.status === 'undone' ? 'Import undone' : `${status.added} added` }}</h2>
      <template v-if="status.problems.length">
        <p class="mt-2 text-sm">{{ status.problems.length }} rows to fix:</p>
        <ul class="mt-2 space-y-1 text-sm text-quiet"><li v-for="p in status.problems.slice(0, 10)" :key="p.row">Row {{ p.row + 2 }}: {{ p.message }}</li></ul>
        <UButton color="neutral" variant="outline" external class="mt-3" :to="`${path()}/problems.csv`">Download rows to fix</UButton>
      </template>
      <div v-if="status.status === 'checked'" class="mt-5 flex flex-wrap gap-2">
        <UButton v-if="status.right" :loading="form.busy.value" @click="importRight">Import the right rows</UButton>
        <UButton color="neutral" variant="outline" @click="again">Choose another file</UButton>
      </div>
      <div v-else class="mt-5 flex gap-2">
        <UButton :to="`/r/${type.key}`">See {{ type.pluralTitle.toLowerCase() }}</UButton>
        <UButton color="neutral" variant="outline" v-if="status.status === 'done' && status.added" @click="undo">Undo this import</UButton>
      </div>
    </template>
  </section>
</template>
