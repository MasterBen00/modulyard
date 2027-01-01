<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { onBeforeRouteLeave, useRoute } from 'vue-router'
import { get, post, put } from '../../core/api'
import LinkInput from '../../core/records/LinkInput.vue'
import { can } from '../../core/session'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import PageHeader from '../../core/ui/PageHeader.vue'
import PageProblem from '../../core/ui/PageProblem.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { attempt, toast } from '../../core/ui/toast'
import BlockList from './BlockList.vue'
import BlocksView from './BlocksView.vue'
import { type Block, type Content, type Issue } from './blocks'

/** Where an email or the text of a form page is made. */
interface View { content: Content; changeable: boolean; name: string; pictures: string; test: boolean }
const route = useRoute()
const type = route.params.type as 'campaign' | 'template' | 'form'
const id = route.params.id as string
const mail = type !== 'form'
const letter = ref<'A' | 'B'>('A')
const path = computed(() => `/api/m/marketing/designs/${type}/${id}?letter=${letter.value}`)
const client = useQueryClient()
const { data, error } = useQuery({ queryKey: computed(() => ['marketing-design', type, id, letter.value]), queryFn: () => get<View>(path.value), refetchOnWindowFocus: false })
const form = useForm()

const empty = (): Content => ({ subject: '', preview: '', blocks: [] })
const content = ref<Content>(empty())
const saved = ref('')
watch(data, (d) => { content.value = d ? JSON.parse(JSON.stringify(d.content)) as Content : empty(); saved.value = JSON.stringify(content.value) }, { immediate: true })
const text = computed(() => JSON.stringify(content.value))
const dirty = computed(() => !!data.value?.changeable && text.value !== saved.value)
async function save() {
  const sent = text.value
  const worked = await form.submit(() => put(path.value, content.value))
  if (!worked) return false
  saved.value = sent
  await Promise.all([client.invalidateQueries({ queryKey: ['marketing-campaign', id] }), client.invalidateQueries({ queryKey: ['marketing-check', id] }), client.invalidateQueries({ queryKey: ['record', `marketing.${type}`, id] })])
  toast('Saved')
  return true
}
const mayLeave = () => !dirty.value || window.confirm('Leave without saving your changes?')
onBeforeRouteLeave(mayLeave)
const warn = (event: BeforeUnloadEvent) => { if (dirty.value) event.preventDefault() }
const shortcut = (event: KeyboardEvent) => { if ((event.ctrlKey || event.metaKey) && event.key === 's') { event.preventDefault(); if (dirty.value) void save() } }
onMounted(() => { addEventListener('beforeunload', warn); addEventListener('keydown', shortcut) })
onBeforeUnmount(() => { removeEventListener('beforeunload', warn); removeEventListener('keydown', shortcut); clearTimeout(timer) })
function show(next: 'A' | 'B') { if (next !== letter.value && mayLeave()) letter.value = next }

// What it will look like, drawn by the server exactly like the real mail
const look = ref<'desktop' | 'phone'>('desktop')
const dark = ref(false)
const plain = ref(false)
const contact = ref<string | null>(null)
const drawn = ref<{ subject: string; html: string; text: string }>()
const issues = ref<Issue[]>([])
let timer = 0
let turn = 0
async function draw() {
  const mine = ++turn
  try {
    const [seen, found] = await Promise.all([mail ? post<{ subject: string; html: string; text: string }>('/api/m/marketing/designs/preview', { content: content.value, contact: contact.value, dark: dark.value }) : undefined, post<Issue[]>(`/api/m/marketing/designs/issues?mail=${mail}`, content.value)])
    if (mine !== turn) return
    drawn.value = seen
    issues.value = found
  } catch (e) { if (mine === turn) toast((e as Error).message, true) }
}
watch([text, dark, contact, data], () => { clearTimeout(timer); if (data.value) timer = window.setTimeout(draw, 350) }, { immediate: true })

const template = ref<string | null>(null)
async function use(option: { id: string } | null) {
  template.value = null
  if (!option || (content.value.blocks.length && !window.confirm('Replace everything here with the template?'))) return
  await attempt(async () => { content.value = JSON.parse(JSON.stringify((await get<View>(`/api/m/marketing/designs/template/${option.id}`)).content)) as Content })
}
const other = () => attempt(async () => { content.value = JSON.parse(JSON.stringify((await get<View>(`/api/m/marketing/designs/campaign/${id}?letter=${letter.value === 'A' ? 'B' : 'A'}`)).content)) as Content })
const naming = ref(false)
const name = ref('')
const templateForm = useForm()
async function keep() {
  if (!(await templateForm.submit(async () => {
    const made = await post<{ id: string }>('/api/records/marketing.template', { name: name.value })
    await put(`/api/m/marketing/designs/template/${made.id}`, content.value)
  }))) return
  naming.value = false
  toast('Saved as a template')
}
const testing = ref(false)
async function test() {
  if (dirty.value && !(await save())) return
  testing.value = true
  await attempt(() => post(`/api/m/marketing/campaigns/${id}/test`, { letter: letter.value, contact: contact.value }), 'Sent to your own email address')
  testing.value = false
}
const back = computed(() => ({ to: `/r/marketing.${type}/${id}`, title: data.value?.name ?? 'Back' }))
</script>

<template>
  <PageProblem v-if="error" :text="error.message" />
  <template v-else>
    <PageHeader :title="mail ? 'Email' : 'Text on the form page'" :back>
      <UButton v-if="type === 'campaign' && data?.changeable" color="neutral" variant="outline" icon="i-lucide-send" :loading="testing" @click="test">Send me a test</UButton>
      <UButton v-if="type === 'campaign' && can('marketing.template.create')" color="neutral" variant="outline" icon="i-lucide-layout-template" @click="name = data?.name ?? ''; naming = true">Save as template</UButton>
      <UButton v-if="data?.changeable" :disabled="!dirty" :loading="form.busy.value" @click="save">Save</UButton>
    </PageHeader>
    <p v-if="form.problem.value" role="alert" class="panel mb-4 px-4 py-3 text-sm text-bad">{{ form.problem.value }}</p>
    <UAlert v-if="data && !data.changeable" class="mb-4" color="neutral" variant="subtle" icon="i-lucide-lock" description="This mail is planned, was sent, or is not yours to change. You can look at it here." />
    <div v-if="data?.test" class="mb-4 flex flex-wrap items-center gap-2" role="group" aria-label="Version">
      <UButton v-for="l in ['A', 'B'] as const" :key="l" size="sm" :color="letter === l ? 'primary' : 'neutral'" :variant="letter === l ? 'solid' : 'outline'" :aria-pressed="letter === l" @click="show(l)">Version {{ l }}</UButton>
      <UButton v-if="data.changeable && !content.blocks.length" size="sm" color="neutral" variant="ghost" icon="i-lucide-copy" @click="other">Start from version {{ letter === 'A' ? 'B' : 'A' }}</UButton>
    </div>
    <USkeleton v-if="!data" class="h-[32rem] w-full rounded-xl" aria-label="Loading" />
    <div v-else class="grid grid-cols-1 items-start gap-6 lg:grid-cols-[minmax(0,26rem)_minmax(0,1fr)]" :class="!data.changeable && 'lg:grid-cols-1'">
      <div v-if="data.changeable" class="min-w-0 space-y-6">
        <section v-if="mail" class="panel space-y-4 p-4" aria-label="Subject">
          <FormField v-slot="x" label="Subject" help="You can use {first_name|friend}. The word after the line is for people without a name."><input :id="x.id" v-model="content.subject" class="input" maxlength="200" /></FormField>
          <FormField v-slot="x" label="Line beside the subject" help="Many mail programs show it in the list of mails."><input :id="x.id" v-model="content.preview" class="input" maxlength="200" /></FormField>
          <FormField v-if="type === 'campaign' && can('marketing.template.view')" v-slot="x" label="Start from a template"><LinkInput :id="x.id" :key="String(template)" v-model="template" link-to="marketing.template" @picked="use" /></FormField>
        </section>
        <section class="panel p-4" aria-label="Content"><h2 class="mb-3 text-sm font-semibold">Content</h2><BlockList :key="letter" v-model="content.blocks" :mail :issues /></section>
        <section v-if="issues.length" class="panel p-4 text-sm" aria-label="To look at">
          <h2 class="mb-2 font-semibold">To look at</h2>
          <ul class="space-y-2"><li v-for="(x, i) in issues" :key="i" class="flex gap-2"><UIcon :name="x.stop ? 'i-lucide-circle-x' : 'i-lucide-triangle-alert'" class="mt-0.5 size-4 shrink-0" :class="x.stop ? 'text-bad' : 'text-warning'" /><span class="min-w-0 break-words">{{ x.text }}</span></li></ul>
          <p v-if="mail" class="mt-3 text-quiet">Links are checked for how they are written. Press them once in a test mail to see that the page is there.</p>
        </section>
      </div>
      <section class="panel min-w-0 overflow-hidden lg:sticky lg:top-20" aria-label="Preview">
        <div v-if="mail" class="flex flex-wrap items-center gap-2 border-b border-line p-3">
          <div class="flex gap-1" role="group" aria-label="Preview on">
            <UButton v-for="l in ['desktop', 'phone'] as const" :key="l" size="sm" color="neutral" :variant="look === l ? 'soft' : 'ghost'" :icon="l === 'phone' ? 'i-lucide-smartphone' : 'i-lucide-monitor'" :aria-pressed="look === l" @click="look = l">{{ l === 'phone' ? 'Phone' : 'Computer' }}</UButton>
            <UButton size="sm" color="neutral" :variant="dark ? 'soft' : 'ghost'" icon="i-lucide-moon" :aria-pressed="dark" @click="dark = !dark">Dark</UButton>
            <UButton size="sm" color="neutral" :variant="plain ? 'soft' : 'ghost'" icon="i-lucide-text" :aria-pressed="plain" @click="plain = !plain">Only text</UButton>
          </div>
          <div v-if="can('contacts.contact.view')" class="min-w-40 flex-1"><LinkInput v-model="contact" link-to="contacts.contact" name="Preview for this contact" placeholder="Preview for a contact" /></div>
        </div>
        <template v-if="mail">
          <p class="border-b border-line px-4 py-2.5 text-sm break-words"><span class="text-quiet">Subject: </span><span class="font-medium">{{ drawn?.subject }}</span></p>
          <pre v-if="plain" class="max-h-[42rem] overflow-y-auto p-4 font-sans text-sm whitespace-pre-wrap break-words">{{ drawn?.text }}</pre>
          <div v-else class="bg-raised/60"><iframe v-if="drawn" title="Preview of the email" :srcdoc="drawn.html" sandbox="" class="mx-auto block h-[42rem] w-full" :class="look === 'phone' && 'max-w-[375px] border-x border-line'" /></div>
        </template>
        <div v-else class="p-5"><BlocksView :blocks="content.blocks as Block[]" :pictures="data.pictures" /><p v-if="!content.blocks.length" class="text-sm text-quiet">Nothing yet. Add a block to show something above the form.</p></div>
      </section>
    </div>
    <ModalDialog v-if="naming" title="Save as template" @close="naming = false">
      <form class="space-y-4" novalidate @submit.prevent="keep"><TextField v-model="name" label="Name" required maxlength="200" :error="templateForm.fields.value.name" /><p v-if="templateForm.problem.value" role="alert" class="text-sm text-bad">{{ templateForm.problem.value }}</p><UButton type="submit" :loading="templateForm.busy.value">Save</UButton></form>
    </ModalDialog>
  </template>
</template>
