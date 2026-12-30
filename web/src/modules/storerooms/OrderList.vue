<script setup lang="ts">
import { post } from '../../core/api'
import { formatDate } from '../../core/format'
import { can } from '../../core/session'
import { attempt } from '../../core/ui/toast'
import { ORDERS, ORDER_STATES, many, type Order } from './kit'
import { useRefresh } from './side'

defineProps<{ orders: Order[]; showCustomer?: boolean }>()
const refresh = useRefresh()
const store = can('storerooms.store.work')
async function act(o: Order, what: 'done' | 'cancel') { if (await attempt(() => post(`/api/storerooms/orders/${o.id}/${what}`), what === 'done' ? 'Done' : 'Cancelled')) await refresh() }
</script>

<template>
  <ul class="divide-y divide-line"><li v-for="o in orders" :key="o.id" class="flex flex-wrap items-center justify-between gap-x-4 gap-y-2 py-2"><div class="min-w-0"><RouterLink :to="`/r/storerooms.store_order/${o.id}`" class="link font-medium">{{ ORDERS[o.kind] }} {{ many(o.quantity, 'box', 'boxes') }}</RouterLink><p class="text-quiet break-words"><template v-if="showCustomer">{{ o.customer }}, </template>{{ o.goodsNumber }}, {{ o.place }}</p><p v-if="o.note" class="break-words">{{ o.note }}</p></div>
    <div v-if="o.state === 'ASKED' && store" class="flex gap-2"><UButton size="sm" color="neutral" variant="ghost" :aria-label="`Cancel ${o.number}`" @click="act(o, 'cancel')">Cancel</UButton><UButton size="sm" color="neutral" variant="outline" :aria-label="`Done: ${o.number}`" @click="act(o, 'done')">Done</UButton></div><p v-else class="text-quiet">{{ ORDER_STATES[o.state] }}<template v-if="o.doneOn"> {{ formatDate(o.doneOn) }}</template></p></li></ul>
</template>
