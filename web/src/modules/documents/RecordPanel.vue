<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { useRouter } from 'vue-router'
import { get, post } from '../../core/api'
import LinkInput from '../../core/records/LinkInput.vue'
import { typesQuery, type Rec, type RecordType } from '../../core/records/types'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import { useForm } from '../../core/ui/form'
import { can } from '../../core/session'
import { toast } from '../../core/ui/toast'
import FolderSelect from './FolderSelect.vue'
import MakeDialog from './MakeDialog.vue'
import { api, iconFor, useRefresh } from './documents'

/** Documents that belong to a record of any other module. */
const props = defineProps<{ type: RecordType; record: Rec }>()
const refresh = useRefresh()
const types = useQuery(typesQuery)
const documents = computed(() => types.data.value?.find((t) => t.key === 'documents.document'))
const mayAdd = computed(() => !!documents.value?.canEdit)
const on = computed(() => !!documents.value && !props.type.key.startsWith('documents.'))
const { data } = useQuery({ queryKey: computed(() => ['documents', 'of', props.record.id]), queryFn: () => get<{ id: string; name: string; kind: string; state: string; folder: string | null }[]>(`${api}/of/${props.type.key}/${props.record.id}`), enabled: on })

const mayPage = computed(() => can('documents.page.create'))
const pages = useQuery({ queryKey: computed(() => ['wiki', 'of', props.record.id]), enabled: computed(() => on.value && can('documents.page.view')), queryFn: () => get<{ id: string; name: string }[]>(`/api/documents/wiki?aboutType=${props.type.key}&aboutId=${props.record.id}`) })
const router = useRouter()
const title = ref('')
async function addPage() {
  let id = ''
  if (!(await form.submit(async () => { id = (await post<{ id: string }>('/api/documents/wiki', { name: title.value, aboutType: props.type.key, aboutId: props.record.id })).id }))) return
  await router.push(`/documents/wiki/${id}`)
}
const dialog = ref<'add' | 'make' | 'page' | null>(null)
const how = ref<'upload' | 'choose'>('upload')
const folder = ref('')
const file = ref<File | null>(null)
const chosen = ref<string | null>(null)
const form = useForm()
async function add() {
  const worked = await form.submit(async () => {
    if (how.value === 'choose') return post(`${api}/${chosen.value}/links`, { type: props.type.key, id: props.record.id })
    const body = new FormData()
    body.append('file', file.value!)
    body.append('recordType', props.type.key)
    body.append('recordId', props.record.id)
    return post(`${api}/folders/${folder.value}/files`, body)
  })
  if (!worked) return
  toast('Document added')
  dialog.value = null
  await refresh()
}
</script>

<template>
  <section v-if="on" class="panel p-4 text-sm" aria-label="Documents">
    <div class="mb-1 flex items-center justify-between gap-2"><h2 class="font-semibold">Documents</h2><UButton v-if="mayAdd" size="sm" color="neutral" variant="outline" @click="dialog = 'add'">Add document</UButton></div>
    <USkeleton v-if="!data" class="h-8" aria-label="Loading" />
    <p v-else-if="!data.length" class="text-quiet">No documents belong to this yet.</p>
    <ul v-else class="divide-y divide-line">
      <li v-for="d in data" :key="d.id" class="flex items-center gap-2 py-1.5"><UIcon :name="iconFor(d.kind)" class="size-4 shrink-0 text-quiet" /><RouterLink :to="`/r/documents.document/${d.id}`" class="link min-w-0 flex-1 truncate">{{ d.name }}</RouterLink><span class="max-w-28 truncate text-quiet">{{ d.folder }}</span></li>
    </ul>
    <ul v-if="pages.data.value?.length" class="border-t border-line"><li v-for="p in pages.data.value" :key="p.id" class="flex items-center gap-2 py-1.5"><UIcon name="i-lucide-book-open-text" class="size-4 shrink-0 text-quiet" /><RouterLink :to="`/documents/wiki/${p.id}`" class="link min-w-0 flex-1 truncate">{{ p.name }}</RouterLink></li></ul>
    <button v-if="mayPage" type="button" class="link mt-2 mr-4" @click="title = ''; form.problem.value = ''; dialog = 'page'">Write a wiki page</button><button v-if="mayAdd" type="button" class="link mt-2" @click="dialog = 'make'">Make one from a template</button>

    <ModalDialog v-if="dialog === 'add'" title="Add document" @close="dialog = null">
      <form class="space-y-4" novalidate @submit.prevent="add">
        <div class="flex flex-wrap gap-x-5 gap-y-2 text-sm" role="radiogroup" aria-label="How"><label class="flex items-center gap-2"><input v-model="how" type="radio" value="upload" class="accent-brand" />Upload a file</label><label class="flex items-center gap-2"><input v-model="how" type="radio" value="choose" class="accent-brand" />Choose a document</label></div>
        <template v-if="how === 'upload'">
          <FormField v-slot="x" label="File" required :error="form.fields.value.file"><input :id="x.id" type="file" class="input" :aria-invalid="x.invalid" :aria-describedby="x.describedby" @change="file = ($event.target as HTMLInputElement).files?.[0] ?? null" /></FormField>
          <FormField v-slot="x" label="Folder" required help="Access to the folder decides who can open the file."><FolderSelect :id="x.id" v-model="folder" :describedby="x.describedby" /></FormField>
        </template>
        <FormField v-else v-slot="x" label="Document" required><LinkInput :id="x.id" v-model="chosen" link-to="documents.document" /></FormField>
        <p v-if="form.problem.value && !form.fields.value.file" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
        <UButton type="submit" :loading="form.busy.value" :disabled="how === 'upload' ? !file || !folder : !chosen">Add</UButton>
      </form>
    </ModalDialog>
    <ModalDialog v-if="dialog === 'page'" title="Write a wiki page" @close="dialog = null">
      <form class="space-y-4" novalidate @submit.prevent="addPage">
        <p class="text-sm text-quiet">Everybody who may read the wiki can read this page and its title, also people who cannot open this record.</p>
        <FormField v-slot="x" label="Title" required :error="form.fields.value.name"><input :id="x.id" v-model="title" class="input" maxlength="200" :aria-invalid="x.invalid" :aria-describedby="x.describedby" /></FormField>
        <p v-if="form.problem.value && !form.fields.value.name" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
        <UButton type="submit" :loading="form.busy.value">Add page</UButton>
      </form>
    </ModalDialog>
    <MakeDialog v-if="dialog === 'make'" :record="{ type: type.key, id: record.id, name: String(record.values[type.nameField] ?? '') }" @close="dialog = null" />
  </section>
</template>
