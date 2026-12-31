<script lang="ts">
import type { ListState } from './types'
// Kept while the app is open, so going back to a list shows it as it was.
const remembered = new Map<string, { state: ListState; page: number }>()
</script>

<script setup lang="ts">
import { keepPreviousData, useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { download, get, post, remove } from '../api'
import { formatNumber } from '../format'
import { can, company } from '../session'
import { iconOf } from '../menu'
import ModalDialog from '../ui/ModalDialog.vue'
import PageHeader from '../ui/PageHeader.vue'
import TextField from '../ui/TextField.vue'
import { attempt, toast } from '../ui/toast'
import { filtersFrom } from './address'
import BoardView from './BoardView.vue'
import BulkEdit from './BulkEdit.vue'
import CalendarView from './CalendarView.vue'
import CellValue from './CellValue.vue'
import { useThumbs } from './thumbs'
import { hasPictures } from '../modules'
import FilterDialog from './FilterDialog.vue'
import SendListOut from './SendListOut.vue'
import GroupedRows from './GroupedRows.vue'
import PageSwitch from './PageSwitch.vue'
import { headingOf, isNumber, linkedFields, operators, show, type Rec, type RecordType } from './types'

const props = defineProps<{ type: RecordType }>()
const router = useRouter()
const client = useQueryClient()
const SIZE = 50
const key = `${company.value?.name} ${props.type.key}`

const fresh = (): ListState => ({ search: '', filters: [], sort: props.type.sort, archived: false, columns: props.type.fields.filter((f) => f.inList && f.kind !== 'LINES').slice(0, 8).map((f) => f.name), view: 'list', by: undefined })
const route = useRoute()
const asked = filtersFrom(route.query.filters)
const saved = asked ? undefined : remembered.get(key)
const state = reactive<ListState>(asked ? { ...fresh(), filters: asked } : structuredClone(saved?.state ?? fresh()))
const page = ref(saved?.page ?? 0)
// Coming from a report to a list that is already open.
watch(() => route.query.filters, (text) => { const next = filtersFrom(text); if (next && route.path === `/r/${props.type.key}`) Object.assign(state, fresh(), { filters: next }) })
const typed = ref(state.search)
const picked = ref(new Set<string>())
const dialog = ref<'filter' | 'columns' | 'view' | 'edit' | null>(null)
const viewName = ref('')
const viewShared = ref(false)

let timer = 0
watch(typed, () => {
  clearTimeout(timer)
  timer = window.setTimeout(() => (state.search = typed.value.trim()), 250)
})
watch(() => JSON.stringify([state.search, state.filters, state.sort, state.archived]), () => { page.value = 0; picked.value = new Set() })
watch([state, page], () => remembered.set(key, { state: JSON.parse(JSON.stringify(state)), page: page.value }), { deep: true })

const query = computed(() => ({ search: state.search, filters: state.filters, sort: state.sort, archived: state.archived }))
const { data, error, isFetching } = useQuery({
  queryKey: computed(() => ['list', props.type.key, query.value, page.value]),
  queryFn: () => post<{ rows: Rec[]; total: number }>(`/api/records/${props.type.key}/find`, { ...query.value, page: page.value, size: SIZE }),
  placeholderData: keepPreviousData,
})
interface View { id: string; name: string; shared: boolean; mine: boolean; settings: ListState }
const views = useQuery({ queryKey: ['views', props.type.key], queryFn: () => get<View[]>(`/api/views/${props.type.key}`) })

const columns = computed(() => state.columns.flatMap((name) => props.type.fields.find((f) => f.name === name) ?? []))
/** The other ways to look at this list, from the kinds of fields it has. */
const looks = computed(() => props.type.fields.flatMap((f) => [
  ...(['CHOICE', 'LINK', 'YES_NO'].includes(f.kind) ? [{ key: `group ${f.name}`, title: `Grouped by ${headingOf(f).toLowerCase()}` }] : []),
  ...(f.kind === 'CHOICE' ? [{ key: `board ${f.name}`, title: `Board by ${headingOf(f).toLowerCase()}` }] : []),
  ...(f.kind === 'DATE' ? [{ key: `calendar ${f.name}`, title: `Calendar by ${headingOf(f).toLowerCase()}` }] : []),
]))
const look = computed({
  get: () => (state.by && looks.value.some((l) => l.key === `${state.view} ${state.by}`) ? `${state.view} ${state.by}` : 'list'),
  set: (key: string) => {
    const [view, by] = key.split(' ') as [ListState['view'], string?]
    Object.assign(state, { view, by })
    picked.value = new Set()
  },
})
const byField = computed(() => props.type.fields.find((f) => f.name === state.by)!)
const searchable = computed(() => props.type.fields.some((f) => f.search))
const allPicked = computed(() => !!data.value?.rows.length && data.value.rows.every((r) => picked.value.has(r.id)))
const sortedBy = (name: string) => (state.sort === name ? 'ascending' : state.sort === `-${name}` ? 'descending' : 'none')
const sort = (name: string) => (state.sort = state.sort === name ? `-${name}` : name)
/** A filter that came from a report, on a field of a linked record. */
const linked = (f: ListState['filters'][number]) => {
  const [path, name] = f.field.split('>')
  const own = props.type.fields.flatMap((x) => (x.kind === 'LINES' ? x.lines.map((l) => ({ ...l, name: `${x.name}.${l.name}` })) : [x])).find((x) => x.name === path)
  const field = own && name ? linkedFields(client.getQueryData<RecordType[]>(['types']) ?? [], own).find((x) => x.name === f.field) : undefined
  return field && `${field.title} ${operators(field).find((o) => o.value === f.operator)?.title ?? f.operator}${['empty', 'filled'].includes(f.operator) ? '' : ` ${show(field, f.value)}`}`
}
const describe = (f: ListState['filters'][number]) => {
  const [lines, inner] = f.field.startsWith('custom.') ? [f.field] : f.field.split('.')
  const outer = props.type.fields.find((x) => x.name === lines)
  const field = inner ? outer?.lines.find((x) => x.name === inner) : outer
  if (!field) return linked(f) ?? f.field
  const operator = operators(field).find((o) => o.value === f.operator)?.title ?? f.operator
  const label = (f as { label?: string }).label ?? (field.kind === 'LINK' && f.value ? data.value?.rows[0]?.labels[f.field] ?? '…' : undefined)
  return `${field.title} ${operator}${['empty', 'filled'].includes(f.operator) ? '' : ` ${show(field, f.value, label)}`}`
}
function pick(id: string) {
  const next = new Set(picked.value)
  if (!next.delete(id)) next.add(id)
  picked.value = next
}
const pickAll = () => (picked.value = allPicked.value ? new Set() : new Set(data.value?.rows.map((r) => r.id)))
function openView(id: string) {
  const view = views.data.value?.find((v) => v.id === id)
  Object.assign(state, fresh(), view ? structuredClone(JSON.parse(JSON.stringify(view.settings))) : {})
  typed.value = state.search
}
async function saveView() {
  if (await attempt(() => post(`/api/views/${props.type.key}`, { name: viewName.value, shared: viewShared.value, settings: state }), 'View saved')) {
    dialog.value = null
    viewName.value = ''
    await client.invalidateQueries({ queryKey: ['views', props.type.key] })
  }
}
const dropView = (id: string) => attempt(async () => {
  await remove(`/api/views/${props.type.key}/${id}`)
  await client.invalidateQueries({ queryKey: ['views', props.type.key] })
}, 'View removed')
async function archive() {
  const ids = [...picked.value]
  if (await attempt(() => post(`/api/records/${props.type.key}/bulk`, { ids, archived: !state.archived }), `${ids.length} ${state.archived ? 'restored' : 'archived'}`)) {
    picked.value = new Set()
    await client.invalidateQueries({ queryKey: ['list', props.type.key] })
  }
}
const sendingOut = ref(false)
const exporting = ref(false)
async function save(excel: boolean) {
  exporting.value = true
  await attempt(() => download('POST', `/api/records/${props.type.key}/export`, { fields: columns.value.map((c) => c.name), query: query.value, excel }, `${props.type.pluralTitle}.${excel ? 'xlsx' : 'csv'}`))
  exporting.value = false
}
const more = computed(() => [
  props.type.canCreate ? [{ label: 'Import a file', icon: 'i-lucide-upload', to: `/import/${props.type.key}` }] : [],
  props.type.canExport ? [{ label: 'Export to Excel', icon: 'i-lucide-file-spreadsheet', onSelect: () => save(true) }, { label: 'Export to CSV', icon: 'i-lucide-file-down', onSelect: () => save(false) }, ...(can('platform.connections.manage') ? [{ label: 'Send to another system', icon: 'i-lucide-share', onSelect: () => { sendingOut.value = true } }] : [])] : [],
  [{ label: state.archived ? 'Show active' : 'Show archived', icon: 'i-lucide-archive', onSelect: () => { state.archived = !state.archived } }],
])
const isBlank = (v: unknown) => v === null || v === undefined || v === '' || v === false || (Array.isArray(v) && !v.length)
const pictured = computed(() => hasPictures(props.type.key))
const thumb = useThumbs(computed(() => props.type.key), computed(() => data.value?.rows.map((r) => r.id) ?? []), pictured)
</script>

<template>
  <SendListOut v-if="sendingOut" :type="type" :fields="columns.map((c) => c.name)" :query="query" @close="sendingOut = false" />
  <PageHeader :title="state.archived ? `Archived ${type.pluralTitle.toLowerCase()}` : type.pluralTitle">
    <template #beside><UBadge v-if="data" color="neutral" variant="outline" class="rounded-full bg-panel tabular-nums">{{ formatNumber(data.total) }}</UBadge></template>
    <UDropdownMenu :items="more" :content="{ align: 'end' }"><UButton color="neutral" variant="outline" icon="i-lucide-ellipsis" aria-label="More" :loading="exporting" /></UDropdownMenu>
    <UButton v-if="type.canCreate" icon="i-lucide-plus" :to="`/r/${type.key}/new`">Add {{ type.title.toLowerCase() }}</UButton>
  </PageHeader>

  <div class="bar mb-4"><div>
    <label v-if="searchable" class="flex min-h-10 min-w-0 flex-1 basis-full items-center gap-2.5 px-3.5 text-quiet max-sm:border-b sm:basis-auto">
      <UIcon name="i-lucide-search" class="size-4 shrink-0" /><input v-model="typed" type="search" class="w-full min-w-0 bg-transparent text-sm text-ink outline-none placeholder:text-dimmed" :placeholder="`Search ${type.pluralTitle.toLowerCase()}`" :aria-label="`Search ${type.pluralTitle.toLowerCase()}`" />
    </label>
    <span v-else class="flex-1" />
    <button type="button" class="flex min-h-10 items-center gap-1.5 px-3 text-sm whitespace-nowrap hover:bg-raised sm:border-l" @click="dialog = 'filter'"><UIcon name="i-lucide-list-filter" class="size-4" /><span class="max-sm:sr-only">Add filter</span></button>
    <select v-if="looks.length" v-model="look" class="input max-w-48" aria-label="Show as"><option value="list">List</option><option v-for="l in looks" :key="l.key" :value="l.key">{{ l.title }}</option></select>
    <select class="input max-w-44" aria-label="Saved views" value="" @change="openView(($event.target as HTMLSelectElement).value); ($event.target as HTMLSelectElement).value = ''">
      <option value="" disabled>Saved views</option>
      <option value="start">Standard view</option>
      <option v-for="v in views.data.value" :key="v.id" :value="v.id">{{ v.name }}{{ v.shared ? ' (shared)' : '' }}</option>
    </select>
    <UTooltip text="Choose columns"><button type="button" class="grid min-h-10 w-10 place-items-center border-l hover:bg-raised" aria-label="Columns" @click="dialog = 'columns'"><UIcon name="i-lucide-columns-3" class="size-4" /></button></UTooltip>
    <UTooltip text="Save this view"><button type="button" class="grid min-h-10 w-10 place-items-center border-l hover:bg-raised" aria-label="Save view" @click="dialog = 'view'"><UIcon name="i-lucide-bookmark-plus" class="size-4" /></button></UTooltip>
  </div></div>
  <ul v-if="state.filters.length" class="mb-3 flex flex-wrap gap-2 text-sm">
    <li v-for="(f, i) in state.filters" :key="i" class="flex items-center gap-1 rounded-full border border-line bg-panel py-0.5 pr-1 pl-3">
      {{ describe(f) }}<UButton size="xs" color="neutral" variant="ghost" icon="i-lucide-x" class="rounded-full" :aria-label="`Remove filter: ${describe(f)}`" @click="state.filters.splice(i, 1)" />
    </li>
  </ul>

  <div v-if="picked.size" class="mb-3 flex flex-wrap items-center gap-2 rounded-xl border border-brand/30 bg-brand/8 px-4 py-2 text-sm">
    <span class="mr-2 font-medium">{{ picked.size }} chosen</span>
    <UButton color="neutral" variant="outline" icon="i-lucide-pencil" v-if="type.canEdit && !state.archived" @click="dialog = 'edit'">Change a field</UButton>
    <UButton color="neutral" variant="outline" v-if="type.canArchive" @click="archive">{{ state.archived ? 'Restore' : 'Archive' }}</UButton>
    <UButton color="neutral" variant="ghost"   @click="picked = new Set()">Clear</UButton>
  </div>

  <GroupedRows v-if="look.startsWith('group')" :key="look" :type :field="byField" :columns :query />
  <BoardView v-else-if="look.startsWith('board')" :key="look" :type :field="byField" :columns :query />
  <CalendarView v-else-if="look.startsWith('calendar')" :key="look" :type :field="byField" :query />
  <p v-else-if="error" role="alert" class="panel p-5 text-bad">{{ error.message }}</p>
  <div v-else class="panel overflow-hidden" :aria-busy="isFetching"><div class="overflow-x-auto">
    <table class="table stack" role="table">
      <thead role="rowgroup">
        <tr role="row">
          <th class="w-10" role="columnheader"><input type="checkbox" class="size-4 accent-brand" aria-label="Choose all on this page" :checked="allPicked" @change="pickAll" /></th>
          <th v-for="c in columns" :key="c.name" scope="col" role="columnheader" :aria-sort="sortedBy(c.name)" :class="isNumber(c) && 'text-right'">
            <button type="button" class="group inline-flex items-center gap-1 font-medium hover:text-ink" @click="sort(c.name)">{{ headingOf(c) }}<UIcon :name="sortedBy(c.name) === 'descending' ? 'i-lucide-arrow-down' : 'i-lucide-arrow-up'" class="size-3.5" :class="sortedBy(c.name) === 'none' && 'opacity-0 group-hover:opacity-50'" /></button>
          </th>
        </tr>
      </thead>
      <tbody role="rowgroup">
        <tr v-for="row in data?.rows" :key="row.id" role="row" class="cursor-pointer transition-colors hover:bg-raised/60" :class="picked.has(row.id) && 'bg-brand/6'" @click="router.push(`/r/${type.key}/${row.id}`)">
          <td role="cell" @click.stop><input type="checkbox" class="size-4 accent-brand" :aria-label="`Choose ${row.values[type.nameField]}`" :checked="picked.has(row.id)" @change="pick(row.id)" /></td>
          <td v-for="(c, i) in columns" :key="c.name" role="cell" class="max-w-80 truncate" :data-label="i ? headingOf(c) : undefined" :class="[isNumber(c) && 'text-right tabular-nums', i && isBlank(row.values[c.name]) && 'max-sm:hidden']">
            <template v-if="i === 0 && pictured"><img v-if="thumb(row.id)" :src="thumb(row.id)!" alt="" loading="lazy" class="mr-3 inline-block size-9 rounded-md border border-line object-cover" /><span v-else class="mr-3 inline-grid size-9 place-items-center rounded-md border border-line bg-raised align-middle text-quiet"><UIcon name="i-lucide-image" class="size-4" /></span></template>
            <RouterLink v-if="i === 0" :to="`/r/${type.key}/${row.id}`" class="font-medium hover:underline" @click.stop>{{ show(c, row.values[c.name], row.labels[c.name]) || 'No name' }}</RouterLink>
            <CellValue v-else :field="c" :value="row.values[c.name]" :label="row.labels[c.name]" :record="row.values" />
          </td>
        </tr>
      </tbody>
    </table>
    </div>
    <div v-if="!data" class="space-y-4 p-4" aria-label="Loading"><USkeleton v-for="i in 6" :key="i" class="h-5" /></div>
    <UEmpty
      v-else-if="!data.rows.length" variant="naked" :icon="iconOf(type.key)" class="py-14"
      :title="state.search || state.filters.length ? 'Nothing matches' : state.archived ? 'Nothing is archived' : `No ${type.pluralTitle.toLowerCase()} yet`"
      :description="state.search || state.filters.length ? 'Try another search, or remove a filter.' : undefined"
    />
  </div>
  <PageSwitch v-if="look === 'list' && data?.total" v-model="page" :total="data.total" :size="SIZE" />

  <BulkEdit v-if="dialog === 'edit'" :type :ids="[...picked]" @close="dialog = null" @done="dialog = null; picked = new Set(); client.invalidateQueries({ queryKey: ['list', type.key] }); toast('Saved')" />
  <FilterDialog v-if="dialog === 'filter'" :type @close="dialog = null" @add="state.filters.push($event); dialog = null" />
  <ModalDialog v-if="dialog === 'columns'" title="Columns" @close="dialog = null">
    <label v-for="f in type.fields.filter((x) => x.kind !== 'LINES')" :key="f.name" class="flex items-center gap-3 py-1.5 text-sm">
      <input v-model="state.columns" type="checkbox" class="size-4 accent-brand" :value="f.name" :disabled="state.columns.length === 1 && state.columns[0] === f.name" />{{ f.title }}
    </label>
  </ModalDialog>
  <ModalDialog v-if="dialog === 'view'" title="Save this view" @close="dialog = null">
    <form class="space-y-4" @submit.prevent="saveView">
      <TextField v-model="viewName" label="Name" required maxlength="80" help="Saves the search, filters, sorting and columns." />
      <label class="flex items-center gap-3 text-sm"><input v-model="viewShared" type="checkbox" class="size-4 accent-brand" />Share with everyone who can see this list</label>
      <UButton type="submit">Save view</UButton>
    </form>
    <ul v-if="views.data.value?.some((v) => v.mine)" class="mt-5 divide-y divide-line border-t border-line text-sm">
      <li v-for="v in views.data.value.filter((x) => x.mine)" :key="v.id" class="flex items-center justify-between py-1">{{ v.name }}<UButton color="error" variant="ghost"   @click="dropView(v.id)">Remove</UButton></li>
    </ul>
  </ModalDialog>
</template>
