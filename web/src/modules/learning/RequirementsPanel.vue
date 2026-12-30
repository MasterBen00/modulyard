<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get, post } from '../../core/api'
import { formatDate, today } from '../../core/format'
import { can, me } from '../../core/session'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import { attempt, toast } from '../../core/ui/toast'
import { requirementStatus, type RequirementStatus } from './requirements'

interface Issue {
  id: string; role: string; version: number; issued: string; due: string; renewDays: number | null
  outstanding: number; complete: number; exempt: number
}
interface Person {
  user: string; name: string; enrolment: string; state: RequirementStatus; completed: string | null; renewal: string | null
  reason: string | null; exemptBy: string | null; exemptOn: string | null
}
const props = defineProps<{ course: string; version: number; editable: boolean }>()
const path = computed(() => `/api/m/learning/courses/${props.course}/requirements`)
const { data, error, refetch } = useQuery({
  queryKey: computed(() => ['learning-requirements', props.course]),
  queryFn: () => get<{ roles: { id: string; name: string }[]; issues: Issue[] }>(path.value),
  retry: false,
})
const selected = ref('')
const { data: people, error: evidenceError, refetch: evidence } = useQuery({
  queryKey: computed(() => ['learning-requirements', props.course, selected.value]),
  queryFn: () => get<Person[]>(`${path.value}/${selected.value}`),
  enabled: computed(() => Boolean(selected.value)),
  retry: false,
})
const role = ref('')
const due = ref(today())
const renewDays = ref('')
const busy = ref(false)
const exempt = ref<Person | null>(null)
const reason = ref('')
const issuing = computed(() => props.editable && can('learning.requirements.issue') && can('learning.enrolment.create'))
const mayExempt = (p: Person) => props.editable && can('learning.requirements.exempt') && p.user !== me.value?.userId
  && ['OUTSTANDING', 'OVERDUE'].includes(p.state)

async function publish() {
  busy.value = true
  await attempt(async () => {
    const issue = await post<{ id: string }>(path.value, { role: role.value, version: props.version, due: due.value, renewDays: renewDays.value === '' ? null : Number(renewDays.value) })
    await refetch()
    selected.value = issue.id
    toast('Requirement published')
  })
  busy.value = false
}

async function approve(person: Person) {
  busy.value = true
  await attempt(async () => {
    await post(`${path.value}/${selected.value}/people/${person.user}/exempt`, { reason: reason.value })
    exempt.value = null
    await Promise.all([refetch(), evidence()])
    toast('Exemption recorded')
  })
  busy.value = false
}
</script>

<template>
  <section class="panel space-y-3 p-4 text-sm" aria-label="Mandatory learning">
    <h2 class="font-semibold">Mandatory learning</h2>
    <p v-if="error" role="alert" class="text-bad">{{ error.message }}</p>
    <form v-if="issuing && data?.roles.length" class="flex flex-wrap items-end gap-3" @submit.prevent="publish">
      <label class="grid gap-1">Staff role <select v-model="role" class="rounded-md border border-edge bg-raised px-2 py-1.5" required :disabled="busy"><option value="" disabled>Choose a role</option><option v-for="r in data.roles" :key="r.id" :value="r.id">{{ r.name }}</option></select></label>
      <label class="grid gap-1">Deadline <UInput v-model="due" type="date" :min="today()" required :disabled="busy" /></label>
      <label class="grid gap-1">Renew after (days) <UInput v-model="renewDays" type="number" min="1" max="3650" :disabled="busy" /></label>
      <UButton type="submit" :loading="busy">Publish requirement for version {{ version }}</UButton>
    </form>
    <ul v-if="data?.issues.length" class="divide-y divide-line border-y border-line">
      <li v-for="issue in data.issues" :key="issue.id" class="space-y-2 py-3">
        <button type="button" class="link text-left font-medium" :aria-expanded="selected === issue.id" @click="selected = selected === issue.id ? '' : issue.id">{{ issue.role }} · Version {{ issue.version }}</button>
        <p class="text-quiet">Due {{ formatDate(issue.due) }} · {{ issue.outstanding }} outstanding · {{ issue.complete }} complete · {{ issue.exempt }} exempt</p>
        <template v-if="selected === issue.id">
          <p v-if="evidenceError" role="alert" class="text-bad">{{ evidenceError.message }}</p>
          <ul v-else-if="people" class="space-y-1 rounded-lg bg-raised p-3" aria-label="Learner evidence">
            <li v-for="person in people" :key="person.user" class="flex flex-wrap items-start justify-between gap-x-4 gap-y-1">
              <div class="min-w-0 break-words">
                <RouterLink v-if="can('learning.enrolment.view')" class="link" :to="`/r/learning.enrolment/${person.enrolment}`">{{ person.name }}</RouterLink>
                <span v-else>{{ person.name }}</span> · {{ requirementStatus[person.state] }}
                <p v-if="person.reason" class="text-quiet">{{ person.reason }} · {{ person.exemptBy }}, {{ formatDate(person.exemptOn) }}</p>
                <p v-if="person.completed" class="text-quiet">Completed {{ formatDate(person.completed) }}<template v-if="person.renewal"> · Renew by {{ formatDate(person.renewal) }}</template></p>
              </div>
              <UButton v-if="mayExempt(person)" color="neutral" variant="ghost" size="xs" @click="reason = ''; exempt = person">Record exemption</UButton>
            </li>
          </ul>
        </template>
      </li>
    </ul>
    <p v-else-if="data" class="text-quiet">No requirements have been published for this course.</p>
    <ModalDialog v-if="exempt" :title="`Exemption for ${exempt.name}`" @close="exempt = null">
      <form class="space-y-3" @submit.prevent="approve(exempt!)">
        <label class="grid gap-1">Reason <UTextarea v-model="reason" required maxlength="1000" /></label>
        <UButton type="submit" :loading="busy" :disabled="!reason.trim()">Approve exemption</UButton>
      </form>
    </ModalDialog>
  </section>
</template>
