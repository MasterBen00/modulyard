<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, reactive, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { post, remove } from '../../../core/api'
import LinkInput from '../../../core/records/LinkInput.vue'
import { isNumber, typesQuery, word, type Kind } from '../../../core/records/types'
import FormField from '../../../core/ui/FormField.vue'
import ModalDialog from '../../../core/ui/ModalDialog.vue'
import PageHeader from '../../../core/ui/PageHeader.vue'
import TextField from '../../../core/ui/TextField.vue'
import { useForm } from '../../../core/ui/form'
import { attempt, toast } from '../../../core/ui/toast'

const client = useQueryClient()
const route = useRoute()
const { data } = useQuery(typesQuery)
const { busy, problem, fields, submit } = useForm()
const kinds: Partial<Record<Kind, string>> = { TEXT: 'Text', LONG_TEXT: 'Long text', WHOLE_NUMBER: 'Whole number', DECIMAL: 'Number', MONEY: 'Money', DATE: 'Date', YES_NO: 'Yes or no', CHOICE: 'Choice', LINK: 'Link to another record', FILE: 'File' }
const empty = { recordType: '', title: '', kind: 'TEXT' as Kind, required: false, choices: '', linkTo: '', formula: '', onlyField: '', onlyValues: [] as string[] }
const form = reactive({ ...empty })
const names = reactive<Record<string, string>>({})
const known = computed(() => data.value?.find((t) => t.key === form.recordType)?.fields ?? [])
const deciders = computed(() => known.value.filter((f) => ['CHOICE', 'LINK', 'YES_NO'].includes(f.kind)))
const decider = computed(() => deciders.value.find((f) => f.name === form.onlyField))
const numbers = computed(() => known.value.filter((f) => isNumber(f) && !f.formula))
const number = computed(() => ['WHOLE_NUMBER', 'DECIMAL', 'MONEY'].includes(form.kind))
watch(() => form.recordType, () => { form.onlyField = '' })
watch(() => form.onlyField, () => { form.onlyValues = [] })
function pick(value: string | null, label: string) {
  if (!value || form.onlyValues.includes(value)) return
  names[value] = label
  form.onlyValues.push(value)
}
const adding = ref(!!route.query.type)
if (route.query.type) form.recordType = String(route.query.type)
const custom = computed(() => data.value?.map((t) => ({ type: t, fields: t.fields.filter((f) => f.custom) })).filter((x) => x.fields.length) ?? [])
const refresh = () => Promise.all([client.invalidateQueries({ queryKey: ['types'] }), client.invalidateQueries({ queryKey: ['record'] })])
async function add() {
  const { onlyField, onlyValues, ...field } = form
  if (!(await submit(() => post('/api/custom-fields', { ...field, required: form.required && form.kind !== 'FILE' && !(number.value && form.formula), formula: number.value ? form.formula : '', only: onlyField ? { field: onlyField, values: onlyValues } : null, choices: form.choices.split('\n') })))) return
  adding.value = false
  Object.assign(form, { ...empty, recordType: form.recordType, onlyValues: [] })
  toast('Field added')
  await refresh()
}
const drop = async (type: string, name: string) => { await attempt(() => remove(`/api/custom-fields/${type}/${name.replace('custom.', '')}`), 'Field removed'); await refresh() }
</script>

<template>
  <PageHeader title="Custom fields"><UButton icon="i-lucide-plus"   @click="problem = ''; adding = true">Add field</UButton></PageHeader>
  <UEmpty v-if="!custom.length" icon="i-lucide-text-cursor-input" title="No custom fields yet" description="A field you add appears in forms, lists, filters, imports and exports." class="max-w-3xl" />
  <section v-for="x in custom" :key="x.type.key" class="mb-6 max-w-3xl">
    <h2 class="mb-2 font-semibold">{{ x.type.pluralTitle }}</h2>
    <ul class="panel divide-y divide-line text-sm"><li v-for="f in x.fields" :key="f.name" class="flex items-center justify-between gap-3 px-4 py-2"><span>{{ f.title }}<span class="text-quiet">, {{ kinds[f.kind] }}{{ f.required ? ', required' : '' }}{{ f.formula ? `, worked out: ${f.formula}` : '' }}{{ f.only ? `, only for some by ${x.type.fields.find((o) => o.name === f.only!.field)?.title.toLowerCase() ?? 'another field'}` : '' }}</span></span><UButton color="error" variant="ghost"   @click="drop(x.type.key, f.name)">Remove</UButton></li></ul>
  </section>
  <ModalDialog v-if="adding" title="Add field" @close="adding = false">
    <form class="space-y-4" novalidate @submit.prevent="add">
      <p v-if="problem && !Object.keys(fields).length" role="alert" class="text-sm text-bad">{{ problem }}</p>
      <FormField v-slot="f" label="Add it to"><select :id="f.id" v-model="form.recordType" class="input"><option value="" disabled>Choose…</option><option v-for="t in data" :key="t.key" :value="t.key">{{ t.pluralTitle }}</option></select></FormField>
      <TextField v-model="form.title" label="Name" maxlength="80" :error="fields.title" />
      <FormField v-slot="f" label="Type" :error="fields.kind"><select :id="f.id" v-model="form.kind" class="input"><option v-for="(title, kind) in kinds" :key="kind" :value="kind">{{ title }}</option></select></FormField>
      <FormField v-if="form.kind === 'CHOICE'" v-slot="f" label="Choices, one per line" :error="fields.choices"><textarea :id="f.id" v-model="form.choices" class="input" rows="4" /></FormField>
      <FormField v-if="form.kind === 'LINK'" v-slot="f" label="Links to" :error="fields.linkTo"><select :id="f.id" v-model="form.linkTo" class="input"><option value="" disabled>Choose…</option><option value="platform.member">Member</option><option v-for="t in data" :key="t.key" :value="t.key">{{ t.title }}</option></select></FormField>
      <div v-if="number && form.recordType">
        <TextField v-model="form.formula" label="Work it out (optional)" maxlength="1000" :error="fields.formula" />
        <p class="mt-1 text-sm text-quiet"><template v-if="numbers.length">Such as {{ word(numbers[0]!) }} * 2. You can use {{ numbers.map(word).join(', ') }}, and min, max, round and if. Records get the result when they are next saved.</template><template v-else>These records have no other numbers to work with yet.</template></p>
      </div>
      <fieldset v-if="deciders.length" class="space-y-3">
        <FormField v-slot="f" label="Show it" :error="fields.only"><select :id="f.id" v-model="form.onlyField" class="input"><option value="">Always</option><option v-for="d in deciders" :key="d.name" :value="d.name">Only for some, by {{ d.title.toLowerCase() }}</option></select></FormField>
        <div v-if="decider?.kind === 'CHOICE'" class="flex flex-wrap gap-x-5 gap-y-2"><label v-for="c in decider.choices" :key="c.value" class="flex items-center gap-2 text-sm"><input v-model="form.onlyValues" type="checkbox" :value="c.value" class="size-4 accent-brand" />{{ c.title }}</label></div>
        <div v-else-if="decider?.kind === 'YES_NO'" class="flex gap-5"><label v-for="c in [['true', 'Yes'], ['false', 'No']]" :key="c[0]" class="flex items-center gap-2 text-sm"><input v-model="form.onlyValues" type="checkbox" :value="c[0]" class="size-4 accent-brand" />{{ c[1] }}</label></div>
        <template v-else-if="decider">
          <FormField v-slot="f" :label="`Add ${decider.title.toLowerCase()}`"><LinkInput :id="f.id" :key="form.onlyValues.length" :model-value="null" :link-to="decider.linkTo!" @picked="pick($event?.id ?? null, $event?.label ?? '')" /></FormField>
          <ul v-if="form.onlyValues.length" class="flex flex-wrap gap-2"><li v-for="v in form.onlyValues" :key="v"><UButton size="sm" color="neutral" variant="outline" trailing-icon="i-lucide-x" :aria-label="`Remove ${names[v]}`" @click="form.onlyValues = form.onlyValues.filter((o) => o !== v)">{{ names[v] }}</UButton></li></ul>
        </template>
      </fieldset>
      <label v-if="form.kind !== 'FILE' && !(number && form.formula)" class="flex items-center gap-3 text-sm"><input v-model="form.required" type="checkbox" class="size-4 accent-brand" />Must be filled in</label>
      <UButton type="submit" icon="i-lucide-plus"  :disabled="busy || !form.recordType">Add field</UButton>
    </form>
  </ModalDialog>
</template>
