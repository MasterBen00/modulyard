<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get, post, put } from '../../core/api'
import { formatDate } from '../../core/format'
import { can } from '../../core/session'
import { useForm } from '../../core/ui/form'
import LawForm from './LawForm.vue'
import { options, ROLES, split, STATES, useChoices, words, type MatterProps, type Option } from './office'

interface Conflicts { hits: { id: string; name: string; number: string }[]; confidential: number; reason: string | null }
const props = defineProps<MatterProps>()
const c = ref<Conflicts | null>(null)
const form = useForm()
const worker = can('law.matter.work')
const manager = can('law.matter.team')
const state = computed(() => String(props.record.values.state ?? 'ASKED'))
const { data: members } = useQuery({ queryKey: ['law', 'members'], enabled: manager, queryFn: () => get<Option[]>('/api/law/members') })
const { data: contacts } = useChoices('contacts.contact', worker && can('contacts.contact.view'))
const team = ref<string[] | null>(null)
const lawyer = ref<string | null>(null)
const confidential = ref<boolean | null>(null)
const allowedStates = computed(() => options(state.value === 'ASKED' ? { OPEN: 'Open', DECLINED: 'Declined' } : state.value === 'OPEN' ? { WAITING: 'Waiting', CLOSED: 'Closed' } : state.value === 'WAITING' ? { OPEN: 'Open', CLOSED: 'Closed' } : {}))
const checklist = computed(() => [
  { label: 'Scope agreed', checked: props.record.values.scopeChecked },
  { label: 'Identity checked', checked: props.record.values.identityChecked },
  { label: 'Terms agreed', checked: props.record.values.termsChecked },
])
function conflicts() {
  return form.submit(async () => { c.value = await get<Conflicts>(`${props.path}/conflicts`) })
}
async function saveTeam() {
  if (await form.submit(() => put(`${props.path}/team`, {
    lawyerId: lawyer.value ?? props.record.values.lawyerId,
    confidential: confidential.value ?? Boolean(props.record.values.confidential),
    people: team.value ?? props.data.team,
  }))) {
    await props.refresh()
    team.value = null
    lawyer.value = null
    confidential.value = null
  }
}
</script>

<template>
  <div class="space-y-5">
    <div><h2 class="font-semibold">Opening checklist</h2>
      <ul class="mt-2 flex flex-wrap gap-x-4 gap-y-1"><li v-for="item in checklist" :key="item.label" :class="item.checked ? 'text-success' : 'text-warning'">{{ item.label }}<span v-if="!item.checked"> pending</span></li></ul>
      <p v-if="record.values.keptUntil" class="mt-2 text-quiet">Keep until {{ formatDate(String(record.values.keptUntil)) }}</p>
      <p v-else class="mt-2 text-quiet">{{ STATES[state] }}</p>
    </div>
    <section v-if="worker && allowedStates.length" class="space-y-3 border-t border-line pt-4" aria-label="Matter state">
      <LawForm label="Change matter state" :fields="[{ key: 'state', label: 'Move to', options: allowedStates, required: true }, { key: 'keptUntil', label: 'Keep until', type: 'date', help: 'Fill this in when closing.' }]" :save="async (v) => { await post(path + '/state', { state: words(v.state), keptUntil: words(v.keptUntil) }); await refresh() }" />
    </section>
    <section class="space-y-3 border-t border-line pt-4" aria-label="People and companies">
      <h2 class="font-semibold">People and companies</h2>
      <p class="text-quiet">Client: {{ record.labels.clientId }}<template v-if="record.labels.otherId"> · Other side: {{ record.labels.otherId }}</template></p>
      <ul v-if="data.parties.length" class="divide-y divide-line"><li v-for="p in data.parties" :key="p.id" class="py-2 wrap-anywhere"><b>{{ p.name }}</b> · {{ ROLES[p.role] }}<p v-if="p.formerNames.length" class="text-quiet">Former names: {{ p.formerNames.join(', ') }}</p><p v-if="p.email || p.phone" class="text-quiet">{{ [p.email, p.phone].filter(Boolean).join(' · ') }}</p></li></ul>
      <details v-if="worker && allowedStates.length" class="rounded-md border border-line p-3">
        <summary class="cursor-pointer font-medium">Add a person or company</summary>
        <LawForm class="mt-3" label="Add party" :fields="[{ key: 'role', label: 'Role', options: options(ROLES), required: true }, { key: 'contactId', label: 'Existing contact', options: contacts ?? [] }, { key: 'name', label: 'Name', help: 'Fill this in for someone outside your contacts.' }, { key: 'email', label: 'Email', type: 'email' }, { key: 'phone', label: 'Phone', type: 'tel' }, { key: 'formerNames', label: 'Former names', type: 'area', help: 'One name on each line.' }]" :save="async (v) => { await post(path + '/parties', { role: words(v.role), contactId: words(v.contactId), name: words(v.name), email: words(v.email), phone: words(v.phone), formerNames: split(v.formerNames) }); c = null; await refresh() }" />
      </details>
    </section>
    <section v-if="worker" class="space-y-3 border-t border-line pt-4" aria-label="Conflict check">
      <div class="flex flex-wrap items-center gap-3"><h2 class="font-semibold">Conflict check</h2><UButton size="sm" color="neutral" variant="outline" :loading="form.busy.value" @click="conflicts">Check for conflicts</UButton></div>
      <template v-if="c">
        <p v-if="!c.hits.length && !c.confidential" class="text-success">No matches found.</p>
        <ul v-if="c.hits.length" class="space-y-1"><li v-for="hit in c.hits" :key="hit.id"><RouterLink class="link wrap-anywhere" :to="`/r/law.matter/${hit.id}`">{{ hit.number }} · {{ hit.name }}</RouterLink></li></ul>
        <p v-if="c.confidential" class="text-warning">{{ c.confidential }} {{ c.confidential === 1 ? 'match' : 'matches' }} in matters you cannot see.</p>
        <p v-if="c.reason" class="text-success wrap-anywhere">Cleared: {{ c.reason }}</p>
        <LawForm v-else-if="can('law.conflict.review') && (c.hits.length || c.confidential)" label="Clear these matches" :fields="[{ key: 'reason', label: 'Why there is no conflict', type: 'area', required: true }]" :save="async (v) => { await post(path + '/conflicts', { reason: words(v.reason) }); await conflicts() }" />
      </template>
    </section>
    <details v-if="manager && members" class="rounded-md border border-line p-3">
      <summary class="cursor-pointer font-medium">Matter team</summary>
      <form class="mt-3 space-y-3" @submit.prevent="saveTeam">
        <label class="block">Responsible lawyer <select class="input mt-1 w-full" :value="lawyer ?? record.values.lawyerId" @change="lawyer = ($event.target as HTMLSelectElement).value"><option v-for="m in members" :key="m.id" :value="m.id">{{ m.name }}</option></select></label>
        <p v-if="form.fields.value.lawyerId" class="text-bad">{{ form.fields.value.lawyerId }}</p>
        <fieldset><legend class="mb-1 font-medium">Team members</legend><label v-for="m in members" :key="m.id" class="flex min-h-8 items-center gap-2">
          <input type="checkbox" :checked="(team ?? data.team).includes(m.id)" @change="team = ($event.target as HTMLInputElement).checked ? [...(team ?? data.team), m.id] : (team ?? data.team).filter((id) => id !== m.id)">{{ m.name }}</label></fieldset>
        <p v-if="form.fields.value.people" class="text-bad">{{ form.fields.value.people }}</p>
        <label class="flex items-center gap-2"><input type="checkbox" :checked="confidential ?? Boolean(record.values.confidential)" @change="confidential = ($event.target as HTMLInputElement).checked">Confidential matter</label>
        <UButton type="submit" :loading="form.busy.value">Save team</UButton>
      </form>
    </details>
    <p v-if="form.problem.value && !Object.keys(form.fields.value).length" class="text-bad" role="alert">{{ form.problem.value }}</p>
  </div>
</template>
