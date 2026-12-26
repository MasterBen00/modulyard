<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref, watch } from 'vue'
import { get, post, put, remove } from '../../core/api'
import type { Rec, RecordType } from '../../core/records/types'
import { today } from '../../core/format'
import { useForm } from '../../core/ui/form'
import { attempt, toast } from '../../core/ui/toast'

/** Who has a place, and who came. */
const props = defineProps<{ type: RecordType; record: Rec }>()
interface Person { enrolment: string; learner: string; state: 'BOOKED' | 'CAME' | 'MISSED' }
const at = `/api/m/learning/sessions/${props.record.id}`
const client = useQueryClient()
const queryKey = ['learning-session', props.record.id]
const { data, error } = useQuery({ queryKey: [...queryKey, computed(() => props.record.version)], queryFn: () => get<{ people: Person[]; others: { enrolment: string; learner: string }[]; started: boolean }>(at) })
const refresh = () => Promise.all([client.invalidateQueries({ queryKey }), client.invalidateQueries({ queryKey: ['record', 'learning.session', props.record.id] }), client.invalidateQueries({ queryKey: ['list'] })])
const canEdit = computed(() => props.type.canEdit && props.record.values.state === 'PLANNED' && !props.record.archived)
const isDay = computed(() => String(props.record.values.date) <= today())
const states = ref<Record<string, Person['state']>>({})
watch(data, (d) => { states.value = Object.fromEntries(d?.people.map((p) => [p.enrolment, p.state]) ?? []) }, { immediate: true })
const dirty = computed(() => data.value?.people.some((p) => states.value[p.enrolment] !== p.state))
const form = useForm()
async function save() {
  if (!(await form.submit(() => put(`${at}/attendance`, { people: states.value })))) return
  toast('Saved')
  await refresh()
}
const all = () => { for (const p of data.value!.people) if (states.value[p.enrolment] === 'BOOKED') states.value[p.enrolment] = 'CAME' }
const adding = ref('')
async function add() {
  if (await attempt(() => post(`${at}/people/${adding.value}`), 'Added')) adding.value = ''
  await refresh()
}
async function drop(p: Person) { if (await attempt(() => remove(`${at}/people/${p.enrolment}`), `${p.learner} has no place any more`)) await refresh() }
</script>

<template>
  <section class="panel space-y-3 p-4 text-sm" aria-label="People">
    <div class="flex items-baseline justify-between gap-3"><h2 class="font-semibold">People</h2><span class="text-quiet tabular-nums">{{ data?.people.length ?? 0 }} of {{ record.values.places }} places</span></div>
    <p v-if="error" role="alert" class="text-bad">{{ error.message }}</p>
    <USkeleton v-else-if="!data" class="h-16 w-full" aria-label="Loading" />
    <template v-else>
      <ul v-if="data.people.length" class="divide-y divide-line">
        <li v-for="p in data.people" :key="p.enrolment" class="flex flex-wrap items-center justify-between gap-2 py-2">
          <RouterLink :to="`/r/learning.enrolment/${p.enrolment}`" class="min-w-0 break-words hover:underline">{{ p.learner }}</RouterLink>
          <select v-if="canEdit && isDay" v-model="states[p.enrolment]" class="input w-auto" :aria-label="`Did ${p.learner} come?`"><option value="BOOKED">Not said yet</option><option value="CAME">Came</option><option value="MISSED">Did not come</option></select>
          <UButton v-else-if="canEdit && p.state === 'BOOKED'" size="xs" color="neutral" variant="ghost" icon="i-lucide-x" :aria-label="`Take the place of ${p.learner} back`" @click="drop(p)" />
        </li>
      </ul>
      <p v-else class="text-quiet">Nobody has a place yet.</p>
      <template v-if="canEdit && isDay && data.people.length">
        <p v-if="form.problem.value" role="alert" class="text-bad">{{ form.problem.value }}</p>
        <div class="flex flex-wrap gap-2"><UButton :disabled="!dirty" :loading="form.busy.value" @click="save">Save attendance</UButton><UButton color="neutral" variant="outline" @click="all">Everybody came</UButton></div>
      </template>
      <p v-else-if="canEdit && data.people.length" class="text-quiet">Say who came on the day itself.</p>
      <form v-if="canEdit && data.others.length" class="flex gap-2 border-t border-line pt-3" @submit.prevent="add"><select v-model="adding" class="input min-w-0" aria-label="Give a place to"><option value="" disabled>Give a place to</option><option v-for="o in data.others" :key="o.enrolment" :value="o.enrolment">{{ o.learner }}</option></select><UButton type="submit" color="neutral" variant="outline" :disabled="!adding">Add</UButton></form>
    </template>
  </section>
</template>
