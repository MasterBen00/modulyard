<script setup lang="ts">
import { get } from '../../core/api'
import type { Rec, RecordType } from '../../core/records/types'
import { attempt } from '../../core/ui/toast'

const props = defineProps<{ type: RecordType; record: Rec }>()
const save = () => attempt(async () => {
  const file = await get<{ name: string; content: string }>(`/api/sales/edi/${props.record.id}`)
  const link = document.createElement('a')
  link.href = URL.createObjectURL(new Blob([file.content], { type: 'application/octet-stream' }))
  link.download = file.name
  link.click()
  URL.revokeObjectURL(link.href)
}, 'Downloaded')
</script>

<template>
  <section class="panel p-4 text-sm" aria-label="The file">
    <UButton color="neutral" variant="outline" icon="i-lucide-download" @click="save">Download the file</UButton>
  </section>
</template>
