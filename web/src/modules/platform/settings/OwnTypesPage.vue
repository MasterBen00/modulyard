<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { reactive, ref } from 'vue'
import { get, post, put, remove } from '../../../core/api'
import { formatNumber } from '../../../core/format'
import FormField from '../../../core/ui/FormField.vue'
import ModalDialog from '../../../core/ui/ModalDialog.vue'
import PageHeader from '../../../core/ui/PageHeader.vue'
import TextField from '../../../core/ui/TextField.vue'
import { useForm } from '../../../core/ui/form'
import { attempt, toast } from '../../../core/ui/toast'

interface Own { key: string; title: string; pluralTitle: string; icon: string; archived: boolean; records: number }
// Written in full, so the build puts them in the app.
const ICONS = ['i-lucide-box', 'i-lucide-car', 'i-lucide-truck', 'i-lucide-key-round', 'i-lucide-map-pin', 'i-lucide-clipboard-list', 'i-lucide-message-square-warning', 'i-lucide-lightbulb', 'i-lucide-calendar-days', 'i-lucide-heart-pulse', 'i-lucide-graduation-cap', 'i-lucide-paw-print', 'i-lucide-leaf', 'i-lucide-wrench', 'i-lucide-shield-check', 'i-lucide-trophy', 'i-lucide-book-open', 'i-lucide-camera', 'i-lucide-building', 'i-lucide-users']
const client = useQueryClient()
const { data } = useQuery({ queryKey: ['own-types'], queryFn: () => get<Own[]>('/api/own-types') })
const { busy, problem, fields, submit } = useForm()
const empty = { title: '', pluralTitle: '', icon: 'box', everyone: true }
const form = reactive({ ...empty })
const open = ref<'new' | Own | null>(null)
function start(own?: Own) {
  problem.value = ''
  fields.value = {}
  Object.assign(form, empty, own ? { title: own.title, pluralTitle: own.pluralTitle, icon: own.icon } : {})
  open.value = own ?? 'new'
}
const refresh = () => Promise.all([['own-types'], ['types'], ['roles']].map((queryKey) => client.invalidateQueries({ queryKey })))
async function save() {
  const now = open.value
  if (!(await submit(() => now === 'new' ? post('/api/own-types', form) : put(`/api/own-types/${(now as Own).key}`, form)))) return
  open.value = null
  toast(now === 'new' ? 'Made. Now add its fields.' : 'Saved')
  await refresh()
}
const putAway = async (own: Own) => { await attempt(() => own.archived ? post(`/api/own-types/${own.key}/restore`) : remove(`/api/own-types/${own.key}`), own.archived ? 'It is back in the menu' : 'Put away. The records are kept.'); await refresh() }
</script>

<template>
  <PageHeader title="Your own records" note="Keep things the app has no place for, such as vehicles or complaints. They get lists, filters, imports, rights, history and automations like everything else."><UButton icon="i-lucide-plus" @click="start()">New kind</UButton></PageHeader>
  <UEmpty v-if="data && !data.length" icon="i-lucide-shapes" title="Nothing of your own yet" description="Make a kind of record, then add its fields." class="max-w-3xl" />
  <ul v-else-if="data" class="panel max-w-3xl divide-y divide-line text-sm">
    <li v-for="own in data" :key="own.key" class="flex flex-wrap items-center gap-x-3 gap-y-2 px-4 py-3" :class="{ 'text-quiet': own.archived }">
      <UIcon :name="`i-lucide-${own.icon}`" class="size-5 shrink-0" />
      <div class="min-w-0 flex-1"><RouterLink v-if="!own.archived" :to="`/r/${own.key}`" class="font-medium break-words hover:underline">{{ own.pluralTitle }}</RouterLink><span v-else>{{ own.pluralTitle }}</span><p class="text-quiet">{{ own.archived ? 'Put away, ' : '' }}{{ formatNumber(own.records) }} {{ own.records === 1 ? 'record' : 'records' }}</p></div>
      <template v-if="!own.archived">
        <UButton size="sm" color="neutral" variant="outline" :to="`/settings/fields?type=${own.key}`">Add fields</UButton>
        <UButton size="sm" color="neutral" variant="outline" :aria-label="`Change ${own.pluralTitle}`" @click="start(own)">Change</UButton>
      </template>
      <UButton size="sm" color="neutral" variant="outline" :aria-label="`${own.archived ? 'Bring back' : 'Put away'} ${own.pluralTitle}`" @click="putAway(own)">{{ own.archived ? 'Bring back' : 'Put away' }}</UButton>
    </li>
  </ul>
  <ModalDialog v-if="open" :title="open === 'new' ? 'New kind of record' : `Change ${open.pluralTitle}`" @close="open = null">
    <form class="space-y-4" novalidate @submit.prevent="save">
      <p v-if="problem && !Object.keys(fields).length" role="alert" class="text-sm text-bad">{{ problem }}</p>
      <TextField v-model="form.title" label="Name of one" help="Such as Vehicle" maxlength="60" :error="fields.title" />
      <TextField v-model="form.pluralTitle" label="Name of many" help="Such as Vehicles" maxlength="60" :error="fields.pluralTitle" />
      <FormField label="Picture in the menu" :error="fields.icon"><div class="flex flex-wrap gap-2" role="radiogroup" aria-label="Picture in the menu"><button v-for="i in ICONS" :key="i" type="button" role="radio" :aria-checked="i === `i-lucide-${form.icon}`" :aria-label="i.slice(9).replaceAll('-', ' ')" class="grid size-10 place-items-center rounded-md border" :class="i === `i-lucide-${form.icon}` ? 'border-brand bg-brand/10 text-brand' : 'border-line'" @click="form.icon = i.slice(9)"><UIcon :name="i" class="size-5" /></button></div></FormField>
      <label v-if="open === 'new'" class="flex items-start gap-3 text-sm"><input v-model="form.everyone" type="checkbox" class="mt-0.5 size-4 accent-brand" /><span>Everybody may see, add and change them<span class="block text-quiet">You can change this for each role later.</span></span></label>
      <UButton type="submit" :disabled="busy">{{ open === 'new' ? 'Make it' : 'Save' }}</UButton>
    </form>
  </ModalDialog>
</template>
