<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref, watch } from 'vue'
import { get, post } from '../../core/api'
import { formatDate, formatMoney } from '../../core/format'
import { newWith, type Rec } from '../../core/records/types'
import { can } from '../../core/session'
import { attempt, toast } from '../../core/ui/toast'
import { useRefresh } from './kit'

type Kind = 'LOCAL' | 'TRANSFER' | 'SUBSTITUTE' | 'SUPPLIER'
interface Option {
  kind: Kind; unit: string; unitName: string; itemName: string; sourceName: string | null
  supplierHire: string | null; transferOn: string | null; rent: string; directCost: string | null; afterDirectCost: string | null
}
interface Comparison { version: number; item: string | null; itemName: string; from: string; until: string; options: Option[] }
interface Move { id: string; unit: string; destination: string; on: string; arrived: boolean }

const props = defineProps<{ record: Rec; editable: boolean }>()
const refresh = useRefresh()
const path = computed(() => `/api/rental/contracts/${props.record.id}/recovery`)
const open = ref(false)
const busy = ref(false)
const quote = computed(() => props.record.values.state === 'QUOTE')
const mayPlan = computed(() => quote.value && props.editable && !props.record.archived && can('rental.recovery.plan'))
watch(() => props.record.id, () => { open.value = false })
const { data: moves } = useQuery({
  queryKey: computed(() => ['rental', 'recovery-moves', props.record.id, props.record.version]),
  queryFn: () => get<Move[]>(`${path.value}/moves`),
  enabled: computed(() => !quote.value),
})
const { data: comparison, error, isFetching, refetch } = useQuery({
  queryKey: computed(() => ['rental', 'recovery-options', props.record.id, props.record.version]),
  queryFn: () => get<Comparison>(path.value),
  enabled: computed(() => mayPlan.value && open.value),
})
const labels: Record<Kind, string> = { LOCAL: 'Available at pickup', TRANSFER: 'Branch transfer', SUBSTITUTE: 'Compatible substitute', SUPPLIER: 'Agreed supplier hire' }

async function useOption(option: Option, version: number) {
  busy.value = true
  await attempt(async () => {
    await post(path.value, { kind: option.kind, unit: option.unit, version })
    open.value = false
    await refresh()
    toast(option.kind === 'SUBSTITUTE' ? 'Quote updated. Review the new terms before reserving.' : 'Unit reserved')
  })
  busy.value = false
}
</script>

<template>
  <section v-if="mayPlan || moves?.length" class="panel p-4 text-sm" aria-label="Shortage recovery">
    <h2 class="font-semibold">Shortage recovery</h2>
    <ul v-if="moves?.length" class="mt-2 space-y-2">
      <li v-for="move in moves" :key="move.id">
        {{ move.unit }} · {{ move.destination }} · {{ formatDate(move.on) }}.
        <span v-if="move.arrived">Arrival confirmed.</span>
        <RouterLink v-else-if="can('rental.block.view')" class="link" :to="`/r/rental.block/${move.id}`">Transfer awaiting arrival</RouterLink>
        <span v-else>Transfer awaiting arrival.</span>
      </li>
    </ul>
    <template v-if="mayPlan">
      <UButton class="mt-2" color="neutral" variant="outline" :aria-expanded="open" @click="open = !open">{{ open ? 'Hide options' : 'Compare recovery options' }}</UButton>
      <div v-if="open" class="mt-3 space-y-3">
        <p v-if="error" role="alert" class="text-bad">{{ error.message }}</p>
        <p v-else-if="!comparison && isFetching" role="status">Checking availability…</p>
        <p v-else-if="comparison && !comparison.item" class="text-quiet">Recovery is available for quotes containing one individually tracked unit without included items.</p>
        <template v-else-if="comparison?.item">
          <p class="text-quiet">Available options for {{ comparison.itemName }}. Estimated rent less known direct costs excludes other expenses.</p>
          <p v-if="!comparison.options.length">No units fit the quote dates and branches.</p>
          <ul v-else class="divide-y divide-line border-y border-line">
            <li v-for="option in comparison.options" :key="option.unit" class="space-y-1.5 py-3">
              <p class="font-medium">{{ labels[option.kind] }} · {{ option.unitName }}</p>
              <p>{{ option.itemName }}<template v-if="option.sourceName"> · {{ option.sourceName }}</template><template v-if="option.transferOn"> · Move {{ formatDate(option.transferOn) }}</template></p>
              <dl class="flex flex-wrap gap-x-4 gap-y-1 text-xs tabular-nums">
                <div><dt class="inline text-quiet">Rent </dt><dd class="inline">{{ formatMoney(option.rent) }}</dd></div>
                <div><dt class="inline text-quiet">Direct cost </dt><dd class="inline">{{ option.directCost === null ? 'Unknown' : formatMoney(option.directCost) }}</dd></div>
                <div v-if="option.afterDirectCost !== null"><dt class="inline text-quiet">Rent less direct cost </dt><dd class="inline">{{ formatMoney(option.afterDirectCost) }}</dd></div>
              </dl>
              <div class="flex flex-wrap items-center gap-2">
                <UButton size="sm" color="neutral" variant="outline" :disabled="busy || isFetching" @click="useOption(option, comparison.version)">
                  {{ option.kind === 'TRANSFER' ? 'Reserve and plan transfer' : option.kind === 'SUBSTITUTE' ? 'Use substitute in quote' : 'Reserve unit' }}
                </UButton>
                <RouterLink v-if="option.supplierHire && can('rental.hired_in.view')" class="link" :to="`/r/rental.hired_in/${option.supplierHire}`">Supplier hire</RouterLink>
              </div>
            </li>
          </ul>
          <div class="flex flex-wrap items-center gap-2">
            <UButton v-if="can('rental.hired_in.create')" size="sm" color="neutral" variant="outline"
              :to="newWith('rental.hired_in', { itemId: comparison.item, quantity: 1, startsOn: comparison.from, endsOn: comparison.until }, { itemId: comparison.itemName })">Record supplier quote</UButton>
            <UButton size="sm" color="neutral" variant="ghost" :disabled="busy || isFetching" @click="refetch()">Refresh options</UButton>
          </div>
        </template>
      </div>
    </template>
  </section>
</template>
