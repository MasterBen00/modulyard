<script setup lang="ts">
import { titleOnly } from '../../core/ui/dialog'
import { api, type Version } from './documents'
import FileView from './FileView.vue'

defineProps<{ version: Version }>()
const emit = defineEmits<{ close: [] }>()
</script>

<template>
  <UModal open :title="`${version.fileName}, version ${version.number}`" :content="titleOnly" :ui="{ content: 'max-w-5xl' }" @update:open="$event || emit('close')">
    <template #body>
      <FileView :version tall />
      <UButton class="mt-4" color="neutral" variant="outline" icon="i-lucide-download" external :to="`${api}/versions/${version.id}/file`">Download</UButton>
    </template>
  </UModal>
</template>
