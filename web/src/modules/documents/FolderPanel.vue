<script setup lang="ts">
import type { Rec, RecordType } from '../../core/records/types'
import AccessSection from './AccessSection.vue'
import MailSection from './MailSection.vue'
import RequestsSection from './RequestsSection.vue'

defineProps<{ type: RecordType; record: Rec }>()
</script>

<template>
  <div v-if="!record.archived" class="panel p-4 text-sm"><UButton color="neutral" variant="outline" icon="i-lucide-folder-open" :to="`/r/documents.folder?folder=${record.id}`">Open this folder</UButton></div>
  <AccessSection :id="record.id" folder :name="String(record.values.name)" :archived="record.archived" />
  <RequestsSection v-if="!record.archived" :id="record.id" />
  <MailSection v-if="!record.archived" :id="record.id" />
</template>
