<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { get, post } from '../../core/api'
import { formatDate, today } from '../../core/format'
import PageSwitch from '../../core/records/PageSwitch.vue'
import type { Rec } from '../../core/records/types'
import { can } from '../../core/session'
import FileButton from '../../core/ui/FileButton.vue'
import PageHeader from '../../core/ui/PageHeader.vue'
import FolderDialog from './FolderDialog.vue'
import MakeDialog from './MakeDialog.vue'
import { api, foldersQuery, iconFor, pathTo, STATES, treeOf, useRefresh, type Hit } from './documents'

const SIZE = 50
const route = useRoute()
const router = useRouter()
const refresh = useRefresh()
const folders = useQuery(foldersQuery)
const all = computed(() => folders.data.value ?? [])
const tree = computed(() => treeOf(all.value))
const id = computed(() => (typeof route.query.folder === 'string' ? route.query.folder : ''))
const here = computed(() => all.value.find((f) => f.id === id.value) ?? null)
const path = computed(() => pathTo(all.value, id.value))
const inside = computed(() => all.value.filter((f) => f.parentId === (here.value?.id ?? null)))
const go = (folder: string) => router.push({ query: folder ? { folder } : {} })

const page = ref(0)
const documents = useQuery({
  queryKey: computed(() => ['documents', 'in', id.value, page.value]),
  queryFn: () => post<{ rows: Rec[]; total: number }>('/api/records/documents.document/find', { filters: [{ field: 'folderId', operator: 'is', value: id.value }], sort: 'name', page: page.value, size: SIZE }),
  enabled: computed(() => !!here.value),
})
const loose = useQuery({ queryKey: ['documents', 'loose'], queryFn: () => get<Hit[]>(`${api}/loose`) })

// Search, by name, tag and the text inside files
const typed = ref('')
const text = ref('')
const tag = ref('')
const onlyHere = ref(false)
let timer = 0
watch(typed, (value) => { clearTimeout(timer); timer = window.setTimeout(() => { text.value = value.trim() }, 300) })
watch(id, () => { page.value = 0; onlyHere.value = false; typed.value = ''; text.value = ''; tag.value = '' })
const searching = computed(() => text.value.length > 1 || !!tag.value)
const tags = useQuery({ queryKey: ['documents', 'tags'], queryFn: () => get<{ name: string; count: number }[]>(`${api}/tags`) })
const hits = useQuery({
  queryKey: computed(() => ['documents', 'search', text.value, tag.value, onlyHere.value && id.value]),
  queryFn: () => post<Hit[]>(`${api}/search`, { text: text.value, tag: tag.value || null, folder: onlyHere.value ? id.value : null }),
  enabled: searching, retry: false, staleTime: 0,
  // The text of a file that was just added is read in the background.
  refetchInterval: (query) => (query.state.data?.length === 0 ? 4000 : false),
})

// Upload, one file after another, so a slow connection is not split between many
interface Upload { key: number; name: string; state: 'waiting' | 'busy' | 'done' | 'failed'; note?: string; file: File; folder: string }
const mayAdd = computed(() => !!here.value && here.value.level > 1 && can('documents.document.create'))
const mayMakeFolder = computed(() => can('documents.folder.create') && (!here.value || here.value.level > 1))
const uploads = ref<Upload[]>([])
const sameName = ref(true)
const over = ref(0)
let counter = 0
let running = false
const left = computed(() => uploads.value.filter((u) => u.state === 'waiting' || u.state === 'busy').length)
const failed = computed(() => uploads.value.filter((u) => u.state === 'failed').length)
async function run() {
  if (running) return
  running = true
  for (let next; (next = uploads.value.find((u) => u.state === 'waiting')); ) {
    next.state = 'busy'
    try {
      if (next.file.size > 25 * 1024 * 1024) throw new Error('This file is larger than 25 MB.')
      const body = new FormData()
      body.append('file', next.file)
      body.append('sameName', String(sameName.value))
      const added = await post<{ version: number }>(`${api}/folders/${next.folder}/files`, body)
      next.state = 'done'
      next.note = added.version > 1 ? `Added as version ${added.version}` : 'Added'
    } catch (error) {
      next.state = 'failed'
      next.note = error instanceof Error ? error.message : 'Something went wrong.'
    }
  }
  running = false
  await refresh()
}
function add(files: Iterable<File> | null | undefined) {
  if (!files || !mayAdd.value) return
  if (!left.value) uploads.value = []
  for (const file of files) uploads.value.push({ key: ++counter, name: file.name, state: 'waiting', file, folder: id.value })
  void run()
}
function picked(event: Event) {
  const input = event.target as HTMLInputElement
  add([...(input.files ?? [])])
  input.value = ''
}
const hasFiles = (event: DragEvent) => mayAdd.value && !!event.dataTransfer?.types.includes('Files')
function enter(event: DragEvent) { if (hasFiles(event)) over.value++ }
function leave(event: DragEvent) { if (hasFiles(event)) over.value = Math.max(over.value - 1, 0) }
function drop(event: DragEvent) {
  over.value = 0
  // A dropped folder has no contents of its own here.
  const items = [...(event.dataTransfer?.items ?? [])].filter((i) => i.kind === 'file' && !i.webkitGetAsEntry()?.isDirectory)
  add(items.map((i) => i.getAsFile()).filter((f) => !!f))
}
const dialog = ref<'folder' | 'make' | null>(null)
const uploadIcon = { waiting: 'i-lucide-clock', busy: 'i-lucide-loader-circle', done: 'i-lucide-circle-check', failed: 'i-lucide-circle-alert' }
const where = { NAME: 'found by name', TAG: 'found by tag', TEXT: 'found in the text' }
</script>

<template>
  <!-- A file dropped a little beside the target must not open in the browser and close the page. -->
  <div class="relative" @dragenter.prevent="enter" @dragover.prevent @dragleave="leave" @drop.prevent="drop">
    <PageHeader :title="here?.name ?? 'Folders'">
      <UButton v-if="here" color="neutral" variant="outline" icon="i-lucide-shield-check" :to="`/r/documents.folder/${here.id}`">Details and access</UButton>
      <UButton v-if="mayAdd" color="neutral" variant="outline" icon="i-lucide-file-pen-line" @click="dialog = 'make'">From template</UButton>
      <UButton v-if="mayMakeFolder" :color="here ? 'neutral' : 'primary'" :variant="here ? 'outline' : 'solid'" icon="i-lucide-folder-plus" @click="dialog = 'folder'">New folder</UButton>
      <FileButton v-if="mayAdd" label="Upload files" multiple main @change="picked" />
    </PageHeader>

    <div class="bar mb-4"><div>
      <label class="flex min-h-10 min-w-0 flex-1 basis-full items-center gap-2.5 px-3.5 text-quiet max-sm:border-b sm:basis-auto">
        <UIcon name="i-lucide-search" class="size-4 shrink-0" /><input v-model="typed" type="search" maxlength="200" class="w-full min-w-0 bg-transparent text-sm text-ink outline-none placeholder:text-dimmed" placeholder="Search names, tags and text inside files" aria-label="Search documents" />
      </label>
      <label v-if="here" class="flex min-h-10 items-center gap-2 px-3 text-sm whitespace-nowrap sm:border-l"><input v-model="onlyHere" type="checkbox" />In this folder</label>
      <select v-if="tags.data.value?.length" v-model="tag" class="input max-w-44" aria-label="Tag"><option value="">All tags</option><option v-for="t in tags.data.value" :key="t.name" :value="t.name">{{ t.name }}</option></select>
    </div></div>

    <section v-if="uploads.length" class="panel mb-4 text-sm" aria-label="Uploads">
      <div class="flex items-center justify-between gap-3 border-b border-line px-4 py-2"><p role="status" class="font-medium">{{ left ? `Uploading, ${left} left` : failed ? `${failed} of ${uploads.length} could not be added` : `${uploads.length === 1 ? '1 file' : `${uploads.length} files`} added` }}</p><UButton v-if="!left" color="neutral" variant="ghost" icon="i-lucide-x" aria-label="Close the list of uploads" @click="uploads = []" /></div>
      <ul class="max-h-48 divide-y divide-line overflow-y-auto"><li v-for="u in uploads" :key="u.key" class="flex items-center gap-2.5 px-4 py-2"><UIcon :name="uploadIcon[u.state]" class="size-4 shrink-0" :class="{ 'animate-spin': u.state === 'busy', 'text-success': u.state === 'done', 'text-bad': u.state === 'failed', 'text-quiet': u.state === 'waiting' }" /><span class="min-w-0 flex-1 truncate">{{ u.name }}</span><span class="max-w-[55%] text-right" :class="u.state === 'failed' ? 'text-bad' : 'text-quiet'">{{ u.note }}</span></li></ul>
    </section>

    <template v-if="searching">
      <p v-if="hits.error.value" role="alert" class="panel p-5 text-bad">{{ hits.error.value.message }}</p>
      <div v-else class="panel overflow-hidden">
        <div v-if="!hits.data.value" class="space-y-4 p-4" aria-label="Loading"><USkeleton v-for="i in 4" :key="i" class="h-8" /></div>
        <UEmpty v-else-if="!hits.data.value.length" variant="naked" icon="i-lucide-search-x" class="py-14" title="Nothing found" description="Try other words. The text of a new file can be searched after a moment." />
        <ul v-else class="divide-y divide-line text-sm" aria-label="Found documents">
          <li v-for="h in hits.data.value" :key="h.id" class="flex gap-3 px-4 py-3">
            <UIcon :name="iconFor(h.kind)" class="mt-0.5 size-5 shrink-0 text-quiet" />
            <div class="min-w-0 flex-1"><RouterLink :to="`/r/documents.document/${h.id}`" class="font-medium break-words hover:underline">{{ h.name }}</RouterLink><p v-if="h.snippet" class="break-words">{{ h.snippet }}</p><p class="text-quiet">{{ h.folder ?? 'Shared with you' }}<template v-if="h.where && text">, {{ where[h.where] }}</template></p></div>
          </li>
        </ul>
        <p v-if="hits.data.value?.length === 50" class="border-t border-line px-4 py-2.5 text-sm text-quiet">These are the first 50. Type more to find fewer.</p>
      </div>
    </template>

    <template v-else>
      <p v-if="folders.error.value" role="alert" class="panel p-5 text-bad">{{ folders.error.value.message }}</p>
      <div v-else-if="!folders.data.value" class="space-y-4" aria-label="Loading"><USkeleton v-for="i in 5" :key="i" class="h-10 rounded-lg" /></div>
      <div v-else-if="id && !here" role="alert" class="panel p-5 text-sm">This folder was not found, or you do not have access to it. <RouterLink :to="{ query: {} }" class="link">Show all folders</RouterLink></div>
      <div v-else class="grid grid-cols-1 items-start gap-6" :class="!!tree.length && 'lg:grid-cols-[15rem_minmax(0,1fr)]'">
        <nav v-if="tree.length" class="panel max-h-[70dvh] overflow-y-auto p-2 text-sm max-lg:hidden" aria-label="All folders">
          <RouterLink :to="{ query: {} }" class="flex items-center gap-2 rounded-md px-2 py-1.5 hover:bg-raised" :class="!here && 'bg-raised font-medium'" :aria-current="here ? undefined : 'page'"><UIcon name="i-lucide-house" class="size-4 shrink-0 text-quiet" />All folders</RouterLink>
          <RouterLink v-for="t in tree" :key="t.folder.id" :to="{ query: { folder: t.folder.id } }" class="flex items-center gap-2 rounded-md py-1.5 pr-2 hover:bg-raised" :class="t.folder.id === id && 'bg-raised font-medium'" :style="{ paddingLeft: `${0.5 + Math.min(t.depth, 8) * 0.9}rem` }" :aria-current="t.folder.id === id ? 'page' : undefined"><UIcon :name="t.folder.id === id ? 'i-lucide-folder-open' : 'i-lucide-folder'" class="size-4 shrink-0 text-quiet" /><span class="truncate" :title="t.folder.name">{{ t.folder.name }}</span></RouterLink>
        </nav>

        <div class="min-w-0">
          <nav v-if="here" class="mb-3 flex flex-wrap items-center gap-1 text-sm" aria-label="Where you are">
            <RouterLink :to="{ query: {} }" class="link">All folders</RouterLink>
            <template v-for="f in path" :key="f.id"><UIcon name="i-lucide-chevron-right" class="size-4 text-quiet" /><span v-if="f.id === id" class="min-w-0 truncate" aria-current="page">{{ f.name }}</span><RouterLink v-else :to="{ query: { folder: f.id } }" class="link min-w-0 truncate">{{ f.name }}</RouterLink></template>
          </nav>

          <ul v-if="inside.length" class="mb-4 grid grid-cols-1 gap-3 sm:grid-cols-2 xl:grid-cols-3" aria-label="Folders">
            <li v-for="f in inside" :key="f.id"><RouterLink :to="{ query: { folder: f.id } }" class="panel flex items-center gap-3 px-4 py-3 text-sm font-medium transition-shadow hover:shadow-md"><UIcon name="i-lucide-folder" class="size-5 shrink-0 text-brand" /><span class="min-w-0 flex-1 truncate">{{ f.name }}</span><UIcon v-if="f.ownRulesOnly" name="i-lucide-lock" class="size-4 shrink-0 text-quiet" aria-label="Has its own access rules" /></RouterLink></li>
          </ul>
          <UEmpty v-else-if="!here && !loose.data.value?.length" class="panel py-14" variant="naked" icon="i-lucide-folder-open" title="No folders yet" description="Make a folder, decide who can use it, then drop files into it.">
            <template v-if="mayMakeFolder" #actions><UButton icon="i-lucide-folder-plus" @click="dialog = 'folder'">Make the first folder</UButton></template>
          </UEmpty>

          <section v-if="!here && loose.data.value?.length" aria-label="Shared with you">
            <h2 class="mt-6 mb-2 text-sm font-semibold">Shared with you</h2>
            <ul class="panel divide-y divide-line text-sm"><li v-for="d in loose.data.value" :key="d.id"><RouterLink :to="`/r/documents.document/${d.id}`" class="flex items-center gap-3 px-4 py-3 font-medium hover:bg-raised/60"><UIcon :name="iconFor(d.kind)" class="size-5 shrink-0 text-quiet" /><span class="min-w-0 truncate">{{ d.name }}</span></RouterLink></li></ul>
          </section>

          <template v-if="here">
            <p v-if="documents.error.value" role="alert" class="panel p-5 text-bad">{{ documents.error.value.message }}</p>
            <div v-else class="panel overflow-hidden">
              <div v-if="!documents.data.value" class="space-y-4 p-4" aria-label="Loading"><USkeleton v-for="i in 5" :key="i" class="h-6" /></div>
              <UEmpty v-else-if="!documents.data.value.rows.length" variant="naked" icon="i-lucide-file-up" class="py-14" title="No documents in this folder" :description="mayAdd ? 'Drop files here, or choose them with Upload files.' : undefined" />
              <ul v-else class="divide-y divide-line text-sm" aria-label="Documents">
                <li v-for="d in documents.data.value.rows" :key="d.id" class="relative flex items-center gap-3 px-4 py-3 transition-colors hover:bg-raised/60">
                  <UIcon :name="iconFor(d.values.kind)" class="size-5 shrink-0 text-quiet" />
                  <div class="min-w-0 flex-1">
                    <RouterLink :to="`/r/documents.document/${d.id}`" class="block truncate font-medium after:absolute after:inset-0 hover:underline">{{ d.values.name }}</RouterLink>
                    <p class="truncate text-quiet">{{ [d.labels.typeId, ...((d.values.tags as string[] | null) ?? [])].filter(Boolean).join(', ') || String(d.values.fileName) }}</p>
                  </div>
                  <span v-if="d.values.expiresOn" class="shrink-0 text-right max-sm:hidden" :class="String(d.values.expiresOn) < today() ? 'text-bad' : 'text-quiet'">{{ String(d.values.expiresOn) < today() ? 'Expired' : 'Expires' }} {{ formatDate(String(d.values.expiresOn)) }}</span>
                  <UBadge v-if="d.values.state !== 'DRAFT'" :color="STATES[String(d.values.state)]?.color" variant="subtle" class="shrink-0 rounded-full">{{ STATES[String(d.values.state)]?.title }}</UBadge>
                  <span class="w-8 shrink-0 text-right text-quiet tabular-nums" :title="`Version ${d.values.versionNumber}`">v{{ d.values.versionNumber }}</span>
                </li>
              </ul>
            </div>
            <PageSwitch v-if="documents.data.value?.total" v-model="page" :total="documents.data.value.total" :size="SIZE" />
            <label v-if="mayAdd" class="mt-4 flex items-start gap-2.5 text-sm text-quiet"><input v-model="sameName" type="checkbox" class="mt-0.5" />Add a file as a new version when this folder already has one with the same name</label>
          </template>
        </div>
      </div>
    </template>

    <div v-if="over" class="pointer-events-none absolute -inset-2 z-10 grid place-items-center rounded-2xl border-2 border-dashed border-brand bg-page/85"><p class="flex items-center gap-2 font-medium"><UIcon name="i-lucide-file-up" class="size-6 text-brand" />Drop files to add them to {{ here?.name }}</p></div>
    <FolderDialog v-if="dialog === 'folder'" :parent="here" @close="dialog = null" @made="go" />
    <MakeDialog v-if="dialog === 'make'" :folder="id" @close="dialog = null" />
  </div>
</template>
