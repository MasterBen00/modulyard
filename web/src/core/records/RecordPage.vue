<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, onBeforeUnmount, onMounted, provide, ref, watch } from 'vue'
import { onBeforeRouteLeave, onBeforeRouteUpdate, useRoute, useRouter } from 'vue-router'
import { get, post, put } from '../api'
import { opened as remember } from '../recents'
import { me } from '../session'
import { panelsFor } from '../modules'
import FormField from '../ui/FormField.vue'
import ModalDialog from '../ui/ModalDialog.vue'
import PageHeader from '../ui/PageHeader.vue'
import { useForm } from '../ui/form'
import { attempt, toast } from '../ui/toast'
import LinesInput from './LinesInput.vue'
import MorePanel from './MorePanel.vue'
import RecordSide from './RecordSide.vue'
import SyncedFrom from './SyncedFrom.vue'
import { counts, show, startOf, titleOf, type One, type RecordType, type Values } from './types'
import { allFields, canWait, showAllFields } from './essentials'
import { rows } from './layout'
import ValueInput from './ValueInput.vue'
import { hereKey } from './here'

const props = defineProps<{ type: RecordType; id: string | null }>()
const router = useRouter()
const route = useRoute()
const client = useQueryClient()
const form = useForm()
const path = computed(() => `/api/records/${props.type.key}/${props.id}`)
const { data, error } = useQuery({ queryKey: computed(() => ['record', props.type.key, props.id]), queryFn: () => get<One>(path.value), enabled: computed(() => !!props.id), retry: false })

provide(hereKey, computed(() => ({ type: props.type.key, id: props.id })))
const values = ref<Values>({})
const labels = ref<Record<string, string>>({})
// Tracked, so that a record just saved no longer counts as changed.
const original = ref('')
const opened = ref('')
const clean = (v: Values) => JSON.stringify(v, (key, value) => (key.endsWith('Label') ? undefined : value ?? null))
function reset(one?: One) {
  const start = Object.fromEntries(props.type.fields.map((f) => [f.name, startOf(f)]))
  values.value = JSON.parse(JSON.stringify({ ...start, ...one?.record.values }))
  labels.value = { ...one?.record.labels }
  // Only what differs from an empty record is sent, so filled-in starting values count as changes.
  original.value = one ? clean(values.value) : clean(Object.fromEntries(props.type.fields.map((f) => [f.name, startOf({ ...f, start: null })])))
  if (!one && typeof route.query.with === 'string') fillFrom(route.query.with)
  opened.value = clean(values.value)
}
/** Another page can open a new record with some fields filled in; see newWith. */
function fillFrom(text: string) {
  try {
    const given = JSON.parse(text) as { values: Values; labels: Record<string, string> }
    Object.assign(values.value, given.values)
    Object.assign(labels.value, given.labels)
  } catch { /* A broken link opens an empty form. */ }
}
watch(data, (one) => reset(one), { immediate: true })

const record = computed(() => data.value?.record)
// What the person may do with this record, which can be less than with others of its kind.
const own = computed<RecordType>(() => (data.value ? { ...props.type, canEdit: props.type.canEdit && data.value.canEdit, canArchive: props.type.canArchive && data.value.canArchive } : props.type))
const editable = computed(() => (props.id ? own.value.canEdit && !!record.value && !record.value.archived && !data.value?.lockReason : props.type.canCreate))
const dirty = computed(() => editable.value && clean(values.value) !== (props.id ? original.value : opened.value))
const isEmpty = (v: unknown) => !v || (Array.isArray(v) && !v.length)
const shown = computed(() => rows(props.type.fields.filter((f) => counts(f, values.value) && !((f.readOnly || data.value?.lockReason) && isEmpty(record.value?.values[f.name])) && !['createdAt', 'updatedAt'].includes(f.name)
  // The page title already says it.
  && !(props.id && f.readOnly && f.name === props.type.nameField)), props.type.layout))
// A long, new form starts with what matters. The order a company chose itself is left alone.
const starting = computed(() => (!props.id && !props.type.layout?.length ? canWait(shown.value, (f) => !!form.fields.value[f] || !isEmpty(values.value[f])) : new Set<string>()))
const waiting = computed(() => (allFields.value ? new Set<string>() : starting.value))
const name = computed(() => (record.value ? show(props.type.fields.find((f) => f.name === props.type.nameField)!, record.value.values[props.type.nameField], record.value.labels[props.type.nameField]) : ''))
watch(() => props.id && name.value, (title) => { if (title) remember(`${me.value?.userId} ${me.value?.companyId}`, { to: `/r/${props.type.key}/${props.id}`, title, about: props.type.title }) }, { immediate: true })

const refresh = () => Promise.all([
  client.invalidateQueries({ queryKey: ['record', props.type.key, props.id] }),
  client.invalidateQueries({ queryKey: ['list'] }),
  client.invalidateQueries({ queryKey: ['side', props.type.key, props.id] }),
])
async function save() {
  // Send only what changed, so a field someone else added meanwhile is left alone.
  const before = JSON.parse(original.value) as Values
  const now = JSON.parse(clean(values.value)) as Values
  const changed = Object.fromEntries(Object.entries(now).filter(([key, value]) => JSON.stringify(value) !== JSON.stringify(before[key])))
  const worked = await form.submit(async () => {
    if (props.id) {
      await put(path.value, { version: record.value!.version, values: changed })
      await refresh()
    } else {
      const { id } = await post<{ id: string }>(`/api/records/${props.type.key}`, changed)
      opened.value = clean(values.value)
      await client.invalidateQueries({ queryKey: ['list'] })
      await router.replace(`/r/${props.type.key}/${id}`)
    }
  })
  if (worked) toast('Saved')
}
const confirming = ref<One['actions'][number] | null>(null)
async function act(action: One['actions'][number]) {
  confirming.value = null
  if (await attempt(() => post(`${path.value}/actions/${action.key}`), `${action.title}: done`)) await refresh()
}
// A long row of buttons hides the one people need.
const buttons = computed(() => { const all = data.value?.actions ?? []; return all.length > 4 ? all.slice(0, 3) : all })
const rest = computed(() => (data.value?.actions ?? []).slice(buttons.value.length).map((a) => ({ label: a.title, onSelect: () => (a.confirm ? (confirming.value = a) : void act(a)) })))
async function archive() {
  const back = record.value!.archived
  if (await attempt(() => post(`${path.value}/${back ? 'restore' : 'archive'}`), back ? 'Restored' : 'Archived')) await refresh()
}

// Save stays in reach on a long form.
const top = ref<HTMLElement | null>(null)
const away = ref(false)
let eye: IntersectionObserver | undefined
watch(top, (el) => {
  eye?.disconnect()
  if (!el || !('IntersectionObserver' in window)) return
  eye = new IntersectionObserver(([seen]) => { away.value = !seen!.isIntersecting })
  eye.observe(el)
})
onBeforeUnmount(() => eye?.disconnect())

const mayLeave = () => !dirty.value || window.confirm('Leave without saving your changes?')
onBeforeRouteLeave(mayLeave)
onBeforeRouteUpdate(mayLeave)
const warn = (event: BeforeUnloadEvent) => { if (dirty.value) event.preventDefault() }
const shortcut = (event: KeyboardEvent) => {
  if ((event.ctrlKey || event.metaKey) && event.key === 's') {
    event.preventDefault()
    if (dirty.value) void save()
  }
}
onMounted(() => { addEventListener('beforeunload', warn); addEventListener('keydown', shortcut) })
onBeforeUnmount(() => { removeEventListener('beforeunload', warn); removeEventListener('keydown', shortcut) })
</script>

<template>
  <p v-if="error" role="alert" class="panel p-5">{{ error.message }} <RouterLink :to="`/r/${type.key}`" class="link">Back to {{ type.pluralTitle.toLowerCase() }}</RouterLink></p>
  <div v-else-if="id && !data" class="space-y-6" aria-label="Loading"><USkeleton class="h-8 w-64" /><USkeleton class="h-72 w-full rounded-xl" /></div>
  <template v-else>
    <PageHeader :title="id ? name : `New ${type.title.toLowerCase()}`" :back="{ to: `/r/${type.key}`, title: type.pluralTitle }">
      <template #beside><UBadge v-if="record?.archived" color="neutral" variant="outline" class="rounded-full bg-panel">Archived</UBadge></template>
        <UButton color="neutral" variant="outline" v-for="a in buttons" :key="a.key" :disabled="dirty" :title="dirty ? 'Save your changes first' : undefined" @click="a.confirm ? (confirming = a) : act(a)">{{ a.title }}</UButton>
        <UDropdownMenu v-if="rest.length" :items="rest"><UButton color="neutral" variant="outline" trailing-icon="i-lucide-chevron-down" :disabled="dirty" :title="dirty ? 'Save your changes first' : undefined">More</UButton></UDropdownMenu>
        <UButton color="neutral" variant="outline" icon="i-lucide-printer" external v-if="id" :to="`${path}/print`" target="_blank">Print</UButton>
        <UButton color="neutral" variant="outline" v-if="id && own.canArchive" :disabled="dirty" @click="archive">{{ record?.archived ? 'Restore' : 'Archive' }}</UButton>
        <span ref="top" class="w-0 self-stretch" aria-hidden="true" />
        <UButton v-if="editable" type="submit" :class="away && dirty && 'fixed right-4 bottom-[max(1rem,env(safe-area-inset-bottom))] z-20 min-h-11 px-6 shadow-lg sm:right-8'" form="record-form" :disabled="form.busy.value || (!!id && !dirty)">{{ form.busy.value ? 'Saving…' : 'Save' }}</UButton>
    </PageHeader>
    <UAlert v-if="data?.lockReason" class="mb-4" color="neutral" variant="subtle" icon="i-lucide-lock" :description="data.lockReason" />
    <p v-if="form.problem.value" role="alert" class="panel mb-4 px-4 py-3 text-sm text-bad">{{ form.problem.value }}</p>

    <div class="grid grid-cols-1 items-start gap-6" :class="id && 'xl:grid-cols-[minmax(0,1fr)_23rem]'">
      <form id="record-form" class="panel grid min-w-0 grid-cols-1 gap-x-6 gap-y-5 p-5 sm:grid-cols-2 sm:p-6" novalidate @submit.prevent="save">
        <template v-for="{ key, heading, field: f, wide } in shown.filter((r) => !waiting.has(r.key))" :key="key">
        <h2 v-if="heading" class="border-b border-line pb-1.5 font-semibold not-first:mt-2 sm:col-span-2">{{ heading }}</h2>
        <div v-else-if="f" class="min-w-0" :class="wide && 'sm:col-span-2'">
          <LinesInput v-if="f.kind === 'LINES'" :record="values" :model-value="(values[f.name] as Values[]) ?? []" :field="f" :errors="form.fields.value" :disabled="!editable" @update:model-value="values[f.name] = $event" />
          <FormField v-else-if="!editable || f.readOnly" v-slot="x" :label="titleOf(f, values)">
            <output :id="x.id" class="block min-h-6 text-sm whitespace-pre-wrap break-words" :class="!values[f.name] && 'text-quiet'">
              <RouterLink v-if="f.kind === 'LINK' && values[f.name] && !['platform.member', 'platform.role'].includes(f.linkTo!)" :to="`/r/${f.linkTo}/${values[f.name]}`" class="link">{{ labels[f.name] }}</RouterLink>
              <a v-else-if="f.kind === 'FILE' && values[f.name]" class="link" :href="`/api/files/${values[f.name]}?preview=true`" target="_blank" rel="noopener">Open file</a>
              <template v-else>{{ show(f, values[f.name], labels[f.name], values) || 'Not set' }}</template>
            </output>
          </FormField>
          <div v-else-if="f.kind === 'YES_NO'" class="sm:flex sm:h-full sm:items-end sm:pb-1.5">
            <label class="flex items-center gap-2.5 text-sm font-medium"><ValueInput v-model="values[f.name]" :field="f" :invalid="!!form.fields.value[f.name]" />{{ f.title }}</label>
            <p v-if="form.fields.value[f.name]" class="text-sm text-bad">{{ form.fields.value[f.name] }}</p>
          </div>
          <FormField v-else v-slot="x" :label="titleOf(f, values)" :required="f.required" :error="form.fields.value[f.name]">
            <ValueInput :id="x.id" v-model="values[f.name]" :field="f" :label="labels[f.name]" :invalid="x.invalid" :describedby="x.describedby" @picked="labels[f.name] = $event?.label ?? ''" />
          </FormField>
        </div>
        </template>
        <div v-if="starting.size" class="sm:col-span-2"><UButton color="neutral" variant="ghost" class="-ml-2.5" :icon="waiting.size ? 'i-lucide-chevron-down' : 'i-lucide-chevron-up'" @click="showAllFields(!!waiting.size)">{{ waiting.size ? `Show ${waiting.size} more fields` : 'Show only what matters first' }}</UButton></div>
      </form>
      <div v-if="id && record" :key="id" class="min-w-0 space-y-6"><MorePanel :type="own" :record @changed="refresh" /><component :is="panel" v-for="(panel, i) in panelsFor(type.key)" :key="i" :type="own" :record /><SyncedFrom :type="type.key" :id :version="record.version" /><RecordSide :type="own" :id /></div>
    </div>
    <ModalDialog v-if="confirming" :title="`${confirming.title}?`" @close="confirming = null">
      <p class="mb-4 text-sm">This takes effect at once. A mistake is corrected with a new, linked record.</p>
      <UButton   @click="act(confirming)">{{ confirming.title }}</UButton>
    </ModalDialog>
  </template>
</template>
