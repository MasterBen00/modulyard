<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { get, post, put } from '../../../core/api'
import { typesQuery } from '../../../core/records/types'
import FormField from '../../../core/ui/FormField.vue'
import PageHeader from '../../../core/ui/PageHeader.vue'
import { useForm } from '../../../core/ui/form'
import { toast } from '../../../core/ui/toast'
import { often, ways, type Condition, type Rule, type Sync } from './syncs'

/** Matches the values of an outside list with our fields, and tries it before anything is saved. */
interface Column { name: string; examples: string[] }
interface Connection { id: string; title: string; feeds: { key: string; title: string; recordType: string | null }[] }
interface Tried { outsideId: string; result: 'new' | 'change' | 'left out' | null; values: Record<string, string>; problem: string | null }
const route = useRoute()
const router = useRouter()
const client = useQueryClient()
const id = route.params.id as string | undefined
const types = useQuery(typesQuery)
const existing = useQuery({ queryKey: ['connections', 'sync', id], queryFn: () => get<{ sync: Sync }>(`/api/connections/syncs/${id}`), enabled: !!id, refetchOnWindowFocus: false })
const all = useQuery({ queryKey: ['connections'], queryFn: () => get<{ connections: Connection[] }>('/api/connections') })
const connectionId = computed(() => (route.params.connection as string | undefined) ?? existing.data.value?.sync.connectionId)
const connection = computed(() => all.data.value?.connections.find((c) => c.id === connectionId.value))
const form = reactive({ feed: '', recordType: '', matchField: '', every: '', theirsWin: false, gone: 'keep' as Sync['gone'] })
const conditions = ref<Condition[]>([])
const alone = (way: string) => way === 'filled' || way === 'empty'
const rows = reactive<Record<string, { from: string; fixed: string; words: [string, string][] }>>({})
watch(connection, (c) => { if (c && !id && !form.feed && c.feeds[0]) { form.feed = c.feeds[0].key; form.recordType = c.feeds[0].recordType ?? '' } }, { immediate: true })
watch(existing.data, (d) => {
  if (!d || form.feed) return
  Object.assign(form, { feed: d.sync.feed, recordType: d.sync.recordType, matchField: d.sync.matchField ?? '', every: d.sync.everyMinutes ? String(d.sync.everyMinutes) : '', theirsWin: d.sync.theirsWin, gone: d.sync.gone })
  conditions.value = d.sync.conditions.map((c) => ({ ...c, value: c.value ?? '' }))
  for (const r of d.sync.mapping) rows[r.field] = { from: r.from ?? '', fixed: r.fixed ?? '', words: Object.entries(r.words ?? {}) }
}, { immediate: true })
const columns = useQuery({ queryKey: computed(() => ['columns', connectionId.value, form.feed]), queryFn: () => get<Column[]>(`/api/connections/${connectionId.value}/lists/${form.feed}`), enabled: computed(() => !!connectionId.value && !!form.feed), retry: false, refetchOnWindowFocus: false })
const choices = computed(() => (types.data.value ?? []).filter((t) => t.canCreate && t.canEdit).sort((a, b) => a.pluralTitle.localeCompare(b.pluralTitle)))
const type = computed(() => types.data.value?.find((t) => t.key === form.recordType))
// A field of a line is called "lines.itemId", and gets its value from a list inside their item, called "rows[].sku".
const fields = computed(() => (type.value?.fields ?? []).filter((f) => !f.readOnly).flatMap((f) => (f.kind !== 'LINES' ? [f] : (f.lines ?? []).filter((l) => !l.readOnly).map((l) => ({ ...l, name: `${f.name}.${l.name}`, title: `${f.title}: ${l.title}` })))))
const ofLine = (name: string) => name.includes('.') && !name.startsWith('custom.')
const from = (field: string) => (columns.data.value ?? []).filter((c) => ofLine(field) || !c.name.includes('[]'))
const last = (t: string) => t.split(': ').at(-1)!
const plain = (t: string) => t.toLowerCase().replace(/[^\p{L}\p{N}]/gu, '')
// Same names are matched at once.
watch([fields, columns.data], ([list, cols]) => {
  if (id ? !form.feed : !cols) return
  for (const f of list) rows[f.name] ??= { from: id ? '' : cols?.find((c) => ofLine(f.name) === c.name.includes('[]') && plain(c.name.split('.').at(-1)!) === plain(last(f.title)))?.name ?? '', fixed: '', words: [] }
}, { immediate: true })
const mapping = computed<Rule[]>(() => fields.value.filter((f) => rows[f.name]?.from || rows[f.name]?.fixed).map((f) => {
  const r = rows[f.name]!
  const words = r.words.filter(([a]) => a)
  return { field: f.name, from: r.from || null, fixed: r.fixed || null, words: words.length ? Object.fromEntries(words) : null }
}))
const missing = computed(() => fields.value.filter((f) => f.required && (!ofLine(f.name) || mapping.value.some((m) => m.field.startsWith(`${f.name.split('.')[0]}.`))) && !mapping.value.some((m) => m.field === f.name)))
const body = () => ({ feed: form.feed, recordType: form.recordType, mapping: mapping.value, matchField: form.matchField || null, everyMinutes: form.every ? Number(form.every) : null, theirsWin: form.theirsWin, gone: form.gone, conditions: conditions.value.map((c) => ({ ...c, value: alone(c.way) ? null : c.value })), version: existing.data.value?.sync.version ?? null })
const { busy, problem, submit } = useForm()
const tried = ref<Tried[] | null>(null)
watch(() => JSON.stringify(body()), () => { tried.value = null })
const preview = () => submit(async () => { tried.value = await post<Tried[]>(`/api/connections/${connectionId.value}/preview`, body()) })
async function save() {
  let saved = id
  if (!(await submit(async () => {
    if (id) await put(`/api/connections/syncs/${id}`, body())
    else saved = (await post<{ id: string }>(`/api/connections/${connectionId.value}/syncs`, body())).id
    await post(`/api/connections/syncs/${saved}/run`)
  }))) return
  toast('Saved. It is reading the list now.')
  await client.invalidateQueries({ queryKey: ['connections'] })
  await router.push(`/settings/connections/lists/${saved}`)
}
const problems = computed(() => problem.value || all.error.value?.message || existing.error.value?.message || columns.error.value?.message)
</script>

<template>
  <PageHeader title="Keep a list the same" :note="connection && `From ${connection.title}`" :back="{ to: id ? `/settings/connections/lists/${id}` : '/settings/connections', title: id ? 'Back to the list' : 'Connections' }" />
  <p v-if="problems" role="alert" class="panel mb-4 max-w-4xl px-4 py-3 text-sm text-bad">{{ problems }}</p>
  <form v-if="connection" class="max-w-4xl space-y-6" novalidate @submit.prevent="save">
    <section class="panel grid grid-cols-1 gap-5 p-5 sm:grid-cols-2">
      <FormField v-slot="f" label="List"><select :id="f.id" v-model="form.feed" class="input" :disabled="!!id"><option v-for="x in connection.feeds" :key="x.key" :value="x.key">{{ x.title }}</option></select></FormField>
      <FormField v-slot="f" label="Becomes"><select :id="f.id" v-model="form.recordType" class="input" :disabled="!!id"><option value="" disabled>Choose…</option><option v-for="t in choices" :key="t.key" :value="t.key">{{ t.pluralTitle }}</option></select></FormField>
    </section>
    <template v-if="type">
      <section class="panel p-5" aria-label="Match the values">
        <h2 class="font-semibold">Match the values</h2>
        <p class="mt-1 text-sm text-quiet">Choose where each field gets its value. A fixed text is used when there is none.</p>
        <USkeleton v-if="columns.isLoading.value" class="mt-4 h-40 w-full" aria-label="Reading the list" />
        <ul v-else class="mt-4 divide-y divide-line">
          <li v-for="f in fields" :key="f.name" class="grid grid-cols-1 gap-2 py-3 sm:grid-cols-[10rem_minmax(0,1fr)_minmax(0,1fr)_auto] sm:items-start">
            <span class="text-sm font-medium sm:pt-2">{{ f.title }}<span v-if="f.required" class="font-normal text-quiet"> (required)</span></span>
            <template v-if="rows[f.name]">
              <span><select v-model="rows[f.name]!.from" class="input" :aria-label="`${f.title} comes from`"><option value="">Nothing</option><option v-for="c in from(f.name)" :key="c.name" :value="c.name">{{ c.name }}</option><option v-if="rows[f.name]!.from && !columns.data.value?.some((c) => c.name === rows[f.name]!.from)" :value="rows[f.name]!.from">{{ rows[f.name]!.from }}</option></select>
                <span v-if="rows[f.name]!.from" class="mt-1 block truncate text-xs text-quiet">{{ columns.data.value?.find((c) => c.name === rows[f.name]!.from)?.examples.join(', ') }}</span></span>
              <select v-if="f.kind === 'CHOICE'" v-model="rows[f.name]!.fixed" class="input" :aria-label="`${f.title}, fixed text`"><option value="">No fixed value</option><option v-for="c in f.choices" :key="c.value" :value="c.value">{{ c.title }}</option></select>
              <input v-else v-model="rows[f.name]!.fixed" class="input" placeholder="Fixed text" :aria-label="`${f.title}, fixed text`" />
              <UButton color="neutral" variant="ghost" class="justify-self-start" :aria-label="`Change words of ${f.title}`" title="Change their words into ours" :disabled="!rows[f.name]!.from" @click="rows[f.name]!.words.push(['', ''])">Change words</UButton>
              <div v-for="(w, i) in rows[f.name]!.words" :key="i" class="flex items-center gap-2 text-sm sm:col-span-3 sm:col-start-2">
                <input v-model="w[0]" class="input min-w-0" placeholder="Their word" :aria-label="`${f.title}, their word ${i + 1}`" /><UIcon name="i-lucide-arrow-right" class="size-4 shrink-0 text-quiet" />
                <select v-if="f.kind === 'CHOICE'" v-model="w[1]" class="input min-w-0" :aria-label="`${f.title}, our word ${i + 1}`"><option value="">Empty</option><option v-for="c in f.choices" :key="c.value" :value="c.value">{{ c.title }}</option></select>
                <input v-else v-model="w[1]" class="input min-w-0" placeholder="Our word" :aria-label="`${f.title}, our word ${i + 1}`" />
                <UButton color="neutral" variant="ghost" icon="i-lucide-x" :aria-label="`Remove word ${i + 1} of ${f.title}`" @click="rows[f.name]!.words.splice(i, 1)" />
              </div>
            </template>
          </li>
        </ul>
        <p v-if="missing.length" class="mt-3 text-sm text-bad">Still to match: {{ missing.map((f) => f.title).join(', ') }}</p>
      </section>
      <section class="panel p-5" aria-label="Which items come in">
        <h2 class="font-semibold">Which items come in</h2>
        <p class="mt-1 text-sm text-quiet">{{ conditions.length ? 'Only items for which all of this is true.' : 'All of them. Add a condition to take only some.' }}</p>
        <ul v-if="conditions.length" class="mt-4 space-y-2">
          <li v-for="(c, i) in conditions" :key="i" class="grid grid-cols-1 gap-2 sm:grid-cols-[minmax(0,1fr)_10rem_minmax(0,1fr)_auto]">
            <select v-model="c.from" class="input" :aria-label="`Condition ${i + 1}, their value`"><option value="" disabled>Choose…</option><option v-for="x in columns.data.value?.filter((y) => !y.name.includes('[]'))" :key="x.name" :value="x.name">{{ x.name }}</option><option v-if="c.from && !columns.data.value?.some((x) => x.name === c.from)" :value="c.from">{{ c.from }}</option></select>
            <select v-model="c.way" class="input" :aria-label="`Condition ${i + 1}, rule`"><option v-for="[way, title] in ways" :key="way" :value="way">{{ title }}</option></select>
            <input v-if="!alone(c.way)" v-model="c.value" class="input" :aria-label="`Condition ${i + 1}, compared with`" /><span v-else />
            <UButton color="neutral" variant="ghost" icon="i-lucide-x" class="justify-self-start" :aria-label="`Remove condition ${i + 1}`" @click="conditions.splice(i, 1)" />
          </li>
        </ul>
        <UButton class="mt-3" color="neutral" variant="outline" icon="i-lucide-plus" @click="conditions.push({ from: '', way: 'is', value: '' })">Add a condition</UButton>
      </section>
      <section class="panel grid grid-cols-1 gap-5 p-5 sm:grid-cols-2">
        <FormField v-slot="f" label="When both sides changed a value"><select :id="f.id" v-model="form.theirsWin" class="input"><option :value="false">Ours stays, and we are told</option><option :value="true">Theirs wins</option></select></FormField>
        <FormField v-slot="f" label="Find records that exist already by" help="Without this, every new item of the list becomes a new record."><select :id="f.id" v-model="form.matchField" class="input" :aria-describedby="f.describedby"><option value="">Always make new ones</option><option v-for="m in mapping.filter((x) => !ofLine(x.field))" :key="m.field" :value="m.field">{{ fields.find((x) => x.name === m.field)?.title }}</option></select></FormField>
        <FormField v-slot="f" label="When an item is no longer in the list" help="Archiving needs the whole list every time, and never clears most of it at once."><select :id="f.id" v-model="form.gone" class="input" :aria-describedby="f.describedby"><option value="keep">The record stays</option><option value="archive">Archive the record</option></select></FormField>
        <FormField v-slot="f" label="Read the list"><select :id="f.id" v-model="form.every" class="input"><option v-for="[minutes, title] in often" :key="title" :value="minutes ? String(minutes) : ''">{{ title }}</option></select></FormField>
      </section>
      <section v-if="tried" class="panel p-5" aria-label="First items">
        <h2 class="font-semibold">First items</h2>
        <p class="mt-1 text-sm text-quiet">Nothing was saved yet.</p>
        <p v-if="!tried.length" class="mt-3 text-sm">The list is empty.</p>
        <ul class="mt-3 divide-y divide-line text-sm">
          <li v-for="t in tried" :key="t.outsideId" class="py-3">
            <p class="flex flex-wrap items-center gap-2"><span class="font-medium">{{ t.outsideId }}</span><UBadge :color="t.problem ? 'error' : t.result === 'left out' ? 'neutral' : 'success'" variant="subtle" class="rounded-full">{{ t.problem ? 'Problem' : t.result === 'left out' ? 'Left out' : t.result === 'new' ? 'New record' : 'Changes a record' }}</UBadge></p>
            <p class="mt-1 break-words text-quiet">{{ Object.entries(t.values).filter(([, v]) => v).map(([k, v]) => `${k}: ${v}`).join(', ') }}</p>
            <p v-if="t.problem" class="mt-1 text-bad">{{ t.problem }}</p>
          </li>
        </ul>
      </section>
      <div class="flex flex-wrap gap-2"><UButton color="neutral" variant="outline" icon="i-lucide-eye" :disabled="busy || !mapping.length" @click="preview">Try the first items</UButton><UButton type="submit" :disabled="busy || !!missing.length || !mapping.length">Save and start</UButton></div>
    </template>
  </form>
  <USkeleton v-else-if="!problems" class="h-64 max-w-4xl rounded-xl" aria-label="Loading" />
</template>
