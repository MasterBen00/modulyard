<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { get } from '../../core/api'
import { formatDate } from '../../core/format'
import { newWith } from '../../core/records/types'
import { can } from '../../core/session'
import PageHeader from '../../core/ui/PageHeader.vue'
import { plain } from './kit'

/** What agreed repairs need and the warehouse does not have. */
interface Short { item: string; name: string; needed: string; free: string | null; incoming: string | null; nextOn: string | null; jobs: { id: string; number: string; quantity: string }[] }
const { data, error } = useQuery({ queryKey: ['repairs', 'parts'], queryFn: () => get<Short[]>('/api/repairs/parts') })
const toBuy = (s: Short) => Math.max(0, Number(s.needed) - Number(s.free ?? 0) - Number(s.incoming ?? 0))
</script>

<template>
  <PageHeader title="Missing parts" note="What repairs need that customers agreed to, and what is not in the warehouse." />
  <p v-if="error && !data" role="alert" class="text-bad">{{ error.message }}</p>
  <USkeleton v-else-if="!data" class="h-64 w-full rounded-xl" aria-label="Loading" />
  <p v-else-if="!data.length" class="panel p-6 text-sm">Nothing is missing. All parts for agreed repairs are here.</p>
  <ul v-else class="space-y-3 text-sm"><li v-for="s in data" :key="s.item" class="panel p-4">
    <div class="flex flex-wrap items-start justify-between gap-3"><div><RouterLink :to="`/r/catalogue.item/${s.item}`" class="link font-medium">{{ s.name }}</RouterLink>
      <p class="mt-1 text-quiet">{{ plain(s.needed) }} needed<template v-if="s.free !== null">, {{ plain(s.free) }} here</template><template v-if="Number(s.incoming)">, {{ plain(s.incoming) }} on the way{{ s.nextOn ? ` for ${formatDate(s.nextOn)}` : '' }}</template></p></div>
      <UButton v-if="toBuy(s) && can('purchasing.order.create')" size="sm" icon="i-lucide-shopping-cart" :to="newWith('purchasing.order', { lines: [{ itemId: s.item, quantity: String(toBuy(s)) }] }, { itemId: s.name })">Order {{ toBuy(s) }}</UButton></div>
    <p class="mt-2">For <template v-for="(j, i) in s.jobs" :key="j.id">{{ i ? ', ' : '' }}<RouterLink :to="`/r/repairs.job/${j.id}`" class="link">{{ j.number }}</RouterLink>{{ Number(j.quantity) > 1 ? ` (${plain(j.quantity)})` : '' }}</template></p>
  </li></ul>
</template>
