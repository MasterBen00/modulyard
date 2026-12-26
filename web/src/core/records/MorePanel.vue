<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get, post } from '../api'
import { formatMoment } from '../format'
import { useForm } from '../ui/form'
import ModalDialog from '../ui/ModalDialog.vue'
import { toast } from '../ui/toast'
import type { Rec, RecordType } from './types'
import { differences, type Look } from './versions'

/** Who has to approve this, and how it looked before. Shows nothing for records without either. */
const props = defineProps<{ type: RecordType; record: Rec }>()
const emit = defineEmits<{ changed: [] }>()
interface Approval { id: string; approver: string; state: 'LATER' | 'WAITING' | 'APPROVED' | 'REFUSED'; decidedBy: string | null; at: string; note: string | null; canDecide: boolean }
interface Version { number: number; person: string | null; at: string }
const client = useQueryClient()
const base = computed(() => `/api/records/${props.type.key}/${props.record.id}`)
const { data } = useQuery({ queryKey: computed(() => ['side', props.type.key, props.record.id, 'more', props.record.version]), queryFn: () => get<{ approvals: Approval[]; versions: Version[] }>(`${base.value}/more`) })
const form = useForm()
const note = ref('')
async function decide(id: string, approve: boolean) {
  if (!(await form.submit(() => post(`/api/approvals/${id}`, { approve, note: note.value })))) return
  toast(approve ? 'Approved' : 'Sent back')
  note.value = ''
  await client.invalidateQueries({ queryKey: ['my-approvals'] })
  emit('changed')
}
const looking = ref<{ version: Version; look: Look } | null>(null)
const look = async (version: Version) => (looking.value = { version, look: await get<Look>(`${base.value}/versions/${version.number}`) })
const changes = computed(() => (looking.value ? differences(props.type, looking.value.look, props.record) : []))
const states = { LATER: 'is asked after that', WAITING: 'has to approve this', APPROVED: 'approved', REFUSED: 'did not approve' }
</script>

<template>
  <section v-if="data?.approvals.length" class="panel p-4 text-sm" aria-label="Approval">
    <h2 class="mb-3 font-semibold">Approval</h2>
    <ul class="space-y-4">
      <li v-for="a in data.approvals" :key="a.id">
        <p class="flex items-start gap-2"><UIcon :name="{ LATER: 'i-lucide-circle-dashed', WAITING: 'i-lucide-hourglass', APPROVED: 'i-lucide-circle-check', REFUSED: 'i-lucide-circle-x' }[a.state]" class="mt-0.5 size-4 shrink-0" :class="a.state === 'APPROVED' ? 'text-brand' : a.state === 'REFUSED' ? 'text-bad' : 'text-quiet'" /><span><span class="font-medium">{{ a.decidedBy ?? a.approver }}</span> {{ states[a.state] }}<span v-if="a.state !== 'LATER'" class="text-quiet">, {{ a.state === 'WAITING' ? 'asked ' : '' }}{{ formatMoment(a.at) }}</span></span></p>
        <p v-if="a.note" class="mt-1 pl-6 whitespace-pre-wrap break-words">{{ a.note }}</p>
        <form v-if="a.canDecide" class="mt-3 space-y-2" @submit.prevent="decide(a.id, true)">
          <textarea v-model="note" class="input min-h-16" aria-label="Note" placeholder="A note, needed when you say no" />
          <p v-if="form.problem.value" role="alert" class="text-bad">{{ form.fields.value.note ?? form.problem.value }}</p>
          <div class="flex gap-2"><UButton type="submit" icon="i-lucide-check" :disabled="form.busy.value">Approve</UButton><UButton color="neutral" variant="outline" :disabled="form.busy.value" @click="decide(a.id, false)">Send back</UButton></div>
        </form>
      </li>
    </ul>
  </section>
  <section v-if="data?.versions.length" class="panel p-4 text-sm" aria-label="Versions">
    <h2 class="mb-2 font-semibold">Versions</h2>
    <ul class="space-y-1"><li v-for="v in data.versions" :key="v.number"><button type="button" class="link" @click="look(v)">Version {{ v.number }}</button> <span class="text-quiet">{{ v.person ?? 'The system' }}, {{ formatMoment(v.at) }}</span></li></ul>
    <ModalDialog v-if="looking" wide :title="`Version ${looking.version.number} and now`" @close="looking = null">
      <p v-if="!changes.length" class="text-sm">Nothing is different.</p>
      <div v-else class="overflow-x-auto"><table class="table"><thead><tr><th scope="col">Field</th><th scope="col">Version {{ looking.version.number }}</th><th scope="col">Now</th></tr></thead>
        <tbody><tr v-for="(c, i) in changes" :key="i" class="align-top"><th scope="row" class="text-left font-medium">{{ c.field }}</th><td class="min-w-40 break-words" :class="!c.before && 'text-quiet'">{{ c.before || 'Empty' }}</td><td class="min-w-40 break-words" :class="!c.now && 'text-quiet'">{{ c.now || 'Empty' }}</td></tr></tbody></table></div>
    </ModalDialog>
  </section>
</template>
