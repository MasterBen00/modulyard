<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { get, post } from '../../core/api'
import { formatMoney } from '../../core/format'
import LinkInput from '../../core/records/LinkInput.vue'
import PageHeader from '../../core/ui/PageHeader.vue'
import { attempt, toast } from '../../core/ui/toast'

interface Low { item: string; itemName: string; warehouse: string; warehouseName: string; supplier: string | null; supplierName: string | null; amount: string; price: string | null }
const router = useRouter()
const client = useQueryClient()
const { data, error } = useQuery({ queryKey: ['low'], queryFn: () => get<Low[]>('/api/purchasing/low') })
const rows = ref<(Low & { chosen: boolean })[]>([])
watch(data, (low) => { rows.value = (low ?? []).map((l) => ({ ...l, chosen: !!l.supplier })) }, { immediate: true })
const chosen = computed(() => rows.value.filter((r) => r.chosen))
async function order() {
  let orders = 0
  const worked = await attempt(async () => { orders = (await post<{ orders: number }>('/api/purchasing/low', { rows: chosen.value.map(({ item, warehouse, supplier, amount }) => ({ item, warehouse, supplier, amount })) })).orders })
  if (!worked) return
  toast(orders === 1 ? 'One draft order made' : `${orders} draft orders made`)
  await Promise.all([client.invalidateQueries({ queryKey: ['low'] }), client.invalidateQueries({ queryKey: ['list'] })])
  await router.push('/r/purchasing.order')
}
</script>

<template>
  <PageHeader title="Running low" note="What will fall below its lowest amount, from the reorder rules. Draft orders are made for each supplier and warehouse.">
    <UButton v-if="rows.length" icon="i-lucide-shopping-basket" :disabled="!chosen.length" @click="order">Make draft orders</UButton>
  </PageHeader>
  <p v-if="error" role="alert" class="panel p-5 text-bad">{{ error.message }}</p>
  <UEmpty v-else-if="data && !rows.length" icon="i-lucide-circle-check" title="Nothing is running low" description="Set the lowest amount of an item under Stock, Reorder rules. What is already on order counts as coming." />
  <ul v-else class="panel divide-y divide-line text-sm">
    <li v-for="(r, i) in rows" :key="`${r.item} ${r.warehouse}`" class="grid items-center gap-3 px-4 py-3 sm:grid-cols-[1.5rem_minmax(0,1fr)_16rem_8rem_7rem]">
      <input v-model="r.chosen" type="checkbox" class="size-4 accent-brand" :aria-label="`Order ${r.itemName}`" />
      <div class="min-w-0"><RouterLink :to="`/r/catalogue.item/${r.item}`" class="font-medium break-words hover:underline">{{ r.itemName }}</RouterLink><p class="text-quiet">{{ r.warehouseName }}</p></div>
      <LinkInput :id="`supplier-${i}`" v-model="r.supplier" :label="r.supplierName ?? undefined" link-to="contacts.contact" where="supplier=true" :name="`Supplier for ${r.itemName}`" placeholder="Choose a supplier" />
      <input v-model="r.amount" class="input text-right tabular-nums" inputmode="decimal" :aria-label="`Quantity of ${r.itemName}`" />
      <span class="text-right text-quiet">{{ r.price ? `${formatMoney(r.price)} each` : 'No price yet' }}</span>
    </li>
  </ul>
</template>
