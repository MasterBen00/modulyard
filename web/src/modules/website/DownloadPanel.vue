<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed } from 'vue'
import { get, post } from '../../core/api'
import type { Rec, RecordType } from '../../core/records/types'
import FileButton from '../../core/ui/FileButton.vue'
import { attempt } from '../../core/ui/toast'

const props = defineProps<{ type: RecordType; record: Rec }>()
const client = useQueryClient()
const { data: files } = useQuery({ queryKey: computed(() => ['side', props.type.key, props.record.id, 'Files']), queryFn: () => get<{ id: string; name: string }[]>(`/api/files/of/${props.type.key}/${props.record.id}`) })
async function upload(event: Event) {
  const input = event.target as HTMLInputElement
  const all = [...(input.files ?? [])]
  input.value = ''
  for (const file of all) {
    const form = new FormData()
    form.append('file', file)
    await attempt(() => post(`/api/files/of/${props.type.key}/${props.record.id}`, form), 'File added')
  }
  await client.invalidateQueries({ queryKey: ['side', props.type.key, props.record.id] })
}
</script>

<template>
  <section class="panel space-y-3 p-4 text-sm" aria-label="Files customers get">
    <h2 class="font-semibold">Files customers get</h2>
    <USkeleton v-if="!files" class="h-12 w-full" aria-label="Loading" />
    <p v-else-if="!files.length" class="text-quiet">No files yet. Whoever buys the product finds the files you add here on the page of their order, once it is paid.</p>
    <ul v-else class="divide-y divide-line"><li v-for="f in files" :key="f.id" class="py-2 break-words"><a class="link" :href="`/api/files/${f.id}`">{{ f.name }}</a></li></ul>
    <FileButton v-if="type.canEdit" label="Add files for customers" multiple @change="upload" />
  </section>
</template>
