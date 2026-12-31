<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get, post } from '../../core/api'
import { formatDate, formatMoney, formatNumber } from '../../core/format'
import LinkInput from '../../core/records/LinkInput.vue'
import { newWith, type Rec, type RecordType } from '../../core/records/types'
import { can, canAll } from '../../core/session'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import { attempt, toast } from '../../core/ui/toast'

/** What was bought for this project, asset or customer order, and what is still to buy. */
const props = defineProps<{ type: RecordType; record: Rec }>()
interface Need { item: string; name: string; unit: string; needed: string; ordered: string; missing: string; free: string | null; supplier: string | null; supplierName: string | null; price: string | null }
interface View { orders: { id: string; number: string; supplier: string; state: string; date: string; expectedOn: string | null; total: string | null }[]; total: string; needs: Need[]; straight: boolean }
const client = useQueryClient()
const path = computed(() => `/api/purchasing/bought-for/${props.type.key}/${props.record.id}`)
const { data } = useQuery({ queryKey: computed(() => ['bought-for', props.type.key, props.record.id, props.record.version]), queryFn: () => get<View>(path.value), enabled: canAll('purchasing.order.view'), retry: false })
const states: Record<string, string> = { DRAFT: 'Draft', WAITING: 'Waiting for approval', ORDERED: 'Ordered', DONE: 'Finished' }
const missing = computed(() => data.value?.needs.filter((n) => Number(n.missing) > 0) ?? [])
const field = computed(() => ({ 'projects.project': 'projectId', 'assets.asset': 'assetId' })[props.type.key] ?? 'salesOrderId')
const add = computed(() => newWith('purchasing.order', { [field.value]: props.record.id }, { [field.value]: String(props.record.values[props.type.nameField] ?? '') }))
const rows = ref<(Need & { chosen: boolean; amount: string })[] | null>(null)
const straight = ref(false)
const open = () => { straight.value = false; rows.value = missing.value.map((n) => ({ ...n, amount: String(Number(n.missing)), chosen: n.free === null || Number(n.free) < Number(n.missing) })) }
async function buy() {
  let made = 0
  const chosen = rows.value!.filter((r) => r.chosen).map(({ item, supplier, amount }) => ({ item, supplier, amount: amount.replaceAll(',', '') }))
  if (!(await attempt(async () => { made = (await post<{ orders: number }>(path.value, { rows: chosen, straight: straight.value })).orders }))) return
  rows.value = null
  toast(made === 1 ? 'One draft order made' : `${made} draft orders made`)
  await Promise.all([client.invalidateQueries({ queryKey: ['bought-for'] }), client.invalidateQueries({ queryKey: ['list'] })])
}
</script>

<template>
  <section v-if="data && (data.orders.length || data.needs.length || can('purchasing.order.create'))" class="panel p-5 text-sm" aria-label="Bought for this">
    <div class="flex flex-wrap items-center justify-between gap-2">
      <h2 class="font-semibold">Bought for this</h2>
      <div v-if="can('purchasing.order.create')" class="flex gap-2"><UButton v-if="missing.length" size="sm" @click="open">Buy what is missing</UButton><UButton size="sm" color="neutral" variant="outline" :to="add">New order</UButton></div>
    </div>
    <p v-if="!data.orders.length" class="mt-2 text-quiet">Nothing was bought for this yet.</p>
    <ul v-else class="mt-2 divide-y divide-line">
      <li v-for="o in data.orders" :key="o.id" class="flex flex-wrap justify-between gap-x-4 py-2"><RouterLink :to="`/r/purchasing.order/${o.id}`" class="font-medium hover:text-brand hover:underline">{{ o.number === 'Draft' ? 'Draft order' : o.number }}, {{ o.supplier }}</RouterLink><span class="text-quiet">{{ states[o.state] ?? o.state }}<template v-if="o.expectedOn && o.state === 'ORDERED'">, expected {{ formatDate(o.expectedOn) }}</template>, <span class="tabular-nums">{{ formatMoney(o.total ?? '0') }}</span></span></li>
      <li v-if="data.orders.length > 1" class="flex justify-between py-2 font-medium"><span>Together, before tax</span><span class="tabular-nums">{{ formatMoney(data.total) }}</span></li>
    </ul>
    <ModalDialog v-if="rows" title="Buy what is missing" wide @close="rows = null">
      <p class="mb-3 text-quiet">One draft order is made for each supplier. What is free in stock already is not ticked.</p>
      <ul class="divide-y divide-line">
        <li v-for="(r, i) in rows" :key="r.item" class="grid items-center gap-3 py-3 sm:grid-cols-[1.5rem_minmax(0,1fr)_14rem_6rem]">
          <input v-model="r.chosen" type="checkbox" class="size-4 accent-brand" :aria-label="`Order ${r.name}`" />
          <div class="min-w-0"><p class="font-medium break-words">{{ r.name }}</p><p class="text-quiet">{{ formatNumber(r.missing) }} {{ r.unit }} missing<template v-if="r.free !== null">, {{ formatNumber(r.free) }} free in stock</template><template v-if="r.price">, {{ formatMoney(r.price) }} each</template></p></div>
          <LinkInput :id="`buy-from-${i}`" v-model="r.supplier" :label="r.supplierName ?? undefined" link-to="contacts.contact" where="supplier=true" :name="`Supplier for ${r.name}`" placeholder="Choose a supplier" />
          <input v-model="r.amount" class="input text-right tabular-nums" inputmode="decimal" :aria-label="`Amount of ${r.name}`" />
        </li>
      </ul>
      <label v-if="data.straight" class="mt-3 flex items-center gap-2"><input v-model="straight" type="checkbox" class="size-4 accent-brand" />The supplier sends it straight to the customer</label>
      <UButton class="mt-4" :disabled="!rows.some((r) => r.chosen)" @click="buy">Make draft orders</UButton>
    </ModalDialog>
  </section>
</template>
