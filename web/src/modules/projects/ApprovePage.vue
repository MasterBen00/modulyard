<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref, watch } from 'vue'
import { post } from '../../core/api'
import { formatDate, formatNumber } from '../../core/format'
import type { Rec } from '../../core/records/types'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import PageHeader from '../../core/ui/PageHeader.vue'
import { attempt } from '../../core/ui/toast'

const client = useQueryClient()
const { data, error } = useQuery({ queryKey: ['list', 'approve-time'], queryFn: () => post<{ rows: Rec[]; total: number }>('/api/records/projects.time/find', { filters: [{ field: 'state', operator: 'is', value: 'SENT' }], sort: 'date', size: 200 }) })
const people = computed(() => {
  const found = new Map<string, { name: string; rows: Rec[] }>()
  for (const r of data.value?.rows ?? []) {
    const id = r.values.userId as string
    if (!found.has(id)) found.set(id, { name: r.labels.userId ?? 'Someone', rows: [] })
    found.get(id)!.rows.push(r)
  }
  return [...found.entries()].map(([id, p]) => ({ id, ...p })).sort((a, b) => a.name.localeCompare(b.name))
})
const chosen = ref<string[]>([])
watch(data, () => { const left = new Set(data.value?.rows.map((r) => r.id)); chosen.value = chosen.value.filter((id) => left.has(id)) })
const all = (rows: Rec[]) => rows.every((r) => chosen.value.includes(r.id))
function choose(rows: Rec[]) {
  const ids = rows.map((r) => r.id)
  chosen.value = all(rows) ? chosen.value.filter((id) => !ids.includes(id)) : [...new Set([...chosen.value, ...ids])]
}
const sum = (rows: Rec[]) => formatNumber(Math.round(rows.reduce((n, r) => n + Number(r.values.hours), 0) * 100) / 100)
const picked = computed(() => (data.value?.rows ?? []).filter((r) => chosen.value.includes(r.id)))
const busy = ref(false)
const asking = ref(false)
const reason = ref('')
async function answer(kind: 'approve' | 'return') {
  busy.value = true
  if (await attempt(() => post(`/api/projects/time/${kind}`, { ids: chosen.value, reason: reason.value }), kind === 'approve' ? 'Approved' : 'Sent back')) { chosen.value = []; asking.value = false; reason.value = '' }
  await client.invalidateQueries({ queryKey: ['list'] })
  busy.value = false
}
</script>

<template>
  <PageHeader title="Approve time" note="Approved hours keep their price and cost from this moment, and can be billed.">
    <template v-if="people.length">
      <UButton color="neutral" variant="outline" icon="i-lucide-undo-2" :disabled="!chosen.length || busy" @click="asking = true">Send back</UButton>
      <UButton icon="i-lucide-check" :disabled="!chosen.length || busy" @click="answer('approve')">Approve{{ picked.length ? ` ${sum(picked)} hours` : '' }}</UButton>
    </template>
  </PageHeader>
  <p v-if="error" role="alert" class="panel p-5 text-bad">{{ error.message }}</p>
  <USkeleton v-else-if="!data" class="h-64 rounded-xl" aria-label="Loading" />
  <UEmpty v-else-if="!people.length" icon="i-lucide-circle-check" title="Nothing waits for approval" description="When someone sends their week, it appears here." />
  <template v-else>
    <section v-for="p in people" :key="p.id" class="panel mb-6 text-sm" :aria-label="p.name">
      <label class="flex items-center gap-3 border-b border-line px-4 py-3"><input type="checkbox" :checked="all(p.rows)" :aria-label="`All of ${p.name}`" @change="choose(p.rows)" /><span class="flex-1 font-semibold">{{ p.name }}</span><span class="tabular-nums">{{ sum(p.rows) }} hours</span></label>
      <ul class="divide-y divide-line">
        <li v-for="r in p.rows" :key="r.id" class="grid grid-cols-[auto_minmax(0,1fr)_auto] items-start gap-x-3 px-4 py-2.5 md:grid-cols-[auto_7rem_minmax(0,1fr)_minmax(0,1fr)_auto]">
          <input v-model="chosen" type="checkbox" :value="r.id" class="row-span-2 mt-0.5 md:row-span-1" :aria-label="`${p.name}, ${formatDate(r.values.date as string)}, ${r.labels.projectId}`" />
          <RouterLink :to="`/r/projects.time/${r.id}`" class="link">{{ formatDate(r.values.date as string) }}</RouterLink>
          <span class="col-start-2 min-w-0 break-words md:col-start-auto">{{ r.labels.projectId }}<span v-if="r.labels.taskId" class="text-quiet">: {{ r.labels.taskId }}</span></span>
          <span class="col-start-2 min-w-0 break-words text-quiet md:col-start-auto">{{ r.values.note }}<template v-if="r.values.correctsId"> (correction)</template></span>
          <span class="col-start-3 row-start-1 text-right tabular-nums md:col-start-auto md:row-start-auto">{{ formatNumber(r.values.hours as string) }}<span v-if="r.values.notBillable" class="block text-quiet">not billable</span></span>
        </li>
      </ul>
    </section>
    <p v-if="data.total > data.rows.length" class="text-sm text-quiet">These are the first {{ data.rows.length }} of {{ formatNumber(data.total) }}.</p>
  </template>
  <ModalDialog v-if="asking" title="Send back" @close="asking = false">
    <form class="space-y-4" @submit.prevent="answer('return')">
      <label class="block text-sm font-medium">What should change?<textarea v-model="reason" class="input mt-1.5 min-h-20 font-normal" maxlength="500" /></label>
      <UButton type="submit" :disabled="busy">Send back</UButton>
    </form>
  </ModalDialog>
</template>
