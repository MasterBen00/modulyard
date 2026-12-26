<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { get, post, remove } from '../../../core/api'
import { formatMoment } from '../../../core/format'
import { typesQuery } from '../../../core/records/types'
import PageHeader from '../../../core/ui/PageHeader.vue'
import { attempt } from '../../../core/ui/toast'
import { often, sum, type Item, type Run, type Sync } from './syncs'

const id = useRoute().params.id as string
const router = useRouter()
const client = useQueryClient()
const path = `/api/connections/syncs/${id}`
const { data, error } = useQuery({
  queryKey: ['connections', 'sync', id], queryFn: () => get<{ sync: Sync; runs: Run[]; items: Item[] }>(path),
  refetchInterval: (q) => (q.state.data?.runs[0]?.status === 'running' ? 1500 : false),
})
const types = useQuery(typesQuery)
const type = computed(() => types.data.value?.find((t) => t.key === data.value?.sync.recordType))
const titles = (names: string[]) => names.map((n) => type.value?.fields.find((f) => f.name === n)?.title ?? n).join(', ')
const refresh = () => client.invalidateQueries({ queryKey: ['connections'] })
const run = async () => { await attempt(() => post(`${path}/run`), 'It is reading the list now'); await refresh() }
const again = async (items: string[] | null) => { await attempt(() => post(`${path}/again`, { items }), 'Trying again'); await refresh() }
const theirs = async (item: string) => { await attempt(() => post(`${path}/items/${item}/theirs`), 'Their value is here now'); await refresh() }
async function stop() {
  if (!window.confirm('Stop following this list? The records stay.')) return
  if (await attempt(() => remove(path), 'Stopped')) { await refresh(); await router.push('/settings/connections') }
}
const failed = computed(() => data.value?.items.filter((i) => i.status === 'failed') ?? [])
const kept = computed(() => data.value?.items.filter((i) => i.status !== 'failed') ?? [])
</script>

<template>
  <p v-if="error" role="alert" class="text-bad">{{ error.message }}</p>
  <template v-else-if="data">
    <PageHeader :title="data.sync.feedTitle" :note="`From ${data.sync.service}. ${often.find(([m]) => m === data!.sync.everyMinutes)?.[1] ?? `Every ${data.sync.everyMinutes} minutes`}${data.sync.nextAt ? `, next ${formatMoment(data.sync.nextAt)}` : ''}.`" :back="{ to: '/settings/connections', title: 'Connections' }">
      <UButton color="error" variant="ghost" @click="stop">Stop</UButton>
      <UButton color="neutral" variant="outline" icon="i-lucide-pencil" :to="`/settings/connections/lists/${id}/change`">Change</UButton>
      <UButton icon="i-lucide-refresh-cw" :loading="data.runs[0]?.status === 'running'" @click="run">Read it now</UButton>
    </PageHeader>
    <section v-if="failed.length" class="panel mb-6 max-w-4xl p-5" aria-label="With a problem">
      <div class="flex flex-wrap items-center justify-between gap-3"><h2 class="font-semibold">{{ data.sync.failed }} with a problem</h2><UButton color="neutral" variant="outline" icon="i-lucide-rotate-cw" @click="again(null)">Try all again</UButton></div>
      <ul class="mt-3 divide-y divide-line text-sm"><li v-for="i in failed" :key="i.id" class="flex flex-wrap items-center justify-between gap-3 py-2.5"><span class="min-w-0"><span class="font-medium">{{ i.outsideId }}</span><span class="block break-words text-bad">{{ i.error }}</span></span><UButton size="sm" color="neutral" variant="ghost" :aria-label="`Try ${i.outsideId} again`" @click="again([i.id])">Try again</UButton></li></ul>
    </section>
    <section v-if="kept.length" class="panel mb-6 max-w-4xl p-5" aria-label="Changed on both sides">
      <h2 class="font-semibold">Changed on both sides</h2><p class="mt-1 text-sm text-quiet">Your value stayed. Theirs is different.</p>
      <ul class="mt-3 divide-y divide-line text-sm"><li v-for="i in kept" :key="i.id" class="flex flex-wrap items-center justify-between gap-3 py-2.5"><span><RouterLink :to="`/r/${data.sync.recordType}/${i.recordId}`" class="link">{{ i.outsideId }}</RouterLink>: {{ titles(i.kept) }}</span><UButton color="neutral" variant="outline" :aria-label="`Use their value for ${i.outsideId}`" @click="theirs(i.id)">Use theirs</UButton></li></ul>
    </section>
    <h2 class="mb-3 text-lg font-semibold">What happened</h2>
    <p v-if="!data.runs.length" class="text-sm text-quiet">It has not started yet.</p>
    <ul v-else class="panel max-w-4xl divide-y divide-line text-sm"><li v-for="r in data.runs" :key="r.id" class="flex flex-wrap justify-between gap-x-4 gap-y-1 px-4 py-3"><span>{{ formatMoment(r.startedAt) }}</span><span :class="r.status === 'failed' ? 'text-bad' : 'text-quiet'">{{ r.status === 'running' ? 'Reading now' : r.status === 'failed' ? r.error : sum(r) }}</span></li></ul>
  </template>
  <USkeleton v-else class="h-64 max-w-4xl rounded-xl" aria-label="Loading" />
</template>
