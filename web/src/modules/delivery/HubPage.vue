<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { get, post } from '../../core/api'
import { formatMoment } from '../../core/format'
import LinkInput from '../../core/records/LinkInput.vue'
import { attempt } from '../../core/ui/toast'
import PageHeader from '../../core/ui/PageHeader.vue'
import ScanBox from '../../core/ui/ScanBox.vue'
import BagList from './BagList.vue'
import type { BagView, Lying } from './types'

/** Scan what comes in. The screen says in large words where it goes next. */
interface Said { tone: 'GOOD' | 'WAIT' | 'BAD'; title: string; text: string; toward: string | null; bag: string | null }
interface HubView { name: string; here: number; toDeliver: number; unknown: number; leaving: BagView[]; coming: BagView[]; old: Lying[] }
const route = useRoute(), router = useRouter(), client = useQueryClient()
const hub = computed(() => String(route.query.hub ?? localStorage.getItem('modulyard-hub') ?? '') || null)
const query = useQuery({ queryKey: computed(() => ['hub', hub.value]), queryFn: () => get<HubView>(`/api/delivery/hubs/${hub.value}`), enabled: computed(() => !!hub.value), refetchInterval: 30000, retry: false })
const said = ref<(Said & { at: number })[]>([])
function choose(id: string | null) {
  if (id) localStorage.setItem('modulyard-hub', id)
  else localStorage.removeItem('modulyard-hub')
  said.value = []
  router.replace({ query: id ? { hub: id } : {} })
}
let turn = Promise.resolve()
function scan(code: string) {
  // One after the other, so quick scans show in order.
  turn = turn.then(async () => {
    await attempt(async () => {
      const answer = await post<Said>(`/api/delivery/hubs/${hub.value}/scan`, { code })
      said.value = [{ ...answer, at: Date.now() + Math.random() }, ...said.value].slice(0, 30)
      if (answer.tone !== 'GOOD') navigator.vibrate?.([80, 60, 80])
    })
    client.invalidateQueries({ queryKey: ['hub', hub.value] })
  })
}
const looks = { GOOD: ['i-lucide-check', 'border-success'], WAIT: ['i-lucide-hand', 'border-warning'], BAD: ['i-lucide-x', 'border-error'] } as const
</script>

<template>
  <PageHeader title="Scan at a hub" note="Scan each bag and parcel that comes in. It goes into the bag for the next hub by itself." />
  <div class="mb-5 max-w-sm"><label for="hub" class="mb-1 block text-sm font-medium">You are at</label><LinkInput id="hub" :model-value="hub" link-to="delivery.hub" :label="query.data.value?.name" name="You are at" @update:model-value="choose" /></div>
  <p v-if="hub && query.isError.value" class="text-sm text-quiet">This hub is not there any more. Choose another one.</p>
  <div v-else-if="hub && query.data.value" class="grid items-start gap-6 lg:grid-cols-[minmax(0,1fr)_minmax(0,1fr)]">
    <section class="panel space-y-4 p-5" aria-label="Scan">
      <ScanBox button="Scan" @scan="scan" />
      <div v-if="said[0]" class="rounded-lg border-2 p-4" :class="looks[said[0].tone][1]" role="status">
        <p class="flex items-center gap-2 text-sm text-quiet"><UIcon :name="looks[said[0].tone][0]" class="size-5 shrink-0" />{{ said[0].title }}</p>
        <p v-if="said[0].toward" class="mt-1 text-3xl font-semibold break-words">{{ said[0].toward }}</p>
        <p class="mt-1" :class="!said[0].toward && 'text-xl font-semibold'">{{ said[0].text }}</p>
      </div>
      <ul v-if="said.length > 1" class="divide-y divide-line text-sm"><li v-for="s in said.slice(1)" :key="s.at" class="flex gap-2 py-2"><UIcon :name="looks[s.tone][0]" class="mt-0.5 size-4 shrink-0" /><span class="min-w-0"><b class="font-medium">{{ s.title }}</b> <span class="text-quiet">{{ s.text }}</span></span></li></ul>
    </section>
    <div class="space-y-6">
      <dl class="panel grid grid-cols-3 gap-3 p-5 text-sm"><div><dt class="text-quiet">Parcels here</dt><dd class="text-2xl font-semibold tabular-nums">{{ query.data.value.here }}</dd></div><div><dt class="text-quiet">To deliver from here</dt><dd class="text-2xl font-semibold tabular-nums">{{ query.data.value.toDeliver }}</dd></div><div><dt class="text-quiet">No known way</dt><dd class="text-2xl font-semibold tabular-nums">{{ query.data.value.unknown }}</dd></div></dl>
      <section class="panel p-5"><h2 class="font-semibold">Bags to send</h2><BagList :bags="query.data.value.leaving" way="to" empty="Nothing to send yet." /></section>
      <section class="panel p-5"><h2 class="font-semibold">Bags on their way here</h2><BagList :bags="query.data.value.coming" way="from" empty="Nothing is on its way." /></section>
      <section v-if="query.data.value.old.length" class="panel p-5"><h2 class="font-semibold">Here for more than a day</h2>
        <ul class="mt-2 divide-y divide-line text-sm"><li v-for="p in query.data.value.old" :key="p.code" class="flex justify-between gap-3 py-2"><RouterLink :to="`/r/delivery.job/${p.job}`" class="link">{{ p.code }}</RouterLink><span class="text-right text-quiet">{{ p.toward ?? 'No known way' }}, since {{ formatMoment(p.since) }}</span></li></ul>
      </section>
    </div>
  </div>
</template>
