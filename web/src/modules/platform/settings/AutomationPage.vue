<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref, useTemplateRef, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { get, post, put, remove } from '../../../core/api'
import { formatMoment } from '../../../core/format'
import LinkInput from '../../../core/records/LinkInput.vue'
import { operators, typesQuery } from '../../../core/records/types'
import ValueInput from '../../../core/records/ValueInput.vue'
import FormField from '../../../core/ui/FormField.vue'
import ModalDialog from '../../../core/ui/ModalDialog.vue'
import PageHeader from '../../../core/ui/PageHeader.vue'
import TextField from '../../../core/ui/TextField.vue'
import { useForm } from '../../../core/ui/form'
import { attempt, toast } from '../../../core/ui/toast'
import { actions, changeable, fromToday, noSettings, tidy, whens, type Condition, type Rule, type Run, type SavedRule } from './automations'

const route = useRoute()
const id = computed(() => route.params.id as string | undefined)
const router = useRouter()
const client = useQueryClient()
const types = useQuery(typesQuery)
const saved = useQuery({ queryKey: ['automations'], queryFn: () => get<SavedRule[]>('/api/automations'), enabled: computed(() => !!id.value) })
const runs = useQuery({ queryKey: computed(() => ['automation-runs', id.value]), queryFn: () => get<Run[]>(`/api/automations/${id.value}/runs`), enabled: computed(() => !!id.value), refetchInterval: 10_000 })
interface Revision { revision: number; author: string; savedAt: string; config: Rule }
const revisions = useQuery({ queryKey: computed(() => ['automation-revisions', id.value]), queryFn: () => get<Revision[]>(`/api/automations/${id.value}/revisions`), enabled: computed(() => !!id.value), retry: false })
const missing = computed(() => !!id.value && !!saved.data.value && !saved.data.value.some((r) => r.id === id.value))

const rule = ref<Rule>({ name: '', type: '', startsWhen: 'CREATED', conditions: [], action: 'TASK', settings: noSettings(), once: true, active: true })
let loaded = ''
const loadedRevision = ref<number>()
const fromRevision = ref<number>()
watch(() => [saved.data.value, id.value] as const, ([all]) => {
  const found = all?.find((r) => r.id === id.value)
  if (!found || loaded === found.id) return
  loaded = found.id
  loadedRevision.value = found.revision
  fromRevision.value = undefined
  const { name, type, startsWhen, conditions, action, settings, once, active } = found
  rule.value = JSON.parse(JSON.stringify({ name, type, startsWhen, conditions, action, settings, once, active }))
}, { immediate: true })

const choices = computed(() => (types.data.value ?? []).filter((t) => t.fields.length).sort((a, b) => a.title.localeCompare(b.title)))
const type = computed(() => types.data.value?.find((t) => t.key === rule.value.type))
const usable = computed(() => type.value?.fields.filter((f) => f.kind !== 'LINES' && f.kind !== 'MOMENT') ?? [])
const field = (name: string) => usable.value.find((f) => f.name === name)
const target = computed(() => (rule.value.settings.field ? field(rule.value.settings.field) : undefined))
const linked = (key: string | null) => types.data.value?.find((t) => t.key === key)?.fields.some((f) => f.kind === 'EMAIL')
const mails = computed(() => usable.value.filter((f) => f.kind === 'EMAIL' || (f.kind === 'LINK' && linked(f.linkTo ?? null))))
const hasOwner = computed(() => usable.value.some((f) => f.name === 'ownerId'))
watch(() => rule.value.type, (_, before) => { if (before) Object.assign(rule.value, { conditions: [], settings: noSettings() }) })

const needsValue = (c: Condition) => !['empty', 'filled'].includes(c.operator)
function addCondition() {
  const f = usable.value[0]!
  rule.value.conditions.push(fresh(f.name))
}
function fresh(name: string): Condition {
  const f = field(name)!
  return { field: name, operator: operators(f)[0]!.value, value: f.kind === 'YES_NO' ? true : null, days: f.kind === 'DATE' ? 0 : null, label: null }
}
const body = () => ({ ...rule.value, conditions: rule.value.conditions.map((c) => (needsValue(c) ? c : { ...c, value: null, days: null, label: null })), settings: tidy(rule.value.action, rule.value.settings) })

const { busy, problem, fields, submit } = useForm()
const secret = ref('')
async function save() {
  let made: { id: string; secret: string | null } | undefined
  const expected = loadedRevision.value === undefined ? '' : `?revision=${loadedRevision.value}`
  if (!(await submit(async () => { made = await (id.value ? put<{ id: string; secret: string | null }>(`/api/automations/${id.value}${expected}`, body()) : post<{ id: string; secret: string | null }>('/api/automations', body())) }))) return
  toast('Rule saved')
  secret.value = made?.secret ?? ''
  loaded = ''
  await Promise.all([client.invalidateQueries({ queryKey: ['automations'] }), client.invalidateQueries({ queryKey: ['automation-revisions'] })])
  if (!id.value) await router.replace(`/settings/automations/${made!.id}`)
}
function loadRevision(revision: Revision) {
  rule.value = JSON.parse(JSON.stringify(revision.config))
  fromRevision.value = revision.revision
}
const preview = ref<{ matching: number; record: string | null; title: string | null; text: string | null } | null>(null)
const tryIt = () => submit(async () => { preview.value = await post('/api/automations/preview', body()) })
const testCall = () => submit(async () => { toast((await post<{ result: string }>(`/api/automations/${id.value}/test-call`)).result) })
const renew = () => submit(async () => { secret.value = (await post<{ secret: string }>(`/api/automations/${id.value}/secret`)).secret })
const removing = ref(false)
async function drop() {
  if (!(await attempt(() => remove(`/api/automations/${id.value}`), 'Rule removed'))) return
  await client.invalidateQueries({ queryKey: ['automations'] })
  await router.push('/settings/automations')
}
async function repeat(run: string) {
  await attempt(() => post(`/api/automations/runs/${run}/repeat`), 'Sending it again')
  await runs.refetch()
}

const titleBox = useTemplateRef<HTMLInputElement>('titleBox')
const textBox = useTemplateRef<HTMLTextAreaElement>('textBox')
const last = ref<'title' | 'text'>('title')
/** Puts {field} where the person was typing. */
function insert(event: Event) {
  const select = event.target as HTMLSelectElement
  const place = `{${select.value}}`
  select.value = ''
  const s = rule.value.settings
  const key = rule.value.action === 'TASK' ? 'title' : rule.value.action === 'NOTICE' ? 'text' : last.value
  const at = (key === 'title' ? titleBox.value : textBox.value)?.selectionStart ?? (s[key] ?? '').length
  s[key] = (s[key] ?? '').slice(0, at) + place + (s[key] ?? '').slice(at)
}
const writes = computed(() => ['TASK', 'NOTICE', 'EMAIL'].includes(rule.value.action))
const tone = { done: 'success', failed: 'error', waiting: 'neutral' } as const
const words = { done: 'Done', failed: 'Failed', waiting: 'Waiting' }
</script>

<template>
  <PageHeader :title="id ? rule.name || 'Rule' : 'New rule'" :note="id && saved.data.value?.find((r) => r.id === id) ? `Works with the rights of ${saved.data.value.find((r) => r.id === id)!.worksAs}.` : undefined" :back="{ to: '/settings/automations', title: 'Automation' }">
    <UButton v-if="id && !missing" color="error" variant="ghost" @click="removing = true">Remove</UButton>
  </PageHeader>
  <p v-if="types.error.value || saved.error.value" role="alert" class="text-bad">{{ (types.error.value ?? saved.error.value)!.message }}</p>
  <p v-else-if="missing" class="text-quiet">This rule was removed.</p>
  <USkeleton v-else-if="!types.data.value || (id && !saved.data.value)" class="h-96 max-w-3xl rounded-xl" aria-label="Loading" />
  <form v-else class="max-w-3xl space-y-6" novalidate @submit.prevent="save">
    <p v-if="problem && !Object.keys(fields).length" role="alert" class="text-sm text-bad">{{ problem }}</p>
    <section class="panel space-y-4 p-5" aria-labelledby="when">
      <h2 id="when" class="font-semibold">When</h2>
      <TextField v-model="rule.name" label="Name of the rule" maxlength="120" :error="fields.name" />
      <div class="grid gap-4 sm:grid-cols-2">
        <FormField v-slot="f" label="Record" :error="fields.type"><select :id="f.id" v-model="rule.type" class="input" :disabled="!!id"><option value="" disabled>Choose…</option><option v-for="t in choices" :key="t.key" :value="t.key">{{ t.title }}</option></select></FormField>
        <FormField v-slot="f" label="Starts when it" :error="fields.startsWhen"><select :id="f.id" v-model="rule.startsWhen" class="input"><option v-for="(title, key) in whens" :key="key" :value="key">{{ title }}</option></select></FormField>
      </div>
      <template v-if="type">
        <fieldset v-for="(c, i) in rule.conditions" :key="i" class="grid items-start gap-3 rounded-lg border border-line p-3 sm:grid-cols-[1fr_1fr_1.3fr_auto]">
          <legend class="sr-only">Condition {{ i + 1 }}</legend>
          <select :value="c.field" class="input" aria-label="Field" @change="rule.conditions[i] = fresh(($event.target as HTMLSelectElement).value)"><option v-for="x in usable" :key="x.name" :value="x.name">{{ x.title }}</option></select>
          <select v-if="field(c.field)" v-model="c.operator" class="input" aria-label="Rule"><option v-for="o in operators(field(c.field)!)" :key="o.value" :value="o.value">{{ o.title }}</option></select>
          <template v-if="field(c.field) && needsValue(c)">
            <div v-if="field(c.field)!.kind === 'DATE'" class="flex items-center gap-2 text-sm"><input v-model.number="c.days" type="number" class="input w-20 text-right" aria-label="Days from today" /><span class="text-quiet">days, so {{ fromToday(Number(c.days) || 0) }}</span></div>
            <ValueInput v-else v-model="c.value" :field="field(c.field)!" :label="c.label ?? undefined" name="Value" @picked="c.label = $event?.label ?? null" />
          </template>
          <span v-else />
          <UButton icon="i-lucide-x" color="neutral" variant="ghost" :aria-label="`Remove condition ${i + 1}`" @click="rule.conditions.splice(i, 1)" />
        </fieldset>
        <UButton v-if="rule.conditions.length < 10" icon="i-lucide-plus" color="neutral" variant="outline" @click="addCondition">Add a condition</UButton>
        <label class="flex items-center gap-3 text-sm"><input v-model="rule.once" type="checkbox" class="size-4 accent-brand" />Only once for each record</label>
      </template>
    </section>

    <section v-if="type" class="panel space-y-4 p-5" aria-labelledby="then">
      <h2 id="then" class="font-semibold">Then</h2>
      <FormField v-slot="f" label="Do this" :error="fields.action"><select :id="f.id" v-model="rule.action" class="input"><option v-for="(title, key) in actions" :key="key" :value="key">{{ title }}</option></select></FormField>
      <FormField v-if="rule.action === 'TASK' || rule.action === 'NOTICE'" v-slot="f" label="For" :help="hasOwner ? 'Leave this empty for the owner of the record.' : undefined" :error="fields.person"><LinkInput :id="f.id" v-model="rule.settings.person" link-to="platform.member" :label="rule.settings.label ?? undefined" @picked="rule.settings.label = $event?.label ?? null" /></FormField>
      <template v-if="rule.action === 'EMAIL'">
        <FormField v-slot="f" label="To"><select :id="f.id" v-model="rule.settings.toField" class="input"><option :value="null">One fixed address</option><option v-for="x in mails" :key="x.name" :value="x.name">{{ x.title }}</option></select></FormField>
        <TextField v-if="!rule.settings.toField" :model-value="rule.settings.to ?? ''" type="email" label="Address" :error="fields.to" @update:model-value="rule.settings.to = String($event)" />
      </template>
      <FormField v-if="rule.action === 'TASK' || rule.action === 'EMAIL'" v-slot="f" :label="rule.action === 'TASK' ? 'Task' : 'Subject'" :error="fields.title"><input :id="f.id" ref="titleBox" v-model="rule.settings.title" class="input" maxlength="300" :aria-describedby="f.describedby" @focus="last = 'title'" /></FormField>
      <FormField v-if="rule.action === 'NOTICE' || rule.action === 'EMAIL'" v-slot="f" label="Text" :error="fields.text"><textarea :id="f.id" ref="textBox" v-model="rule.settings.text" class="input min-h-28" :aria-describedby="f.describedby" @focus="last = 'text'" /></FormField>
      <select v-if="writes" class="input w-auto" aria-label="Put in a field of the record" @change="insert"><option value="">Put in a field…</option><option v-for="x in usable" :key="x.name" :value="x.name">{{ x.title }}</option></select>
      <FormField v-if="rule.action === 'TASK'" v-slot="f" label="Due after how many days" help="Leave empty for no due date."><input :id="f.id" type="number" min="0" class="input w-28 text-right" :value="rule.settings.days ?? ''" @input="rule.settings.days = ($event.target as HTMLInputElement).value === '' ? null : Number(($event.target as HTMLInputElement).value)" /></FormField>
      <template v-if="rule.action === 'FIELD'">
        <FormField v-slot="f" label="Field" :error="fields.field"><select :id="f.id" :value="rule.settings.field ?? ''" class="input" @change="rule.settings.field = ($event.target as HTMLSelectElement).value; Object.assign(rule.settings, { value: null, label: null, days: target?.kind === 'DATE' ? 0 : null })"><option value="" disabled>Choose…</option><option v-for="x in usable.filter(changeable)" :key="x.name" :value="x.name">{{ x.title }}</option></select></FormField>
        <div v-if="target?.kind === 'DATE'" class="flex items-center gap-2 text-sm"><input v-model.number="rule.settings.days" type="number" class="input w-24 text-right" aria-label="Days from the day it runs" /><span class="text-quiet">days from the day it runs</span></div>
        <FormField v-else-if="target" v-slot="f" label="New value" :error="fields.value"><ValueInput :id="f.id" :key="target.name" v-model="rule.settings.value" :field="target" :label="rule.settings.label ?? undefined" @picked="rule.settings.label = $event?.label ?? null" /></FormField>
      </template>
      <template v-if="rule.action === 'WEBHOOK'">
        <TextField :model-value="rule.settings.address ?? ''" type="url" label="Address" placeholder="https://" :error="fields.address" @update:model-value="rule.settings.address = String($event)" />
        <p class="text-sm text-quiet">The record is sent as JSON. The header <code>X-Modulyard-Signature</code> is the HMAC SHA-256 of the <code>X-Modulyard-Time</code> header, a dot and the body, made with the signing key. A message that fails is sent again, up to six times.</p>
        <div v-if="id && saved.data.value?.find((r) => r.id === id)?.action === 'WEBHOOK'" class="flex flex-wrap gap-2"><UButton color="neutral" variant="outline" icon="i-lucide-send" :loading="busy" @click="testCall">Send a test</UButton><UButton color="neutral" variant="outline" icon="i-lucide-key-round" @click="renew">New signing key</UButton></div>
      </template>
    </section>

    <div v-if="type" class="flex flex-wrap items-center gap-3">
      <UButton type="submit" :loading="busy">Save rule</UButton>
      <UButton color="neutral" variant="outline" icon="i-lucide-flask-conical" :disabled="busy" @click="tryIt">Try it</UButton>
      <label class="ml-auto flex items-center gap-3 text-sm"><input v-model="rule.active" type="checkbox" class="size-4 accent-brand" />The rule is on</label>
    </div>
    <p v-if="fromRevision" role="status" class="text-sm text-quiet">Revision {{ fromRevision }} is loaded in the form. Save to publish it as a new revision.</p>
  </form>

  <section v-if="id && revisions.data.value?.length" class="mt-8 max-w-3xl" aria-label="Rule revisions">
    <h2 class="mb-3 text-lg font-semibold">Rule revisions</h2>
    <ul class="panel divide-y divide-line text-sm">
      <li v-for="r in revisions.data.value" :key="r.revision" class="flex flex-wrap items-center justify-between gap-2 px-4 py-3">
        <span>Revision {{ r.revision }} · {{ r.author }} · {{ formatMoment(r.savedAt) }} · {{ r.config.active ? 'Enabled' : 'Disabled' }}</span>
        <UButton v-if="r.revision !== loadedRevision" size="sm" color="neutral" variant="outline" :aria-label="`Load revision ${r.revision}`" @click="loadRevision(r)">Load revision</UButton>
      </li>
    </ul>
  </section>

  <section v-if="id && runs.data.value" class="mt-8 max-w-3xl" aria-labelledby="history">
    <h2 id="history" class="mb-3 text-lg font-semibold">What it did</h2>
    <p v-if="!runs.data.value.length" class="text-sm text-quiet">Nothing yet.</p>
    <ul v-else class="panel divide-y divide-line text-sm">
      <li v-for="r in runs.data.value" :key="r.id" class="flex flex-wrap items-center gap-x-3 gap-y-1 px-4 py-3">
        <UBadge :color="tone[r.status]" variant="subtle">{{ words[r.status] }}</UBadge>
        <span class="min-w-0 flex-1"><RouterLink v-if="r.recordId !== id" class="link" :to="`/r/${rule.type}/${r.recordId}`">{{ r.recordName }}</RouterLink><template v-else>{{ r.recordName }}</template><span class="block break-words text-quiet">{{ r.result ?? 'Not sent yet' }}</span></span>
        <span class="text-quiet">{{ formatMoment(r.at) }}</span>
        <UButton v-if="r.canRepeat" size="sm" color="neutral" variant="ghost" :aria-label="`Send ${r.recordName} again`" @click="repeat(r.id)">Send again</UButton>
      </li>
    </ul>
  </section>

  <ModalDialog v-if="secret" title="Signing key" @close="secret = ''">
    <div class="space-y-3 text-sm"><p>Copy this key to the other program now. It is not shown again.</p><code class="block rounded-md bg-raised p-3 break-all select-all">{{ secret }}</code><UButton @click="secret = ''">I have copied it</UButton></div>
  </ModalDialog>
  <ModalDialog v-if="preview" title="What it would do" @close="preview = null">
    <div class="space-y-3 text-sm">
      <p v-if="!preview.matching">No record fits the conditions now.</p>
      <template v-else><p>{{ preview.matching === 1 ? '1 record fits' : `${preview.matching} records fit` }} the conditions now. For the newest, {{ preview.record }}:</p>
        <p v-if="preview.title" class="font-medium">{{ preview.title }}</p><p v-if="preview.text" class="max-h-80 overflow-auto rounded-md bg-raised p-3 whitespace-pre-wrap" :class="rule.action === 'WEBHOOK' && 'font-mono text-xs'">{{ preview.text }}</p><p v-if="!preview.title && !preview.text">{{ target?.title }} would be changed.</p></template>
      <p class="text-quiet">Nothing was done.</p>
    </div>
  </ModalDialog>
  <ModalDialog v-if="removing" title="Remove this rule?" @close="removing = false">
    <div class="space-y-4 text-sm"><p>Its history goes too. What it already did stays.</p><UButton color="error" @click="drop">Remove rule</UButton></div>
  </ModalDialog>
</template>
