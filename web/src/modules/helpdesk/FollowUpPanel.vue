<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get, post } from '../../core/api'
import LinkInput from '../../core/records/LinkInput.vue'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'

/** Tasks and deals that this ticket started. The person who has the ticket is told when one ends. */
const props = defineProps<{ id: string; subject: string }>()
interface View { mayMake: string[]; made: { id: string; type: string; name: string; end: string | null }[]; hidden: number }
const path = computed(() => `/api/m/helpdesk/tickets/${props.id}/follow-ups`)
const client = useQueryClient()
const { data } = useQuery({ queryKey: computed(() => ['side', 'helpdesk.ticket', props.id, 'follow-ups']), queryFn: () => get<View>(path.value) })
const titles: Record<string, string> = { 'projects.task': 'Task', 'crm.deal': 'Deal' }
const form = useForm()
const type = ref('')
const name = ref('')
const project = ref<string | null>(null)
function open(chosen: string) {
  type.value = chosen
  name.value = props.subject
  project.value = null
}
async function start() {
  if (!(await form.submit(() => post(path.value, { type: type.value, name: name.value || null, projectId: project.value })))) return
  toast(`${titles[type.value]} added. You hear when it ends.`)
  type.value = ''
  await client.invalidateQueries()
}
</script>

<template>
  <section v-if="data && (data.mayMake.length || data.made.length || data.hidden)" class="panel p-4 text-sm" aria-label="Follow-up work">
    <h2 class="font-semibold">Follow-up work</h2>
    <ul v-if="data.made.length" class="mt-2 space-y-1.5">
      <li v-for="m in data.made" :key="m.id" class="flex justify-between gap-3"><RouterLink class="link min-w-0 truncate" :to="`/r/${m.type}/${m.id}`">{{ m.name }}</RouterLink><span class="shrink-0 text-quiet">{{ titles[m.type] }}, {{ m.end ?? 'open' }}</span></li>
    </ul>
    <p v-if="data.hidden" class="mt-2 text-quiet">{{ data.hidden }} more that you may not see.</p>
    <div v-if="data.mayMake.length" class="mt-3 flex flex-wrap gap-2"><UButton v-for="t in data.mayMake" :key="t" size="sm" color="neutral" variant="outline" icon="i-lucide-plus" @click="open(t)">{{ titles[t] }}</UButton></div>
    <ModalDialog v-if="type" :title="`Add a ${titles[type]?.toLowerCase()}`" @close="type = ''">
      <form class="space-y-4" novalidate @submit.prevent="start">
        <TextField v-model="name" label="Name" maxlength="200" :error="form.fields.value.name" />
        <FormField v-if="type === 'projects.task'" v-slot="x" label="Project" required :error="form.fields.value.projectId"><LinkInput :id="x.id" v-model="project" link-to="projects.project" :invalid="x.invalid" :describedby="x.describedby" /></FormField>
        <p class="text-quiet">Whoever has this ticket is told when it ends. The customer does not see it.</p>
        <p v-if="form.problem.value" role="alert" class="text-bad">{{ form.problem.value }}</p>
        <UButton type="submit" :loading="form.busy.value">Add</UButton>
      </form>
    </ModalDialog>
  </section>
</template>
