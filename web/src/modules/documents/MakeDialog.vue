<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { useRouter } from 'vue-router'
import { post } from '../../core/api'
import LinkInput from '../../core/records/LinkInput.vue'
import { typesQuery } from '../../core/records/types'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'
import FolderSelect from './FolderSelect.vue'
import { api, useRefresh } from './documents'

/** Fills a template from a record and keeps it as a PDF document. */
const props = defineProps<{ record?: { type: string; id: string; name: string }; template?: { id: string; name: string }; folder?: string }>()
const emit = defineEmits<{ close: [] }>()
const router = useRouter()
const refresh = useRefresh()
const types = useQuery(typesQuery)
const choices = computed(() => (types.data.value ?? []).filter((t) => !t.key.startsWith('documents.')).sort((a, b) => a.title.localeCompare(b.title)))
const template = ref<string | null>(props.template?.id ?? null)
const type = ref(props.record?.type ?? '')
const record = ref<string | null>(props.record?.id ?? null)
const folder = ref(props.folder ?? '')
const name = ref('')
const wish = computed(() => ({ template: template.value, record: type.value && record.value ? { type: type.value, id: record.value } : null, folder: folder.value || null, name: name.value || null }))
const filled = useQuery({ queryKey: computed(() => ['documents', 'fill', template.value, type.value, record.value]), queryFn: () => post<{ title: string; text: string; unknown: string[] }>(`${api}/templates/fill`, wish.value), enabled: computed(() => !!template.value), retry: false })
const form = useForm()
async function make() {
  let id = ''
  if (!(await form.submit(async () => { id = (await post<{ id: string }>(`${api}/templates/make`, wish.value)).id }))) return
  toast('Document made')
  emit('close')
  await refresh()
  await router.push(`/r/documents.document/${id}`)
}
</script>

<template>
  <ModalDialog title="Make from a template" wide @close="emit('close')">
    <form class="grid grid-cols-1 gap-x-6 gap-y-4 md:grid-cols-2" novalidate @submit.prevent="make">
      <div class="space-y-4">
        <FormField v-slot="x" label="Template" required><LinkInput :id="x.id" v-model="template" link-to="documents.template" :label="props.template?.name" /></FormField>
        <template v-if="!props.record">
          <FormField v-slot="x" label="Fill it from" help="Only needed when the template has gaps for a record."><select :id="x.id" v-model="type" class="input" :aria-describedby="x.describedby" @change="record = null"><option value="">No record</option><option v-for="t in choices" :key="t.key" :value="t.key">{{ t.title }}</option></select></FormField>
          <FormField v-if="type" v-slot="x" label="Record" required><LinkInput :id="x.id" :key="type" v-model="record" :link-to="type" /></FormField>
        </template>
        <p v-else class="text-sm text-quiet">Filled from {{ props.record.name }}.</p>
        <FormField v-slot="x" label="Folder" required><FolderSelect :id="x.id" v-model="folder" /></FormField>
        <TextField v-model="name" label="Name of the document" maxlength="200" :placeholder="filled.data.value?.title" />
      </div>
      <div class="min-w-0 text-sm" aria-live="polite">
        <p class="mb-1.5 font-medium">How it reads</p>
        <p v-if="filled.error.value" role="alert" class="text-bad">{{ filled.error.value.message }}</p>
        <div v-else-if="filled.data.value" class="max-h-96 overflow-y-auto rounded-lg border border-line bg-raised/40 p-4">
          <p class="mb-3 font-semibold break-words">{{ filled.data.value.title }}</p><p class="break-words whitespace-pre-wrap">{{ filled.data.value.text.replace(/\*\*([^*]+)\*\*/g, '$1') }}</p>
        </div>
        <p v-else class="rounded-lg border border-dashed border-line p-4 text-quiet">Choose a template to see it filled in.</p>
        <p v-if="filled.data.value?.unknown.length" class="mt-2 break-words text-bad">Nothing to fill in for: {{ filled.data.value.unknown.join(', ') }}. Choose a record that has it.</p>
      </div>
      <div class="md:col-span-2"><p v-if="form.problem.value" role="alert" class="mb-3 text-sm text-bad">{{ form.problem.value }}</p><UButton type="submit" :loading="form.busy.value" :disabled="!template || !folder || !filled.data.value || !!filled.data.value.unknown.length">Make PDF</UButton></div>
    </form>
  </ModalDialog>
</template>
