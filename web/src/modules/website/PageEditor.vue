<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { onBeforeRouteLeave, useRoute } from 'vue-router'
import { get, post, put } from '../../core/api'
import { can } from '../../core/session'
import PageHeader from '../../core/ui/PageHeader.vue'
import PageProblem from '../../core/ui/PageProblem.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'
import BlockList from './BlockList.vue'
import type { Block } from './blocks'

interface View { page: { id: string; version: number; title: string; state: string; blocks: Block[] }; url: string | null; canEdit: boolean }
const id = useRoute().params.id as string
const path = `/api/website/pages/${id}`
const client = useQueryClient()
const { data, error, refetch } = useQuery({ queryKey: ['website-page', id], queryFn: () => get<View>(path), refetchOnWindowFocus: false })
const form = useForm()
const blocks = ref<Block[]>([])
const saved = ref('[]')
watch(data, (d) => {
  if (!d) return
  // What is being typed while a save comes back stays.
  if (JSON.stringify(blocks.value) !== saved.value && blocks.value.length) return
  blocks.value = JSON.parse(JSON.stringify(d.page.blocks)) as Block[]
  saved.value = JSON.stringify(blocks.value)
}, { immediate: true })
const text = computed(() => JSON.stringify(blocks.value))
const dirty = computed(() => !!data.value?.canEdit && text.value !== saved.value)
async function save() {
  const sent = text.value
  if (!(await form.submit(() => put(path, { version: data.value!.page.version, blocks: blocks.value })))) return false
  saved.value = sent
  await refetch()
  void client.invalidateQueries({ queryKey: ['record', 'website.page', id] })
  toast('Saved')
  return true
}
async function publish() {
  if (dirty.value && !(await save())) return
  if (!(await form.submit(() => post(`/api/records/website.page/${id}/actions/publish`)))) return
  toast('Published')
  await Promise.all([refetch(), client.invalidateQueries({ queryKey: ['record', 'website.page', id] }), client.invalidateQueries({ queryKey: ['list'] })])
}
onBeforeRouteLeave(() => !dirty.value || window.confirm('Leave without saving your changes?'))
const warn = (event: BeforeUnloadEvent) => { if (dirty.value) event.preventDefault() }
const shortcut = (event: KeyboardEvent) => { if ((event.ctrlKey || event.metaKey) && event.key === 's') { event.preventDefault(); if (dirty.value) void save() } }
onMounted(() => { addEventListener('beforeunload', warn); addEventListener('keydown', shortcut) })
onBeforeUnmount(() => { removeEventListener('beforeunload', warn); removeEventListener('keydown', shortcut); clearTimeout(timer) })

const look = ref<'desktop' | 'phone'>('desktop')
const html = ref('')
const trouble = ref('')
let timer = 0
let turn = 0
async function draw() {
  const mine = ++turn
  try {
    const seen = await post<{ html: string }>(`${path}/preview`, { title: '', blocks: blocks.value })
    if (mine !== turn) return
    html.value = seen.html
    trouble.value = ''
  } catch (e) { if (mine === turn) trouble.value = (e as Error).message }
}
watch([text, data], () => { clearTimeout(timer); if (data.value) timer = window.setTimeout(draw, 350) }, { immediate: true })
const states: Record<string, string> = { DRAFT: 'Not published', LIVE: 'Online', CHANGED: 'Online, with changes that visitors do not see yet', OFFLINE: 'Taken offline' }
</script>

<template>
  <PageProblem v-if="error" :text="error.message" />
  <template v-else>
    <PageHeader :title="data?.page.title ?? 'Page'" :note="data && states[data.page.state]" :back="{ to: `/r/website.page/${id}`, title: 'Page details' }">
      <UButton v-if="data?.url" :to="data.url" target="_blank" color="neutral" variant="outline" icon="i-lucide-external-link">Open online</UButton>
      <UButton v-if="data?.canEdit" color="neutral" variant="outline" :disabled="!dirty" :loading="form.busy.value" @click="save">Save</UButton>
      <UButton v-if="can('website.page.publish')" :disabled="!data || (data.page.state === 'LIVE' && !dirty)" :loading="form.busy.value" @click="publish">Publish</UButton>
    </PageHeader>
    <p v-if="form.problem.value" role="alert" class="panel mb-4 px-4 py-3 text-sm text-bad">{{ form.problem.value }}</p>
    <USkeleton v-if="!data" class="h-[32rem] w-full rounded-xl" aria-label="Loading" />
    <div v-else class="grid grid-cols-1 items-start gap-6" :class="data.canEdit && 'lg:grid-cols-[minmax(0,26rem)_minmax(0,1fr)]'">
      <section v-if="data.canEdit" class="panel min-w-0 p-4" aria-label="Content"><h2 class="mb-3 text-sm font-semibold">Content</h2><BlockList v-model="blocks" :fields="form.fields.value" /></section>
      <section class="panel min-w-0 overflow-hidden lg:sticky lg:top-20" aria-label="Preview">
        <div class="flex flex-wrap items-center gap-1 border-b border-line p-3" role="group" aria-label="Preview on">
          <UButton v-for="l in ['desktop', 'phone'] as const" :key="l" size="sm" color="neutral" :variant="look === l ? 'soft' : 'ghost'" :icon="l === 'phone' ? 'i-lucide-smartphone' : 'i-lucide-monitor'" :aria-pressed="look === l" @click="look = l">{{ l === 'phone' ? 'Phone' : 'Computer' }}</UButton>
          <p v-if="trouble" class="ml-auto text-sm text-bad" role="alert">{{ trouble }}</p>
        </div>
        <!-- Without scripts, and it may only load our own pictures and styles. -->
        <div class="bg-raised/60"><iframe v-if="html" title="Preview of the page" :srcdoc="html" sandbox="allow-same-origin" class="mx-auto block h-[42rem] w-full bg-white" :class="look === 'phone' && 'max-w-[375px] border-x border-line'" /></div>
      </section>
    </div>
  </template>
</template>
