<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { useRouter } from 'vue-router'
import { get, post } from '../../core/api'
import type { Rec, RecordType } from '../../core/records/types'
import { can } from '../../core/session'
import FormField from '../../core/ui/FormField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'
import type { Klass, Year } from './kit'

const props = defineProps<{ type: RecordType; record: Rec }>()
const router = useRouter()
const client = useQueryClient()
const open = computed(() => ['NEW', 'INVITED', 'WAITING', 'OFFERED', 'ACCEPTED'].includes(String(props.record.values.state)) && !props.record.archived)
const may = computed(() => open.value && can('school.student.edit') && can('school.application.edit'))
const { data: years } = useQuery({ queryKey: ['school', 'years'], queryFn: () => get<Year[]>('/api/school/years'), enabled: may })
const idOf = (x: unknown) => (x && typeof x === 'object' ? String((x as { id: string }).id) : x ? String(x) : '')
const year = computed(() => idOf(props.record.values.yearId) || years.value?.find((y) => y.now)?.id || '')
const { data: classes } = useQuery({ queryKey: computed(() => ['school', 'classes', year.value]), queryFn: () => get<Klass[]>(`/api/school/classes?year=${year.value}`), enabled: computed(() => may.value && !!year.value) })
const klass = ref('')
const form = useForm()
async function enrol() {
  let id = ''
  if (!(await form.submit(async () => { id = (await post<{ id: string }>(`/api/school/applications/${props.record.id}/enrol`, { klass: klass.value || null })).id }))) return
  toast('Welcome to the school')
  await client.invalidateQueries()
  await router.push(`/r/school.student/${id}`)
}
</script>

<template>
  <section v-if="may" class="panel p-4 text-sm" aria-label="Make a student">
    <h2 class="font-semibold">Make a student</h2>
    <p class="mt-1 text-quiet">Adds the student with a year in this class, and the parent as a contact who pays.</p>
    <form class="mt-3 space-y-3" novalidate @submit.prevent="enrol">
      <FormField v-slot="x" label="Class" :error="form.fields.value.to"><select :id="x.id" v-model="klass" class="input"><option value="">Choose one</option><option v-for="c in classes" :key="c.id" :value="c.id" :disabled="c.seats !== null && c.students >= c.seats">{{ c.name }}, {{ c.seats === null ? `${c.students} students` : `${Math.max(0, c.seats - c.students)} free` }}</option></select></FormField>
      <p v-if="form.problem.value && !form.fields.value.to" role="alert" class="text-bad">{{ form.problem.value }}</p>
      <UButton type="submit" size="sm" :loading="form.busy.value">Make a student</UButton>
    </form>
  </section>
</template>
