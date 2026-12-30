<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get, post, put } from '../../core/api'
import { formatDate, today } from '../../core/format'
import { newWith, type Rec, type RecordType } from '../../core/records/types'
import { can } from '../../core/session'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { attempt, toast } from '../../core/ui/toast'
import DetailsPanel from './DetailsPanel.vue'
import { days, plus, useRefresh, type Balance, type Step } from './hr'

const props = defineProps<{ type: RecordType; record: Rec }>()
const refresh = useRefresh()
const base = `/api/hr/people/${props.record.id}`
const mayLeave = can('hr.leave_entry.view')
const maySteps = can('hr.step.view')
const { data: balances } = useQuery({ queryKey: ['hr', 'balances', props.record.id], queryFn: () => get<Balance[]>(`${base}/balances`), enabled: mayLeave })
const { data: steps } = useQuery({ queryKey: ['hr', 'steps', props.record.id], queryFn: () => get<Step[]>(`${base}/steps`), enabled: maySteps })
const kinds = [['PERSONAL', 'personal'], ['IDENTITY', 'identity'], ['BANK', 'bank']].filter(([, p]) => can(`hr.${p}.view`)).map(([kind, p]) => ({ kind: kind!, edit: can(`hr.${p}.edit`) }))
const withThem = (type: string) => newWith(type, { employeeId: props.record.id }, { employeeId: props.record.values.name as string })
const links = computed(() => [
  can('hr.attendance.view') && { title: 'Working time', icon: 'i-lucide-clock', to: `/hr/time/${props.record.id}` },
  can('hr.job.create') && { title: 'Transfer or promote', icon: 'i-lucide-route', to: withThem('hr.job') },
  can('hr.contract.create') && { title: 'Add a contract', icon: 'i-lucide-file-signature', to: withThem('hr.contract') },
  can('hr.document.create') && { title: 'Add a document', icon: 'i-lucide-file-badge', to: withThem('hr.document') },
].filter((l) => !!l))
async function tick(step: Step) { if (await attempt(() => put(`/api/hr/steps/${step.id}/done`, { done: !step.done }))) await refresh() }
async function startJoining() { if (await attempt(async () => { const { added } = await post<{ added: number }>(`${base}/joining-list`); toast(added ? `${added} steps added` : 'There is nothing to add. Make a joining list under "Joining and leaving lists".', !added) })) await refresh() }

const dialog = ref<'leave' | 'back' | null>(null)
const form = useForm()
const values = ref({ on: today(), reason: '', checklist: true, endSignIn: true })
function open(kind: 'leave' | 'back') {
  values.value = { on: kind === 'back' ? plus((props.record.values.leftOn as string) ?? today(), 1) : today(), reason: '', checklist: true, endSignIn: true }
  form.problem.value = ''
  form.fields.value = {}
  dialog.value = kind
}
async function send() {
  const leaving = dialog.value === 'leave'
  if (!(await form.submit(() => post(`${base}/${leaving ? 'leaves' : 'comes-back'}`, leaving ? { ...values.value, reason: values.value.reason || null } : { on: values.value.on })))) return
  toast('Saved')
  dialog.value = null
  await refresh()
}
</script>

<template>
  <section class="panel space-y-1 p-3 text-sm" aria-label="Actions">
    <UButton v-for="l in links" :key="l.title" color="neutral" variant="ghost" class="w-full" :icon="l.icon" :to="l.to">{{ l.title }}</UButton>
    <UButton v-if="type.canEdit && !record.values.leftOn" class="w-full" color="neutral" variant="ghost" icon="i-lucide-door-open" @click="open('leave')">Leaves the company</UButton>
    <UButton v-else-if="type.canEdit" class="w-full" color="neutral" variant="ghost" icon="i-lucide-undo-2" @click="open('back')">Comes back</UButton>
  </section>
  <section v-if="balances" class="panel p-5 text-sm" aria-label="Leave">
    <div class="flex items-center justify-between gap-2"><h2 class="font-semibold">Leave</h2><UButton v-if="can('hr.leave_entry.create')" size="sm" color="neutral" variant="outline" icon="i-lucide-plus" :to="withThem('hr.leave_entry')">Add days</UButton></div>
    <p v-if="!balances.length" class="mt-3 text-quiet">No kinds of leave yet.</p>
    <ul class="mt-3 divide-y divide-line"><li v-for="b in balances" :key="b.typeId" class="py-2 last:pb-0"><span class="flex justify-between gap-3 font-medium"><span class="min-w-0 break-words">{{ b.name }}</span><span class="shrink-0 tabular-nums">{{ days(b.balance) }}</span></span><span class="block text-quiet tabular-nums">Earned {{ Number(b.earned) }}, used {{ Number(b.used) }}, expired {{ Number(b.expired) }}</span></li></ul>
  </section>
  <section v-if="steps" class="panel p-5 text-sm" aria-label="Joining and leaving">
    <div class="flex items-center justify-between gap-2"><h2 class="font-semibold">Joining and leaving</h2><UButton v-if="can('hr.step.create')" size="sm" color="neutral" variant="outline" @click="startJoining">Start joining list</UButton></div>
    <p v-if="!steps.length" class="mt-3 text-quiet">No steps.</p>
    <ul class="mt-3 space-y-2.5"><li v-for="s in steps" :key="s.id"><label class="flex items-start gap-2.5"><input type="checkbox" class="mt-0.5" :checked="s.done" :disabled="!s.mine && !can('hr.step.edit')" @change="tick(s)" /><span class="min-w-0"><span class="block break-words" :class="s.done && 'text-quiet line-through'">{{ s.name }}</span><span class="block text-quiet">{{ s.assignee ?? 'Nobody' }}, by {{ formatDate(s.dueOn) }}</span></span></label></li></ul>
  </section>
  <DetailsPanel v-if="kinds.length" :base :kinds :looks="can('hr.private_log.view') ? `${base}/looks` : undefined" />
  <ModalDialog v-if="dialog" :title="dialog === 'leave' ? 'Leaves the company' : 'Comes back'" @close="dialog = null">
    <form class="space-y-4" novalidate @submit.prevent="send">
      <TextField v-model="values.on" :label="dialog === 'leave' ? 'Last day' : 'First day again'" type="date" :error="form.fields.value.on" />
      <template v-if="dialog === 'leave'">
        <FormField v-slot="x" label="Why" :error="form.fields.value.reason"><textarea :id="x.id" v-model="values.reason" class="input min-h-20" /></FormField>
        <label class="flex items-center gap-2.5 text-sm font-medium"><input v-model="values.checklist" type="checkbox" />Start the leaving list</label>
        <label v-if="record.values.userId" class="flex items-center gap-2.5 text-sm font-medium"><input v-model="values.endSignIn" type="checkbox" />End their sign-in after the last day</label>
        <p class="text-sm text-quiet">The contract ends on this day, and leave after it is taken back.</p>
      </template>
      <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
      <UButton type="submit" :loading="form.busy.value">Save</UButton>
    </form>
  </ModalDialog>
</template>
