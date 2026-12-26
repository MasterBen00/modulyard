<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { get, post, put } from '../../core/api'
import { formatDate, today } from '../../core/format'
import type { Rec } from '../../core/records/types'
import { can, me } from '../../core/session'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import PageHeader from '../../core/ui/PageHeader.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { attempt, toast } from '../../core/ui/toast'
import PageText from './PageText'

interface Leaf { id: string; parentId: string | null; name: string; old: boolean }
interface Row extends Leaf { depth: number; children: number }
const route = useRoute(), router = useRouter(), client = useQueryClient()
const id = computed(() => (route.params.id as string | undefined) || '')
const tree = useQuery({ queryKey: ['wiki', 'tree'], queryFn: () => get<Leaf[]>('/api/documents/wiki') })
const page = useQuery({ queryKey: computed(() => ['wiki', 'page', id.value]), enabled: computed(() => !!id.value), queryFn: () => get<{ record: Rec; actions: { key: string; title: string }[] }>(`/api/records/documents.page/${id.value}`) })
const record = computed(() => (id.value ? page.data.value?.record : undefined))

// Every page is shown below its parent. One whose parent cannot be seen stands at the top.
const known = computed(() => new Map(tree.data.value?.map((p) => [p.id, p])))
const above = computed(() => {
  const found: Leaf[] = []
  for (let p = known.value.get(id.value); p && !found.includes(p); p = known.value.get(p.parentId ?? '')) found.unshift(p)
  return found
})
const open = ref(new Set<string>())
watch(above, (path) => { for (const p of path) open.value.add(p.id) }, { immediate: true })
const search = ref('')
const rows = computed<Row[]>(() => {
  const all = tree.data.value ?? []
  const below = Map.groupBy(all, (p) => (p.parentId && known.value.has(p.parentId) ? p.parentId : ''))
  const words = search.value.trim().toLowerCase()
  if (words) return all.filter((p) => p.name.toLowerCase().includes(words)).map((p) => ({ ...p, depth: 0, children: 0 }))
  const found: Row[] = []
  const walk = (parent: string, depth: number) => { for (const p of below.get(parent) ?? []) { const children = below.get(p.id)?.length ?? 0; found.push({ ...p, depth, children }); if (children && open.value.has(p.id)) walk(p.id, depth + 1) } }
  walk('', 0)
  return found
})
const toggle = (p: Row) => { if (!open.value.delete(p.id)) open.value.add(p.id) }

// People who may change only their own pages do not get a form that cannot be saved.
const mayEdit = computed(() => can('documents.page.edit') && !record.value?.archived && (me.value!.owner || me.value!.permissions['documents.page.edit'] !== 'OWN' || record.value?.values.ownerId === me.value!.userId))
const editing = ref(false)
const draft = ref({ name: '', text: '', parentId: '', checkMonths: '' })
const form = useForm()
watch(id, () => { editing.value = false })
function edit() {
  const v = record.value!.values
  draft.value = { name: String(v.name), text: String(v.text ?? ''), parentId: String(v.parentId ?? ''), checkMonths: String(v.checkMonths ?? '') }
  form.problem.value = ''
  editing.value = true
}
const inside = (p: Leaf) => { for (let x: Leaf | undefined = p, n = 0; x && n < 50; x = known.value.get(x.parentId ?? ''), n++) if (x.id === id.value) return true; return false }
async function save() {
  const d = draft.value
  if (!(await form.submit(() => put(`/api/records/documents.page/${id.value}`, { version: record.value!.version, values: { name: d.name, text: d.text, parentId: d.parentId || null, checkMonths: d.checkMonths ? Number(d.checkMonths) : null } })))) return
  editing.value = false
  toast('Saved')
  await client.invalidateQueries({ queryKey: ['wiki'] })
}
const adding = ref<{ parentId: string | null } | null>(null)
const title = ref('')
async function add() {
  let made = ''
  if (!(await form.submit(async () => { made = (await post<{ id: string }>('/api/documents/wiki', { name: title.value, parentId: adding.value!.parentId })).id }))) return
  adding.value = null
  title.value = ''
  await client.invalidateQueries({ queryKey: ['wiki', 'tree'] })
  await router.push(`/documents/wiki/${made}`)
}
async function checked() {
  await attempt(() => post(`/api/records/documents.page/${id.value}/actions/checked`), 'Checked')
  await client.invalidateQueries({ queryKey: ['wiki'] })
}
const start = (parentId: string | null) => { title.value = ''; form.problem.value = ''; adding.value = { parentId } }
</script>

<template>
  <PageHeader title="Wiki"><UButton v-if="can('documents.page.create')" icon="i-lucide-plus" @click="start(null)">New page</UButton></PageHeader>
  <p v-if="tree.error.value" role="alert" class="text-bad">{{ tree.error.value.message }}</p>
  <div v-else class="grid items-start gap-6 lg:grid-cols-[18rem_minmax(0,1fr)]">
    <nav class="panel p-3 text-sm" :class="id && 'hidden lg:block'" aria-label="Pages">
      <input v-model="search" type="search" class="input mb-2" placeholder="Find a page" aria-label="Find a page" />
      <USkeleton v-if="!tree.data.value" class="h-40" aria-label="Loading" />
      <p v-else-if="!rows.length" class="p-3 text-quiet">{{ search ? 'No page has this in its title.' : 'No pages yet. Start with how you open the shop, or how you answer the phone.' }}</p>
      <ul v-else class="max-h-[70vh] overflow-y-auto">
        <li v-for="p in rows" :key="p.id" class="flex items-center" :style="{ paddingLeft: `${Math.min(p.depth, 6) * 0.9}rem` }">
          <button v-if="p.children" type="button" class="grid size-8 shrink-0 place-items-center text-quiet" :aria-label="`Pages below ${p.name}`" :aria-expanded="open.has(p.id)" @click="toggle(p)"><UIcon :name="open.has(p.id) ? 'i-lucide-chevron-down' : 'i-lucide-chevron-right'" class="size-4" /></button><span v-else class="size-8 shrink-0" />
          <RouterLink :to="`/documents/wiki/${p.id}`" class="min-w-0 flex-1 truncate rounded-lg px-2 py-1.5 hover:bg-raised" :class="p.id === id && 'bg-raised font-medium text-brand'">{{ p.name }}</RouterLink><UIcon v-if="p.old" name="i-lucide-clock-alert" class="mr-2 size-4 shrink-0 text-warning" aria-label="Needs a new look" />
        </li>
      </ul>
    </nav>

    <div class="min-w-0">
      <RouterLink v-if="id" to="/documents/wiki" class="link mb-3 inline-block text-sm lg:hidden">All pages</RouterLink>
      <div v-if="!id" class="panel hidden p-8 text-center text-quiet lg:block"><UIcon name="i-lucide-book-open-text" class="size-8" /><p class="mt-2">Choose a page.</p></div>
      <p v-else-if="page.error.value" role="alert" class="panel p-6">{{ page.error.value.message }}</p>
      <USkeleton v-else-if="!record" class="h-80 rounded-xl" aria-label="Loading" />
      <form v-else-if="editing" class="panel space-y-4 p-5 sm:p-6" novalidate @submit.prevent="save">
        <TextField v-model="draft.name" label="Title" required maxlength="200" :error="form.fields.value.name" />
        <FormField v-slot="x" label="Text" help="# for a heading, - for a list, *bold*, _italic_. Addresses become links." :error="form.fields.value.text"><textarea :id="x.id" v-model="draft.text" class="input min-h-96 font-mono text-[13px] leading-relaxed" :aria-describedby="x.describedby" /></FormField>
        <div class="grid gap-4 sm:grid-cols-2">
          <FormField v-slot="x" label="Below page" :error="form.fields.value.parentId"><select :id="x.id" v-model="draft.parentId" class="input"><option value="">At the top</option><option v-for="p in tree.data.value?.filter((p) => !inside(p))" :key="p.id" :value="p.id">{{ p.name }}</option></select></FormField>
          <FormField v-slot="x" label="Check it again after" :error="form.fields.value.checkMonths"><select :id="x.id" v-model="draft.checkMonths" class="input"><option value="">Never</option><option v-for="m in [1, 3, 6, 12, 24]" :key="m" :value="String(m)">{{ m === 1 ? '1 month' : `${m} months` }}</option></select></FormField>
        </div>
        <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
        <div class="flex gap-2"><UButton type="submit" :loading="form.busy.value">Save</UButton><UButton color="neutral" variant="ghost" @click="editing = false">Cancel</UButton></div>
      </form>
      <article v-else class="panel p-5 sm:p-8" :aria-label="String(record.values.name)">
        <p v-if="above.length > 1" class="mb-2 flex flex-wrap gap-x-1.5 text-sm text-quiet"><template v-for="p in above.slice(0, -1)" :key="p.id"><RouterLink :to="`/documents/wiki/${p.id}`" class="link">{{ p.name }}</RouterLink><span>/</span></template></p>
        <div class="flex flex-wrap items-start justify-between gap-3">
          <h2 class="min-w-0 text-2xl font-semibold tracking-tight break-words">{{ record.values.name }}</h2>
          <div class="flex flex-wrap gap-2"><UButton v-if="can('documents.page.create')" color="neutral" variant="outline" icon="i-lucide-plus" @click="start(id)">Page below</UButton><UButton v-if="mayEdit" color="neutral" variant="outline" icon="i-lucide-pencil" @click="edit">Edit</UButton></div>
        </div>
        <p class="mt-1 text-sm text-quiet">{{ record.labels?.ownerId ? `Looked after by ${record.labels.ownerId}. ` : '' }}<RouterLink :to="`/r/documents.page/${id}`" class="link">History and comments</RouterLink></p>
        <div v-if="record.values.checkOn && String(record.values.checkOn) <= today()" class="mt-4 flex flex-wrap items-center justify-between gap-3 rounded-lg bg-warning/10 px-4 py-3 text-sm"><span>Nobody has checked this page since it was due on {{ formatDate(String(record.values.checkOn)) }}.</span><UButton v-if="mayEdit" color="neutral" variant="outline" @click="checked">It is still right</UButton></div>
        <div class="mt-5 max-w-prose leading-relaxed break-words"><PageText v-if="String(record.values.text ?? '').trim()" :text="String(record.values.text)" /><p v-else class="text-quiet">This page is still empty.</p></div>
      </article>
    </div>
  </div>
  <ModalDialog v-if="adding" :title="adding.parentId ? `New page below ${known.get(adding.parentId)?.name}` : 'New page'" @close="adding = null">
    <form class="space-y-4" novalidate @submit.prevent="add"><TextField v-model="title" label="Title" required maxlength="200" :error="form.fields.value.name" /><p v-if="form.problem.value && !form.fields.value.name" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p><UButton type="submit" :loading="form.busy.value">Add page</UButton></form>
  </ModalDialog>
</template>
