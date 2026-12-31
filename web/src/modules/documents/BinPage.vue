<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref, watch } from 'vue'
import { post, remove } from '../../core/api'
import PageSwitch from '../../core/records/PageSwitch.vue'
import { typesQuery, type Rec } from '../../core/records/types'
import { formatMoment } from '../../core/format'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import PageHeader from '../../core/ui/PageHeader.vue'
import { attempt } from '../../core/ui/toast'
import { api, iconFor, useRefresh } from './documents'

const SIZE = 50
const refresh = useRefresh()
const kind = ref<'documents.document' | 'documents.folder'>('documents.document')
const page = ref(0)
watch(kind, () => { page.value = 0 })
const types = useQuery(typesQuery)
const mayArchive = computed(() => !!types.data.value?.find((t) => t.key === kind.value)?.canArchive)
const { data, error } = useQuery({ queryKey: computed(() => ['documents', 'bin', kind.value, page.value]), queryFn: () => post<{ rows: Rec[]; total: number }>(`/api/records/${kind.value}/find`, { archived: true, sort: '-updatedAt', page: page.value, size: SIZE }) })
const going = ref<Rec | null>(null)
async function restore(row: Rec) {
  if (await attempt(() => post(`/api/records/${kind.value}/${row.id}/restore`), `${row.values.name} is back`)) await refresh()
}
async function deleteNow() {
  const row = going.value!
  going.value = null
  if (await attempt(() => remove(`${api}/${kind.value === 'documents.folder' ? 'folders/' : ''}${row.id}`), 'Deleted for good')) await refresh()
}
</script>

<template>
  <PageHeader title="Recycle bin" note="Archived documents and folders stay here until somebody restores them or deletes them for good." :back="{ to: '/r/documents.folder', title: 'Folders' }" />
  <UFieldGroup class="mb-4"><UButton v-for="k in [{ key: 'documents.document', title: 'Documents' }, { key: 'documents.folder', title: 'Folders' }] as const" :key="k.key" :color="kind === k.key ? 'primary' : 'neutral'" :variant="kind === k.key ? 'subtle' : 'outline'" :aria-pressed="kind === k.key" @click="kind = k.key">{{ k.title }}</UButton></UFieldGroup>
  <p v-if="error" role="alert" class="panel p-5 text-bad">{{ error.message }}</p>
  <div v-else class="panel overflow-hidden">
    <div v-if="!data" class="space-y-4 p-4" aria-label="Loading"><USkeleton v-for="i in 5" :key="i" class="h-6" /></div>
    <UEmpty v-else-if="!data.rows.length" variant="naked" icon="i-lucide-trash-2" class="py-14" title="Nothing here" :description="kind === 'documents.folder' ? 'Archived folders appear here.' : 'Archived documents appear here.'" />
    <ul v-else class="divide-y divide-line text-sm">
      <li v-for="row in data.rows" :key="row.id" class="flex flex-wrap items-center gap-x-3 gap-y-2 px-4 py-3">
        <UIcon :name="kind === 'documents.folder' ? 'i-lucide-folder' : iconFor(row.values.kind)" class="size-5 shrink-0 text-quiet" />
        <span class="min-w-0 flex-1 basis-48"><RouterLink :to="`/r/${kind}/${row.id}`" class="block truncate font-medium hover:underline">{{ row.values.name }}</RouterLink><span class="block truncate text-quiet"><template v-if="row.labels.folderId">From {{ row.labels.folderId }}, </template>{{ formatMoment(row.values.updatedAt as string) }}</span></span>
        <span v-if="mayArchive" class="flex gap-2"><UButton color="neutral" variant="outline" @click="restore(row)">Restore<span class="sr-only"> {{ row.values.name }}</span></UButton><UButton color="error" variant="ghost" @click="going = row">Delete for good<span class="sr-only">: {{ row.values.name }}</span></UButton></span>
      </li>
    </ul>
  </div>
  <PageSwitch v-if="data?.total" v-model="page" :total="data.total" :size="SIZE" />
  <ModalDialog v-if="going" title="Delete for good?" @close="going = null">
    <p class="mb-4 text-sm">{{ going.values.name }} is deleted{{ kind === 'documents.document' ? ' with all its versions' : '' }}. Nobody can bring it back.</p>
    <UButton color="error" @click="deleteNow">Delete for good</UButton>
  </ModalDialog>
</template>
