<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { get, post, remove } from '../../../core/api'
import { formatMoment } from '../../../core/format'
import { typesQuery } from '../../../core/records/types'
import PageHeader from '../../../core/ui/PageHeader.vue'
import PageProblem from '../../../core/ui/PageProblem.vue'
import { attempt } from '../../../core/ui/toast'
import { often, sum, type Item, type Run, type Sync, type SyncHealth } from './syncs'

const id = useRoute().params.id as string
const router = useRouter()
const client = useQueryClient()
const path = `/api/connections/syncs/${id}`
const { data, error } = useQuery({
  queryKey: ['connections', 'sync', id], queryFn: () => get<{ sync: Sync; runs: Run[]; items: Item[]; health: SyncHealth }>(path),
  refetchInterval: (q) => (q.state.data?.runs[0]?.status === 'running' ? 1500 : false),
})
const types = useQuery(typesQuery)
const type = computed(() => types.data.value?.find((t) => t.key === data.value?.sync.recordType))
const titles = (names: string[]) => names.map((n) => type.value?.fields.find((f) => f.name === n)?.title ?? n).join(', ')
const refresh = () => client.invalidateQueries({ queryKey: ['connections'] })
const run = async () => { await attempt(() => post(`${path}/run`), 'A read was requested'); await refresh() }
const again = async (items: string[] | null) => { await attempt(() => post(`${path}/again`, { items }), 'Trying again'); await refresh() }
const theirs = async (item: string) => { await attempt(() => post(`${path}/items/${item}/theirs`), 'Their value is here now'); await refresh() }
async function stop() {
  if (!window.confirm('Stop following this list? The records stay.')) return
  if (await attempt(() => remove(path), 'Stopped')) { await refresh(); await router.push('/settings/connections') }
}
const failed = computed(() => data.value?.items.filter((i) => i.status === 'failed') ?? [])
const work = { idle: 'No read in progress', queued: 'Waiting for a worker', retrying: 'Waiting to try again', running: 'Reading now', job_missing: 'The run has no active job' }
const kept = computed(() => data.value?.items.filter((i) => i.status !== 'failed') ?? [])
const selected = ref<string | null>(null)
const filter = ref('')
const page = ref(0)
const labels = { added: 'Added', changed: 'Changed', same: 'Unchanged', failed: 'Failed', left_out: 'Left out', gone: 'No longer in the list, archived here', kept: 'Local values kept' }
interface Outcome { outsideId: string; outcome: Exclude<keyof typeof labels, 'kept'>; recordId: string | null; kept: string[]; error: string | null }
const { data: reconciliation, error: reconciliationError } = useQuery({
  queryKey: computed(() => ['connections', 'sync-reconciliation', id, selected.value, filter.value, page.value]),
  queryFn: () => get<{ rows: Outcome[]; total: number }>(`${path}/runs/${selected.value}/reconciliation?page=${page.value}${filter.value ? `&outcome=${filter.value}` : ''}`),
  enabled: computed(() => !!selected.value), retry: false,
})
function select(run: string) {
  selected.value = selected.value === run ? null : run
  page.value = 0
  filter.value = ''
}
</script>

<template>
  <PageProblem v-if="error" :text="error.message" />
  <template v-else-if="data">
    <PageHeader :title="data.sync.feedTitle" :note="`From ${data.sync.service}. ${often.find(([m]) => m === data!.sync.everyMinutes)?.[1] ?? `Every ${data.sync.everyMinutes} minutes`}${data.sync.nextAt ? `, next ${formatMoment(data.sync.nextAt)}` : ''}.`" :back="{ to: '/settings/connections', title: 'Connections' }">
      <UButton color="error" variant="ghost" @click="stop">Stop</UButton>
      <UButton color="neutral" variant="outline" icon="i-lucide-pencil" :to="`/settings/connections/lists/${id}/change`">Change</UButton>
      <UButton icon="i-lucide-refresh-cw" :loading="data.runs[0]?.status === 'running'" @click="run">Read it now</UButton>
    </PageHeader>
    <dl class="panel mb-6 grid max-w-4xl gap-3 p-5 text-sm sm:grid-cols-3" aria-label="Sync diagnostics">
      <div><dt class="text-quiet">Current work</dt><dd>{{ work[data.health.work] }}</dd></div>
      <div v-if="data.health.nextAttemptAt"><dt class="text-quiet">Next attempt</dt><dd>{{ formatMoment(data.health.nextAttemptAt) }}</dd></div>
      <div><dt class="text-quiet">Last read without row errors</dt><dd>{{ data.health.lastCleanAt ? formatMoment(data.health.lastCleanAt) : 'None yet' }}</dd></div>
      <div v-if="data.health.scheduleOverdue"><dt class="text-quiet">Schedule</dt><dd class="text-bad">Overdue since {{ formatMoment(data.sync.nextAt) }}</dd></div>
    </dl>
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
    <ul v-else class="panel max-w-4xl divide-y divide-line text-sm">
      <li v-for="r in data.runs" :key="r.id" class="px-4 py-3">
        <div class="flex flex-wrap items-center justify-between gap-x-4 gap-y-1">
          <span>{{ formatMoment(r.startedAt) }}<template v-if="r.replayCount"> · Retry of {{ r.replayCount }} {{ r.replayCount === 1 ? 'item' : 'items' }}</template></span>
          <span :class="r.status === 'failed' ? 'text-bad' : 'text-quiet'">{{ r.status === 'running' ? 'Reading now' : r.status === 'failed' ? r.error : sum(r) }}</span>
          <UButton v-if="r.reconciled && r.status !== 'running'" size="sm" color="neutral" variant="outline" :aria-expanded="selected === r.id" @click="select(r.id)">Reconcile run</UButton>
        </div>
        <div v-if="selected === r.id" class="mt-3 space-y-3 border-t border-line pt-3">
          <p>{{ r.added + r.changed + r.same + r.failed + r.leftOut + r.gone }} items · {{ r.same }} unchanged</p>
          <label class="flex flex-wrap items-center gap-2">Outcome <select v-model="filter" class="input w-auto" @change="page = 0"><option value="">All outcomes</option><option v-for="(label, key) in labels" :key="key" :value="key">{{ label }}</option></select></label>
          <p v-if="reconciliationError" role="alert" class="text-bad">{{ reconciliationError.message }}</p>
          <p v-else-if="reconciliation && !reconciliation.total" class="text-quiet">No items have this outcome.</p>
          <ul v-else-if="reconciliation?.rows.length" class="divide-y divide-line">
            <li v-for="item in reconciliation.rows" :key="item.outsideId" class="py-2">
              <RouterLink v-if="item.recordId" class="link break-all" :to="`/r/${data.sync.recordType}/${item.recordId}`">{{ item.outsideId }}</RouterLink>
              <span v-else class="break-all">{{ item.outsideId }}</span> · {{ labels[item.outcome] }}
              <p v-if="item.kept.length" class="text-quiet">Local values kept for {{ titles(item.kept) }}</p>
              <p v-if="item.error" class="text-bad">{{ item.error }}</p>
            </li>
          </ul>
          <div v-if="reconciliation && reconciliation.total > 50" class="flex flex-wrap items-center gap-2">
            <UButton size="sm" variant="outline" color="neutral" :disabled="page === 0" @click="page--">Previous</UButton>
            <span>Page {{ page + 1 }}</span>
            <UButton size="sm" variant="outline" color="neutral" :disabled="(page + 1) * 50 >= reconciliation.total" @click="page++">Next</UButton>
          </div>
        </div>
      </li>
    </ul>
  </template>
  <USkeleton v-else class="h-64 max-w-4xl rounded-xl" aria-label="Loading" />
</template>
