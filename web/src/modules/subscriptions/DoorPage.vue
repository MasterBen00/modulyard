<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref, watch } from 'vue'
import { get, post } from '../../core/api'
import { formatMoment } from '../../core/format'
import PageHeader from '../../core/ui/PageHeader.vue'
import ScanBox from '../../core/ui/ScanBox.vue'
import { toast } from '../../core/ui/toast'
import type { Visit } from './shared'

interface Answer { in: boolean; reason: string | null; name: string | null; plan: string | null; left: number | null; note: string | null; card: string | null }
const client = useQueryClient()
const { data: doors, error } = useQuery({ queryKey: ['subscriptions', 'doors'], queryFn: () => get<{ id: string; name: string }[]>('/api/m/subscriptions/doors') })
const door = ref(localStorage.getItem('modulyard-door') ?? '')
watch(doors, (all) => { if (all && !all.some((d) => d.id === door.value)) door.value = all[0]?.id ?? '' }, { immediate: true })
watch(door, (d) => { localStorage.setItem('modulyard-door', d); answer.value = null })
const answer = ref<Answer | null>(null)
const { data: visits } = useQuery({ queryKey: computed(() => ['subscriptions', 'visits', door.value]), queryFn: () => get<Visit[]>(`/api/m/subscriptions/doors/${door.value}/visits`), enabled: computed(() => !!door.value), refetchInterval: 30_000 })
async function check(code: string) {
  answer.value = null
  try {
    answer.value = await post<Answer>(`/api/m/subscriptions/doors/${door.value}/check`, { code })
  } catch (e) {
    toast((e as Error).message, true)
  }
  await client.invalidateQueries({ queryKey: ['subscriptions', 'visits', door.value] })
}
</script>

<template>
  <PageHeader title="Check cards" note="Scan a membership card to see whether it may come in."><select v-if="doors && doors.length > 1" v-model="door" class="input w-auto" aria-label="Door or desk"><option v-for="d in doors" :key="d.id" :value="d.id">{{ d.name }}</option></select></PageHeader>
  <p v-if="error" role="alert" class="text-sm text-bad">{{ error.message }}</p>
  <USkeleton v-else-if="!doors" class="h-64 w-full rounded-xl" aria-label="Loading" />
  <p v-else-if="!doors.length" class="panel p-8 text-center text-sm text-quiet">There are no doors yet. <RouterLink class="link" to="/r/subscriptions.door/new">Add a door or desk</RouterLink></p>
  <div v-else class="grid items-start gap-4 lg:grid-cols-2">
    <section class="panel space-y-4 p-4 sm:p-5" aria-label="Card">
      <ScanBox :key="door" button="Check" @scan="check" />
      <div v-if="answer" role="status" class="rounded-xl p-6 text-center" :class="answer.in ? 'bg-success/10 text-success' : 'bg-bad/10 text-bad'">
        <UIcon :name="answer.in ? 'i-lucide-circle-check' : 'i-lucide-circle-x'" class="mx-auto mb-2 size-12" />
        <p class="text-xl font-semibold">{{ answer.in ? 'Come in' : 'Not today' }}</p>
        <p v-if="answer.reason" class="mt-1">{{ answer.reason }}</p>
        <div class="mt-3 text-ink"><p v-if="answer.name" class="font-medium break-words"><RouterLink v-if="answer.card" :to="`/r/subscriptions.card/${answer.card}`" class="hover:underline">{{ answer.name }}</RouterLink></p><p v-if="answer.plan" class="text-sm text-quiet">{{ answer.plan }}</p><p v-if="answer.left !== null" class="text-sm text-quiet">{{ answer.left === 1 ? '1 visit' : `${answer.left} visits` }} left in this period</p><p v-if="answer.note" class="mt-2 text-sm font-medium text-bad">{{ answer.note }}</p></div>
      </div>
      <p v-else class="rounded-xl border border-dashed border-line p-8 text-center text-sm text-quiet">The answer is shown here.</p>
    </section>
    <section class="panel p-4 text-sm sm:p-5" aria-label="Last visits">
      <h2 class="mb-3 font-semibold">Last visits</h2>
      <p v-if="!visits?.length" class="text-quiet">Nobody came yet.</p>
      <ul v-else class="divide-y divide-line"><li v-for="(v, i) in visits" :key="i" class="py-2.5"><span class="flex justify-between gap-3"><RouterLink :to="`/r/subscriptions.card/${v.card}`" class="link min-w-0 break-words">{{ v.name }}</RouterLink><span class="shrink-0 text-quiet">{{ formatMoment(v.at) }}</span></span><span v-if="v.refused" class="text-bad">{{ v.refused }}</span></li></ul>
    </section>
  </div>
</template>
