<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { ref } from 'vue'
import { post } from '../../core/api'
import { formatMoment } from '../../core/format'
import { can } from '../../core/session'
import FileButton from '../../core/ui/FileButton.vue'
import PageHeader from '../../core/ui/PageHeader.vue'
import { attempt } from '../../core/ui/toast'

interface Row { id: string; values: Record<string, string | null>; labels?: Record<string, string> }
const client = useQueryClient()
const key = ['edi-files']
const { data, error } = useQuery({ queryKey: key, queryFn: () => post<{ rows: Row[] }>('/api/records/sales.edi_message/find', { page: 0, size: 50, sort: '-createdAt' }) })
const busy = ref(false)
async function upload(event: Event) {
  const input = event.target as HTMLInputElement
  const file = input.files?.[0]
  if (!file) return
  busy.value = true
  await attempt(async () => {
    const bytes = new Uint8Array(await file.arrayBuffer())
    let text = ''
    for (let i = 0; i < bytes.length; i += 8192) text += String.fromCharCode(...bytes.subarray(i, i + 8192))
    await post('/api/sales/edi', { name: file.name, content: btoa(text) })
    await client.invalidateQueries({ queryKey: key })
  }, 'The file is read. Look below what became of it.')
  input.value = ''
  busy.value = false
}
const states: Record<string, [string, 'success' | 'error' | 'neutral' | 'info']> = { DONE: ['Done', 'success'], READY: ['Ready to download', 'info'], WAITING: ['Waiting', 'neutral'], FAILED: ['Needs a look', 'error'] }
</script>

<template>
  <PageHeader title="Orders as files" note="Large buyers send orders as files and want invoices back the same way. An order becomes a draft with your own prices, so you look at it first.">
    <UButton color="neutral" variant="outline" to="/r/sales.edi_partner">Partners</UButton>
    <FileButton v-if="can('sales.order.create')" label="Read a file" accept=".xml,.edi,.txt,.ord" :busy @change="upload" />
  </PageHeader>
  <p v-if="error" role="alert" class="text-bad">{{ error.message }}</p>
  <USkeleton v-else-if="!data" class="h-40 w-full max-w-4xl rounded-xl" />
  <UEmpty v-else-if="!data.rows.length" icon="i-lucide-file-code" title="No files yet" description="Add the buyer as a partner first, with the number they use in their files. Then read a file here, or connect an SFTP server and files come by themselves." class="max-w-3xl" />
  <ul v-else class="panel max-w-4xl divide-y divide-line text-sm">
    <li v-for="m in data.rows" :key="m.id" class="flex flex-wrap items-start gap-x-4 gap-y-1 px-4 py-3">
      <UIcon :name="m.values.direction === 'IN' ? 'i-lucide-arrow-down-left' : 'i-lucide-arrow-up-right'" class="mt-0.5 size-4 shrink-0 text-quiet" :aria-label="m.values.direction === 'IN' ? 'Came in' : 'Goes out'" />
      <div class="min-w-0 flex-1 basis-56">
        <RouterLink :to="`/r/sales.edi_message/${m.id}`" class="font-medium break-words text-brand hover:underline">{{ m.values.name }}</RouterLink>
        <p class="text-quiet">{{ [m.labels?.partnerId, m.labels?.orderId ?? m.labels?.invoiceId, m.values.createdAt && formatMoment(m.values.createdAt)].filter(Boolean).join(', ') }}</p>
        <p v-if="m.values.problem" class="break-words" :class="m.values.state === 'FAILED' ? 'text-bad' : 'text-quiet'">{{ m.values.problem }}</p>
      </div>
      <UBadge :color="states[m.values.state!]![1]" variant="outline" class="rounded-full bg-panel">{{ states[m.values.state!]![0] }}</UBadge>
    </li>
  </ul>
</template>
