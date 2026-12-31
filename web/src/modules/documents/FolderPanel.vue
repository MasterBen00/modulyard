<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed } from 'vue'
import type { Rec, RecordType } from '../../core/records/types'
import { can } from '../../core/session'
import AccessSection from './AccessSection.vue'
import MailSection from './MailSection.vue'
import RequestsSection from './RequestsSection.vue'
import { foldersQuery } from './documents'

const props = defineProps<{ type: RecordType; record: Rec }>()
const folders = useQuery(foldersQuery)
// Both let people outside add files here.
const opens = computed(() => can('documents.links.manage') && can('documents.document.create') && (folders.data.value?.find((f) => f.id === props.record.id)?.level ?? 0) > 1)
</script>

<template>
  <div v-if="!record.archived" class="panel p-4 text-sm"><UButton color="neutral" variant="outline" icon="i-lucide-folder-open" :to="`/r/documents.folder?folder=${record.id}`">Open this folder</UButton></div>
  <AccessSection :id="record.id" folder :name="String(record.values.name)" :archived="record.archived" />
  <template v-if="opens && !record.archived"><RequestsSection :id="record.id" /><MailSection :id="record.id" /></template>
</template>
