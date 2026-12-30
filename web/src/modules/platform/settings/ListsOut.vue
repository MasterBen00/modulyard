<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { get, post, remove } from '../../../core/api'
import { formatMoment, formatNumber } from '../../../core/format'
import { typesQuery } from '../../../core/records/types'
import { attempt, toast } from '../../../core/ui/toast'
import { often } from './syncs'

/** The lists that other systems read here or that go to the file server. */
interface Out { id: string; title: string; recordType: string; format: string; place: 'address' | 'files'; address: string | null; fileName: string | null; everyMinutes: number | null; nextAt: string | null; lastAt: string | null; lastRows: number | null; lastError: string | null }
const client = useQueryClient()
const types = useQuery(typesQuery)
const { data } = useQuery({ queryKey: ['connections', 'lists-out'], queryFn: () => get<Out[]>('/api/connections/lists-out') })
const refresh = () => client.invalidateQueries({ queryKey: ['connections', 'lists-out'] })
async function copy(text: string) { await navigator.clipboard.writeText(text); toast('Copied') }
async function another(o: Out) {
  if (!window.confirm('Make a new address? The old one stops at once.')) return
  await attempt(() => post(`/api/connections/lists-out/${o.id}/address`), 'There is a new address'); await refresh()
}
async function now(o: Out) { await attempt(() => post(`/api/connections/lists-out/${o.id}/now`), 'It is sent now'); await refresh() }
async function stop(o: Out) {
  if (!window.confirm(`Stop sending out "${o.title}"?`)) return
  await attempt(() => remove(`/api/connections/lists-out/${o.id}`), 'Stopped'); await refresh()
}
</script>

<template>
  <template v-if="data?.length">
    <h2 class="mt-8 mb-3 text-lg font-semibold">Lists that go out</h2>
    <ul class="panel max-w-4xl divide-y divide-line text-sm" aria-label="Lists that go out">
      <li v-for="o in data" :key="o.id" class="space-y-2 px-4 py-3">
        <div class="flex flex-wrap items-center justify-between gap-x-4 gap-y-1">
          <span class="min-w-0"><span class="font-medium">{{ o.title }}</span><span class="text-quiet">, {{ types.data.value?.find((t) => t.key === o.recordType)?.pluralTitle ?? o.recordType }} as {{ o.format.toUpperCase() }}<template v-if="o.fileName">, {{ o.fileName }}, {{ (often.find(([m]) => m === o.everyMinutes)?.[1] ?? `every ${o.everyMinutes} minutes`).toLowerCase() }}</template></span></span>
          <span :class="o.lastError ? 'text-bad' : 'text-quiet'">{{ o.lastError ?? (o.lastAt ? `${formatNumber(o.lastRows ?? 0)} rows, ${formatMoment(o.lastAt)}` : o.place === 'files' ? 'Not sent yet' : 'Nobody has read it yet') }}</span>
        </div>
        <div v-if="o.address" class="flex gap-2"><input class="input min-w-0 flex-1" readonly :value="o.address" :aria-label="`Address of ${o.title}`" @focus="($event.target as HTMLInputElement).select()" /><UButton color="neutral" variant="outline" icon="i-lucide-copy" aria-label="Copy the address" @click="copy(o.address)" /></div>
        <div class="flex flex-wrap gap-2">
          <UButton v-if="o.address" size="sm" color="neutral" variant="outline" @click="another(o)">New address</UButton>
          <UButton v-else size="sm" color="neutral" variant="outline" @click="now(o)">Send it now</UButton>
          <UButton size="sm" color="error" variant="ghost" @click="stop(o)">Stop</UButton>
        </div>
      </li>
    </ul>
  </template>
</template>
