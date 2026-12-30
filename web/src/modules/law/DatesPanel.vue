<script setup lang="ts">
import { computed, ref } from 'vue'
import { post } from '../../core/api'
import { formatDate } from '../../core/format'
import { can } from '../../core/session'
import { useForm } from '../../core/ui/form'
import LawForm from './LawForm.vue'
import { active, STATES, useChoices, words, type MatterProps } from './office'

const props = defineProps<MatterProps>()
const worker = can('law.matter.work')
const { data: rules } = useChoices('law.deadline_rule', can('law.deadline_rule.view'))
const form = useForm()
const kind = ref('DEADLINE')
const fields = computed(() => [
  { key: 'name', label: 'What is due' },
  ...(kind.value === 'DEADLINE' && rules.value?.length ? [{ key: 'ruleId', label: 'Deadline rule', options: rules.value }, { key: 'startsOn', label: 'Starting date', type: 'date' }] : []),
  { key: 'dueOn', label: kind.value === 'HEARING' ? 'Hearing date' : 'Due date', type: 'date' },
  ...(kind.value === 'HEARING' ? [{ key: 'atTime', label: 'Time', type: 'time', required: true }, { key: 'court', label: 'Court' }, { key: 'place', label: 'Place', required: true }, { key: 'people', label: 'People attending' }] : []),
  { key: 'warningDays', label: 'Days of warning', type: 'number' }, { key: 'critical', label: 'Second person must confirm', type: 'checkbox' }, { key: 'shared', label: 'Show on client page', type: 'checkbox' },
])
async function confirm(id: string) { if (await form.submit(() => post(`${props.path}/dates/${id}/confirm`))) await props.refresh() }
</script>

<template>
  <div class="space-y-4">
    <h2 class="font-semibold">Deadlines and hearings</h2>
    <p v-if="!data.dates.length" class="text-quiet">No dates yet.</p>
    <ul v-else class="divide-y divide-line">
      <li v-for="d in data.dates" :key="d.id" class="space-y-2 py-3">
        <div class="flex flex-wrap justify-between gap-2"><b class="wrap-anywhere">{{ d.name }}</b><span :class="d.state === 'OPEN' && (d.dueOn < data.today || d.critical && !d.confirmedAt) ? 'text-warning' : 'text-quiet'">{{ formatDate(d.dueOn) }}{{ d.atTime ? ' · ' + d.atTime.slice(0, 5) : '' }} · {{ STATES[d.state] }}</span></div>
        <p v-if="d.number || d.court || d.place || d.people" class="text-quiet wrap-anywhere">{{ [d.number, d.court, d.place, d.people].filter(Boolean).join(' · ') }}</p>
        <p v-if="d.critical" :class="d.confirmedAt ? 'text-success' : 'text-warning'">{{ d.confirmedAt ? 'Confirmed' : 'Needs a second person' }}</p>
        <p v-if="d.reason" class="text-quiet wrap-anywhere">{{ d.reason }}</p>
        <UButton v-if="d.state === 'OPEN' && d.critical && !d.confirmedAt && d.addedBy !== data.personId && can('law.deadline.confirm')" size="sm" :loading="form.busy.value" @click="confirm(d.id)">Confirm date</UButton>
        <details v-if="d.state === 'OPEN' && worker" class="rounded-md border border-line p-3"><summary class="cursor-pointer">Finish or withdraw</summary>
          <LawForm class="mt-3" label="Save date decision" :fields="[{ key: 'step', label: 'Decision', options: [{ id: 'done', name: 'Done' }, { id: 'withdraw', name: 'Withdraw' }], required: true }, { key: 'reason', label: 'Reason', required: true }]" :save="async (v) => { await post(path + '/dates/' + d.id + '/' + (words(v.step) || 'none'), { reason: words(v.reason) }); await refresh() }" />
        </details>
      </li>
    </ul>
    <p v-if="form.problem.value" class="text-bad" role="alert">{{ form.problem.value }}</p>
    <details v-if="worker && active(record.values.state)" class="rounded-md border border-line p-3">
      <summary class="cursor-pointer font-medium">Add a date</summary>
      <label class="mt-3 block">Kind of date<select v-model="kind" class="input mt-1 w-full"><option value="DEADLINE">Deadline</option><option value="HEARING">Hearing</option></select></label>
      <LawForm :key="kind" class="mt-3" label="Save date" :fields="fields" :initial="{ court: String(record.values.court ?? '') }" :save="async (v) => {
        await post(path + '/dates', { kind, name: words(v.name), ruleId: words(v.ruleId), startsOn: words(v.startsOn), dueOn: words(v.dueOn), atTime: words(v.atTime), court: words(v.court), place: words(v.place), people: words(v.people), warningDays: words(v.warningDays), critical: !!v.critical, shared: !!v.shared }); await refresh()
      }" />
    </details>
  </div>
</template>
