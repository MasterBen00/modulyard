<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { get } from '../../core/api'
import type { Rec, RecordType } from '../../core/records/types'
import { attempt } from '../../core/ui/toast'

const props = defineProps<{ type: RecordType; record: Rec }>()
const at = `/api/m/learning/certificates/${props.record.id}`
const { data } = useQuery({ queryKey: ['learning-certificate', props.record.id], queryFn: () => get<{ url: string }>(`${at}/address`) })
const copy = () => attempt(() => navigator.clipboard.writeText(data.value!.url), 'Copied')
</script>

<template>
  <section class="panel space-y-3 p-4 text-sm" aria-label="Certificate">
    <h2 class="font-semibold">Certificate</h2>
    <UButton v-if="record.values.state === 'VALID'" icon="i-lucide-file-down" :href="`${at}/pdf`" target="_blank" external>PDF</UButton>
    <p>Everybody with this address can check it. They see the name, the course, the dates and whether it is valid.</p>
    <div v-if="data" class="flex gap-2"><input class="input min-w-0" readonly :value="data.url" aria-label="Address to check it" @focus="($event.target as HTMLInputElement).select()" /><UButton color="neutral" variant="outline" icon="i-lucide-copy" @click="copy">Copy</UButton></div>
  </section>
</template>
