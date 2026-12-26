<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get, post } from '../../core/api'
import { formatDate } from '../../core/format'
import LinkInput from '../../core/records/LinkInput.vue'
import type { Rec, RecordType } from '../../core/records/types'
import { can } from '../../core/session'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import { useForm } from '../../core/ui/form'
import { attempt, toast } from '../../core/ui/toast'
import { useRefresh } from './refresh'

/** Emails that follow each other until the person replies. */
const props = defineProps<{ type: RecordType; record: Rec }>()
interface FollowUp { id: string; name: string; state: 'RUNNING' | 'DONE' | 'STOPPED'; reason: string | null; sent: number; steps: number; nextOn: string | null; person: string; startedAt: string }
const refresh = useRefresh()
const { data } = useQuery({ queryKey: computed(() => ['crm', 'follow-ups', props.record.id, props.record.version]), queryFn: () => get<FollowUp[]>(`/api/m/crm/follow-ups/${props.type.key}/${props.record.id}`) })
const running = computed(() => data.value?.some((f) => f.state === 'RUNNING'))
const open = computed(() => ['NEW', 'WORKING', 'OPEN'].includes(props.record.values.state as string) && !props.record.archived)
const mayStart = computed(() => can('crm.email.send') && can('crm.sequence.view') && props.type.canEdit && open.value)
const choosing = ref(false)
const sequence = ref<string | null>(null)
const form = useForm()
async function start() {
  if (!(await form.submit(() => post('/api/m/crm/follow-ups', { type: props.type.key, id: props.record.id, sequenceId: sequence.value })))) return
  toast('Started')
  choosing.value = false
  await refresh()
}
async function stop(id: string) { if (await attempt(() => post(`/api/m/crm/follow-ups/${id}/stop`), 'Stopped')) await refresh() }
</script>

<template>
  <section v-if="data && (data.length || mayStart)" class="panel p-4 text-sm" aria-label="Follow-up emails">
    <div class="flex items-center justify-between gap-2">
      <h2 class="font-semibold">Follow-up emails</h2>
      <UButton v-if="mayStart && !running" size="sm" color="neutral" variant="outline" icon="i-lucide-mails" @click="choosing = true">Start</UButton>
    </div>
    <p v-if="!data.length" class="mt-2 text-quiet">Emails that go out by themselves, some days apart, until the person replies.</p>
    <ul v-else class="mt-2 divide-y divide-line">
      <li v-for="f in data" :key="f.id" class="py-2 last:pb-0">
        <div class="flex items-center justify-between gap-2"><span class="min-w-0 font-medium break-words">{{ f.name }}</span><UButton v-if="f.state === 'RUNNING' && type.canEdit && can('crm.email.send')" size="xs" color="neutral" variant="ghost" @click="stop(f.id)">Stop</UButton></div>
        <p class="text-quiet">{{ f.sent }} of {{ f.steps }} sent. {{ f.state === 'RUNNING' ? `The next goes out on ${formatDate(f.nextOn!)}.` : f.state === 'DONE' ? 'All went out.' : `${f.reason}.` }}</p>
      </li>
    </ul>
    <ModalDialog v-if="choosing" title="Start follow-up emails" @close="choosing = false">
      <form class="space-y-4" novalidate @submit.prevent="start">
        <FormField v-slot="x" label="Sequence" required :error="form.fields.value.sequenceId" help="The emails end when the person replies, when this is closed, or when you stop them."><LinkInput :id="x.id" v-model="sequence" link-to="crm.sequence" /></FormField>
        <p v-if="form.problem.value && !form.fields.value.sequenceId" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
        <UButton type="submit" :loading="form.busy.value">Start</UButton>
      </form>
    </ModalDialog>
  </section>
</template>
