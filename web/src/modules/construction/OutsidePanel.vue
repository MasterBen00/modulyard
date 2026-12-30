<script setup lang="ts">
import { useQueryClient } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { post } from '../../core/api'
import { formatDate, formatMoment, formatMoney } from '../../core/format'
import { newWith, type Rec, type RecordType } from '../../core/records/types'
import { can } from '../../core/session'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import PhotoButton from '../../core/ui/PhotoButton.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'
import PageAddress from './PageAddress.vue'
import { WORDS } from './kit'

/** Beside a question, a variation or a defect: how far it is, the answer that came by phone, and the page of whoever is outside. */
const props = defineProps<{ type: RecordType; record: Rec }>()
const client = useQueryClient()
const kind = props.type.key.slice('construction.'.length) as 'question' | 'variation' | 'defect'
const path = `/api/construction/${kind}s/${props.record.id}`
const v = computed(() => props.record.values)
const state = computed(() => String(v.value.state))
const sent = computed(() => (kind === 'defect' ? v.value.toldAt : v.value.sentAt) as string | null)
const form = useForm()
const dialog = ref<'' | 'answer' | 'yes' | 'no' | 'fixed'>('')
const by = ref('')
const text = ref('')
const days = ref('')
const cost = ref(false)
const photo = ref<File | null>(null)
const show = (d: typeof dialog.value) => { form.problem.value = ''; form.fields.value = {}; by.value = props.record.labels.contactId ?? ''; text.value = ''; photo.value = null; dialog.value = d }
async function save() {
  const work = () => {
    if (dialog.value === 'answer') return post(`${path}/answer`, { text: text.value, by: by.value, extraDays: Number(days.value) || null, changesCost: cost.value })
    if (dialog.value !== 'fixed') return post(`${path}/${dialog.value}`, { by: by.value, why: text.value })
    const body = new FormData()
    if (text.value) body.append('note', text.value)
    if (photo.value) body.append('file', photo.value)
    return post(`${path}/fixed`, body)
  }
  if (!(await form.submit(work))) return
  toast('Saved')
  dialog.value = ''
  await Promise.all(['record', 'list', 'side', 'construction'].map((k) => client.invalidateQueries({ queryKey: [k] })))
}
const variation = computed(() => newWith('construction.variation', { projectId: v.value.projectId, questionId: props.record.id, name: v.value.name, reason: 'DESIGN', days: v.value.extraDays ?? 0 }, { projectId: props.record.labels.projectId ?? '', questionId: String(v.value.number) }))
const titles = { answer: 'What is the answer?', yes: 'The client agrees', no: 'The client refuses', fixed: 'It is repaired' }
</script>

<template>
  <section class="panel space-y-3 p-4 text-sm" aria-label="How far it is">
    <h2 class="font-semibold">{{ WORDS[state] }}</h2>
    <p v-if="sent" class="text-quiet">Sent {{ formatMoment(sent) }}</p>
    <p v-if="v.answeredBy" class="text-quiet">Answered by {{ v.answeredBy }}, {{ formatMoment(v.answeredAt as string) }}<template v-if="v.refusedWhy">. {{ v.refusedWhy }}</template></p>
    <p v-if="kind === 'question' && state === 'ANSWERED' && (v.extraDays || v.changesCost)" class="rounded-md bg-warning/10 p-3">{{ [v.extraDays ? `It takes ${v.extraDays} days longer` : '', v.changesCost ? 'it changes the cost' : ''].filter(Boolean).join(', and ') }}. Write a variation, so the client agrees before you build it.</p>
    <p v-if="kind === 'variation' && v.total !== undefined">The price changes by <span class="font-semibold">{{ formatMoney(v.total as string) }}</span>{{ Number(v.days) ? `, and the end by ${v.days} days` : '' }}.</p>
    <p v-if="kind === 'defect' && v.dueOn && state === 'OPEN'">Has to be good until {{ formatDate(v.dueOn as string) }}.</p>
    <p v-if="kind === 'defect' && v.photo || v.fixedPhoto" class="grid grid-cols-2 gap-2"><a v-for="[file, title] in ([[v.photo, 'Before'], [v.fixedPhoto, 'After']] as [string, string][]).filter(([f]) => f)" :key="title" :href="`/api/files/${file}?preview=true`" target="_blank" rel="noopener"><img :src="`/api/files/${file}?preview=true`" :alt="title" class="aspect-square w-full rounded-md object-cover" loading="lazy"><span class="text-xs text-quiet">{{ title }}</span></a></p>
    <div v-if="!record.archived" class="flex flex-wrap gap-2">
      <template v-if="type.canEdit"><UButton v-if="kind === 'question' && ['DRAFT', 'SENT'].includes(state)" size="sm" color="neutral" variant="outline" icon="i-lucide-message-square-reply" @click="show('answer')">Write down the answer</UButton>
        <template v-if="kind === 'variation' && ['DRAFT', 'SENT'].includes(state)"><UButton size="sm" color="neutral" variant="outline" icon="i-lucide-thumbs-up" @click="show('yes')">Client agrees</UButton><UButton size="sm" color="neutral" variant="outline" icon="i-lucide-thumbs-down" @click="show('no')">Client refuses</UButton></template>
        <UButton v-if="kind === 'defect' && state === 'OPEN'" size="sm" color="neutral" variant="outline" icon="i-lucide-wrench" @click="show('fixed')">It is repaired</UButton></template>
      <UButton v-if="kind === 'question' && ['ANSWERED', 'CLOSED'].includes(state) && can('construction.variation.create')" size="sm" color="neutral" variant="outline" icon="i-lucide-file-diff" :to="variation">Write a variation</UButton>
      <UButton v-if="v.drawingId && can('construction.drawing.view')" size="sm" color="neutral" variant="outline" icon="i-lucide-ruler" :to="`/construction/drawing/${v.drawingId}`">On the drawing</UButton>
      <UButton v-if="v.projectId" size="sm" color="neutral" variant="ghost" icon="i-lucide-construction" :to="`/construction/site/${v.projectId}`">The site</UButton>
    </div>
    <PageAddress v-if="sent" :kind="kind" :id="record.id" :can-edit="type.canEdit" />
  </section>
  <ModalDialog v-if="dialog" :title="titles[dialog]" @close="dialog = ''">
    <form class="space-y-4 text-sm" novalidate @submit.prevent="save">
      <div v-if="dialog !== 'yes'"><label :for="`${record.id}-text`" class="mb-1.5 block font-medium">{{ dialog === 'answer' ? 'Answer' : dialog === 'no' ? 'Why?' : 'What was repaired?' }}</label><textarea :id="`${record.id}-text`" v-model="text" class="input min-h-24" maxlength="4000" /><p v-if="form.fields.value.text" class="mt-1 text-bad">{{ form.fields.value.text }}</p></div>
      <TextField v-if="dialog !== 'fixed'" v-model="by" label="Who said it?" required maxlength="200" :error="form.fields.value.by" />
      <template v-if="dialog === 'answer'"><TextField v-model="days" label="Takes how many days longer?" inputmode="numeric" :error="form.fields.value.extraDays" /><label class="flex items-center gap-2"><input v-model="cost" type="checkbox">It changes the cost</label></template>
      <p v-if="dialog === 'fixed'" class="flex items-center gap-3"><PhotoButton label="Photo" @photos="photo = $event[0] ?? null" /><span v-if="photo" class="break-all text-quiet">{{ photo.name }}</span></p>
      <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-bad">{{ form.problem.value }}</p>
      <div class="flex justify-end"><UButton type="submit" :loading="form.busy.value">Save</UButton></div>
    </form>
  </ModalDialog>
</template>
