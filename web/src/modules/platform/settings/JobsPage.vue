<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { get, post } from '../../../core/api'
import { formatMoment } from '../../../core/format'
import PageHeader from '../../../core/ui/PageHeader.vue'
import { attempt } from '../../../core/ui/toast'

interface Job { id: string; kind: string; person: string | null; status: string; attempts: number; error: string | null; createdAt: string; nextTryAt: string | null }
const client = useQueryClient()
const { data, error } = useQuery({ queryKey: ['jobs'], queryFn: () => get<Job[]>('/api/jobs'), refetchInterval: 10_000 })
const titles: Record<string, string> = { email: 'Send an email', import: 'Import a file', task_reminder: 'Remind about a task', file_cleanup: 'Delete a removed file', daily: 'Morning work', connection: 'Use a connected service', automation: 'Check a rule', automation_morning: 'Start a daily rule', automation_call: 'Tell another program' }
const retry = async (id: string) => { await attempt(() => post(`/api/jobs/${id}/retry`), 'Trying again'); await client.invalidateQueries({ queryKey: ['jobs'] }) }
</script>

<template>
  <PageHeader title="Background work" note="Work that is waiting or has failed. Failed work is tried six times by itself." />
  <p v-if="error" role="alert" class="text-bad">{{ error.message }}</p>
  <UEmpty v-else-if="data?.length === 0" icon="i-lucide-circle-check" title="All done" description="Nothing is waiting and nothing has failed." class="max-w-3xl" />
  <ul v-else class="panel max-w-3xl divide-y divide-line text-sm">
    <li v-for="j in data" :key="j.id" class="flex items-start justify-between gap-3 px-4 py-3">
      <span class="min-w-0"><span class="font-medium">{{ titles[j.kind] ?? j.kind }}</span>, <span :class="j.status === 'failed' && 'text-bad'">{{ j.status }}</span>
        <span class="block text-quiet">Started {{ formatMoment(j.createdAt) }}{{ j.person ? ` by ${j.person}` : '' }}{{ j.nextTryAt ? `. Runs ${formatMoment(j.nextTryAt)}` : '' }}</span>
        <span v-if="j.error" class="block break-words text-bad">{{ j.error }}</span></span>
      <UButton color="neutral" variant="outline" v-if="j.status === 'failed'" @click="retry(j.id)">Try again</UButton>
    </li>
  </ul>
</template>
