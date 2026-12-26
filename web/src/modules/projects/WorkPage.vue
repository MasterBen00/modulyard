<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { get } from '../../core/api'
import { formatMoney, formatNumber } from '../../core/format'
import { newWith } from '../../core/records/types'
import { can } from '../../core/session'
import PageHeader from '../../core/ui/PageHeader.vue'
import HeldMoney from './HeldMoney.vue'

/** The priced list of a building project: what was agreed, measured and billed. */
interface Work { id: string; code: string; name: string; section: string | null; unit: string; quantity: string; price: string | null; costPrice: string | null; measured: string; billed: string; waiting: string }
interface View { project: string; contactId: string | null; items: Work[]; holdPercent: string | null; holdUntil: string | null; held: { held: string; waiting: string } | null; seesMoney: boolean; bills: boolean }
const route = useRoute()
const id = computed(() => route.params.id as string)
const router = useRouter()
const client = useQueryClient()
const { data, error } = useQuery({ queryKey: computed(() => ['list', 'project-work', id.value]), queryFn: () => get<View>(`/api/projects/${id.value}/work`) })
const find = ref('')
const shown = computed(() => (data.value?.items ?? []).filter((w) => `${w.code} ${w.name} ${w.section ?? ''}`.toLowerCase().includes(find.value.toLowerCase())))
const sections = computed(() => {
  const all = new Map<string, Work[]>()
  for (const w of shown.value) all.set(w.section ?? '', [...(all.get(w.section ?? '') ?? []), w])
  return [...all]
})
const worth = (list: Work[], of: 'quantity' | 'measured') => list.reduce((sum, w) => sum + Number(w[of]) * Number(w.price ?? 0), 0)
const share = (w: Work) => (Number(w.quantity) ? (Number(w.measured) / Number(w.quantity)) * 100 : 0)
const toBill = computed(() => (data.value?.items ?? []).reduce((sum, w) => sum + Math.max(Number(w.measured) - Number(w.billed) - Number(w.waiting), 0) * Number(w.price ?? 0), 0))
const values = computed(() => ({ projectId: id.value }))
const labels = computed(() => ({ projectId: data.value?.project ?? '' }))
async function open(invoice: string) {
  await client.invalidateQueries({ queryKey: ['list'] })
  await router.push(`/r/accounting.invoice/${invoice}`)
}
</script>

<template>
  <PageHeader title="Work and quantities" :note="data?.project" :back="{ to: `/r/projects.project/${id}`, title: 'Project' }">
    <UButton v-if="can('projects.work_item.create')" color="neutral" variant="outline" icon="i-lucide-plus" :to="newWith('projects.work_item', values, labels)">Add work item</UButton>
    <UButton v-if="can('projects.measurement.create')" icon="i-lucide-ruler" :to="newWith('projects.measurement', values, labels)">Measure</UButton>
  </PageHeader>
  <p v-if="error" role="alert" class="panel p-5 text-bad">{{ error.message }}</p>
  <USkeleton v-else-if="!data" class="h-96 rounded-xl" aria-label="Loading" />
  <div v-else class="space-y-4">
    <div v-if="data.seesMoney && data.items.length" class="grid gap-3 sm:grid-cols-3">
      <div class="panel p-4"><p class="text-sm text-quiet">Agreed</p><p class="mt-1 text-xl font-semibold tabular-nums">{{ formatMoney(worth(data.items, 'quantity')) }}</p></div>
      <div class="panel p-4"><p class="text-sm text-quiet">Measured so far</p><p class="mt-1 text-xl font-semibold tabular-nums">{{ formatMoney(worth(data.items, 'measured')) }}</p></div>
      <HeldMoney v-if="data.held" title="Not billed yet" :amount="toBill" :held="data.held" who="The client holds back" :until="data.holdUntil" :base="`/api/projects/${id}`" bill="bill-measured" button="Make invoice" :may="data.bills" @made="open" />
    </div>
    <input v-if="data.items.length > 10" v-model="find" type="search" class="input max-w-sm" placeholder="Search work items" aria-label="Search work items" />
    <div v-if="data.items.length" class="panel overflow-x-auto">
      <table class="w-full text-sm">
        <thead class="text-quiet"><tr class="border-b border-line"><th class="px-4 py-3 text-left font-medium">Work</th><th class="px-4 py-3 text-right font-medium">Agreed</th><th class="px-4 py-3 text-right font-medium">Measured</th><th class="px-4 py-3 text-right font-medium">Billed</th><template v-if="data.seesMoney"><th class="px-4 py-3 text-right font-medium">Price</th><th class="px-4 py-3 text-right font-medium">Worth so far</th></template></tr></thead>
        <tbody v-for="[section, list] in sections" :key="section">
          <tr v-if="section" class="border-b border-line bg-raised"><th scope="rowgroup" :colspan="data.seesMoney ? 5 : 4" class="px-4 py-2 text-left font-semibold">{{ section }}</th><td v-if="data.seesMoney" class="px-4 py-2 text-right font-semibold tabular-nums">{{ formatMoney(worth(list, 'measured')) }}</td></tr>
          <tr v-for="w in list" :key="w.id" class="border-b border-line last:border-0">
            <td class="min-w-44 px-4 py-3"><RouterLink :to="`/r/projects.work_item/${w.id}`" class="link">{{ w.code }} {{ w.name }}</RouterLink></td>
            <td class="px-4 py-3 text-right whitespace-nowrap tabular-nums">{{ formatNumber(w.quantity) }} {{ w.unit }}</td>
            <td class="px-4 py-3 text-right whitespace-nowrap tabular-nums"><span :class="share(w) > 100.0001 && 'font-medium text-bad'">{{ formatNumber(w.measured) }}</span><span class="block text-xs" :class="share(w) > 100.0001 ? 'text-bad' : 'text-quiet'">{{ Math.round(share(w)) }}%{{ share(w) > 100.0001 ? ', more than agreed' : '' }}</span></td>
            <td class="px-4 py-3 text-right whitespace-nowrap tabular-nums">{{ formatNumber(w.billed) }}<span v-if="Number(w.waiting)" class="block text-xs text-quiet">{{ formatNumber(w.waiting) }} in a draft</span></td>
            <template v-if="data.seesMoney"><td class="px-4 py-3 text-right whitespace-nowrap tabular-nums">{{ w.price === null ? '' : formatMoney(w.price) }}</td><td class="px-4 py-3 text-right whitespace-nowrap tabular-nums">{{ formatMoney(Number(w.measured) * Number(w.price ?? 0)) }}</td></template>
          </tr>
        </tbody>
      </table>
      <p v-if="!shown.length" class="p-5 text-quiet">No work item fits.</p>
    </div>
    <div v-else class="panel p-8 text-center"><p class="font-medium">No work items yet</p><p class="mx-auto mt-1 max-w-md text-sm text-quiet">Write down each kind of work with its unit, the agreed quantity and the price. You can also <RouterLink to="/r/projects.work_item" class="link">import them from a file</RouterLink>. Then measure on site and make invoices from what was measured.</p></div>
  </div>
</template>
