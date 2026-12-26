<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref, watch } from 'vue'
import { get, post } from '../../core/api'
import LinkInput from '../../core/records/LinkInput.vue'
import { can } from '../../core/session'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'
import { count } from './text'

const props = defineProps<{ course: string }>()
const emit = defineEmits<{ close: []; added: [] }>()
type Way = 'STAFF' | 'CONTACT' | 'ROLE' | 'DEPARTMENT' | 'POSITION'
interface Candidate { name: string; problem: string | null }
const { data } = useQuery({ queryKey: ['learning-enrol-options'], queryFn: () => get<{ hr: boolean; roles: { id: string; name: string }[] }>('/api/m/learning/enrol-options') })
const ways = computed(() => ([['STAFF', 'People who sign in here'], ['CONTACT', 'Customers and others, with a private link'], ['ROLE', 'Everybody with a role'], ['DEPARTMENT', 'A whole department'], ['POSITION', 'Everybody in a position']] as [Way, string][])
  .filter(([w]) => (w === 'CONTACT' ? can('contacts.contact.view') : w === 'DEPARTMENT' ? data.value?.hr && can('organisation.department.view') : w === 'POSITION' ? data.value?.hr && can('hr.position.view') : true)))
const way = ref<Way>('STAFF')
const people = ref<{ id: string; label: string }[]>([])
const picking = ref<string | null>(null)
const turn = ref(0)
const group = ref<string | null>(null)
const due = ref('')
const found = ref<Candidate[]>()
const skipped = ref<Candidate[]>()
watch(way, () => { people.value = []; group.value = null; found.value = undefined })
function pick(option: { id: string; label: string } | null) {
  if (option && !people.value.some((p) => p.id === option.id)) people.value.push(option)
  picking.value = null
  turn.value++
}
const ask = () => ({ how: ['STAFF', 'CONTACT'].includes(way.value) ? 'PERSON' : way.value, users: way.value === 'STAFF' ? people.value.map((p) => p.id) : [], contacts: way.value === 'CONTACT' ? people.value.map((p) => p.id) : [], group: group.value, dueOn: due.value || null })
const form = useForm()
watch(group, async (g) => { found.value = undefined; if (g) await form.submit(async () => { const list = await post<Candidate[]>(`/api/m/learning/courses/${props.course}/enrol/look`, ask()); if (g === group.value) found.value = list }) })
const fine = computed(() => found.value?.filter((c) => !c.problem).length ?? 0)
async function add() {
  await form.submit(async () => {
    const r = await post<{ added: number; skipped: Candidate[] }>(`/api/m/learning/courses/${props.course}/enrol`, ask())
    toast(`${count(r.added, 'person', 'people')} added`)
    emit('added')
    if (r.skipped.length) skipped.value = r.skipped
    else emit('close')
  })
}
</script>

<template>
  <ModalDialog title="Add people" @close="emit('close')">
    <div v-if="skipped" class="space-y-4 text-sm"><p>These people were not added:</p><ul class="max-h-72 space-y-1 overflow-y-auto"><li v-for="(s, i) in skipped" :key="i" class="break-words"><span class="font-medium">{{ s.name }}</span>. {{ s.problem }}</li></ul><UButton color="neutral" variant="outline" @click="emit('close')">Close</UButton></div>
    <form v-else class="space-y-4" novalidate @submit.prevent="add">
      <FormField v-slot="x" label="Who"><select :id="x.id" v-model="way" class="input"><option v-for="[w, title] in ways" :key="w" :value="w">{{ title }}</option></select></FormField>
      <template v-if="way === 'STAFF' || way === 'CONTACT'">
        <FormField v-slot="x" :label="way === 'STAFF' ? 'Person' : 'Contact'" :error="form.fields.value.people" :help="way === 'CONTACT' ? 'They get an email with a private link, and need no login.' : undefined"><LinkInput :id="x.id" :key="`${way}${turn}`" v-model="picking" :link-to="way === 'STAFF' ? 'platform.member' : 'contacts.contact'" :invalid="x.invalid" :describedby="x.describedby" @picked="pick" /></FormField>
        <ul v-if="people.length" class="flex flex-wrap gap-2 text-sm"><li v-for="(p, i) in people" :key="p.id" class="flex max-w-full items-center gap-1 rounded-md bg-raised py-0.5 pr-0.5 pl-2"><span class="min-w-0 break-words">{{ p.label }}</span><UButton size="xs" color="neutral" variant="ghost" icon="i-lucide-x" :aria-label="`Leave out ${p.label}`" @click="people.splice(i, 1)" /></li></ul>
      </template>
      <FormField v-else-if="way === 'ROLE'" v-slot="x" label="Role" :error="form.fields.value.group"><select :id="x.id" v-model="group" class="input" :aria-invalid="x.invalid"><option :value="null" disabled>Choose</option><option v-for="r in data?.roles" :key="r.id" :value="r.id">{{ r.name }}</option></select></FormField>
      <FormField v-else :key="way" v-slot="x" :label="way === 'POSITION' ? 'Position' : 'Department'" :error="form.fields.value.group"><LinkInput :id="x.id" v-model="group" :link-to="way === 'POSITION' ? 'hr.position' : 'organisation.department'" :invalid="x.invalid" /></FormField>
      <div v-if="found" class="text-sm" role="status"><p>{{ count(fine, 'person', 'people') }} will be added. Somebody who joins this group later is not added by itself.</p><ul v-if="found.length > fine" class="mt-2 max-h-40 space-y-1 overflow-y-auto text-quiet"><li v-for="(c, i) in found.filter((f) => f.problem)" :key="i" class="break-words">{{ c.name }}. {{ c.problem }}</li></ul></div>
      <FormField v-slot="x" label="Finish by" :error="form.fields.value.dueOn" help="Empty for the usual number of days of this course."><input :id="x.id" v-model="due" type="date" class="input" :aria-invalid="x.invalid" :aria-describedby="x.describedby" /></FormField>
      <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
      <UButton type="submit" :loading="form.busy.value">Add</UButton>
    </form>
  </ModalDialog>
</template>
