<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { useRouter } from 'vue-router'
import { get, post } from '../../core/api'
import LinkInput from '../../core/records/LinkInput.vue'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'

/** The project that does the work of this order. The order makes the invoices, and they count as income of the project. */
const props = defineProps<{ id: string }>()
interface View { here: boolean; mayMake: boolean; mayUseTemplates: boolean; taken: boolean; project: { id: string; name: string; number: string; state: string } | null }
const path = computed(() => `/api/sales/orders/${props.id}/project`)
const router = useRouter()
const { data } = useQuery({ queryKey: computed(() => ['side', 'sales.order', props.id, 'project']), queryFn: () => get<View>(path.value) })
const states: Record<string, string> = { PLANNED: 'Planned', ACTIVE: 'Active', PAUSED: 'On hold', DONE: 'Finished', CANCELLED: 'Cancelled' }
const form = useForm()
const open = ref(false)
const name = ref('')
const template = ref<string | null>(null)
async function start() {
  let made = ''
  const ok = await form.submit(async () => { made = (await post<{ id: string }>(path.value, { name: name.value || null, templateId: template.value })).id })
  if (ok) await router.push(`/r/projects.project/${made}`)
}
</script>

<template>
  <section v-if="data?.here && (data.mayMake || data.project)" class="panel p-4 text-sm" aria-label="Project">
    <div class="flex items-center justify-between gap-2"><h2 class="font-semibold">Project</h2><UButton v-if="data.mayMake" size="sm" color="neutral" variant="outline" icon="i-lucide-folder-kanban" @click="open = true">Start a project</UButton></div>
    <p v-if="data.project" class="mt-2 flex justify-between gap-3"><RouterLink class="link min-w-0 truncate" :to="`/r/projects.project/${data.project.id}`">{{ data.project.name }}</RouterLink><span class="shrink-0 text-quiet">{{ states[data.project.state] }}</span></p>
    <p v-else class="mt-2 text-quiet">Plan the work of this order. New invoices of the order then count as income of the project.</p>
    <ModalDialog v-if="open" title="Start a project" @close="open = false">
      <form class="space-y-4" novalidate @submit.prevent="start">
        <TextField v-model="name" label="Name" help="Leave empty for the customer and the number of the order." :error="form.fields.value.name" />
        <FormField v-if="data.mayUseTemplates" v-slot="x" label="Start from template" :error="form.fields.value.templateId"><LinkInput :id="x.id" v-model="template" link-to="projects.template" :invalid="x.invalid" :describedby="x.describedby" /></FormField>
        <p class="text-quiet">Invoices stay with the order, so nothing is billed twice.</p>
        <p v-if="form.problem.value" role="alert" class="text-bad">{{ form.problem.value }}</p>
        <UButton type="submit" :loading="form.busy.value">Start</UButton>
      </form>
    </ModalDialog>
  </section>
</template>
