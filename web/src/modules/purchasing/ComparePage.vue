<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { ref } from 'vue'
import { useRoute } from 'vue-router'
import { get, post } from '../../core/api'
import { formatDate, formatMoney, formatNumber } from '../../core/format'
import { can } from '../../core/session'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import PageHeader from '../../core/ui/PageHeader.vue'
import { attempt } from '../../core/ui/toast'

interface Bidder { quote: string; supplier: string; state: string; days: number | null; validUntil: string | null; net: string; total: string; complete: boolean; best: boolean }
interface Comparison { number: string; state: string; suppliers: Bidder[]; lines: { description: string; quantity: string; unit: string | null; offers: { quote: string; price: string | null; amount: string | null; best: boolean }[] }[] }
const id = useRoute().params.id as string
const client = useQueryClient()
const { data, error } = useQuery({ queryKey: ['compare', id], queryFn: () => get<Comparison>(`/api/purchasing/compare/${id}`), retry: false })
const choosing = ref<Bidder | null>(null)
async function choose() {
  const quote = choosing.value!.quote
  choosing.value = null
  if (await attempt(() => post(`/api/records/purchasing.supplier_quote/${quote}/actions/choose`), 'Order started')) await Promise.all([client.invalidateQueries({ queryKey: ['compare', id] }), client.invalidateQueries({ queryKey: ['list'] })])
}
</script>

<template>
  <PageHeader :title="`Quotes for ${data?.number ?? '…'}`" note="Amounts are before tax. The lowest one on each line is marked." :back="{ to: `/r/purchasing.quote_request/${id}`, title: 'Quote request' }" />
  <p v-if="error" role="alert" class="panel p-5 text-bad">{{ error.message }}</p>
  <USkeleton v-else-if="!data" class="h-72 w-full rounded-xl" />
  <div v-else class="panel overflow-x-auto">
    <table class="table">
      <thead><tr><th scope="col" class="min-w-48">Item</th><th scope="col" class="text-right">Quantity</th><th v-for="s in data.suppliers" :key="s.quote" scope="col" class="min-w-44 text-right"><RouterLink :to="`/r/purchasing.supplier_quote/${s.quote}`" class="link">{{ s.supplier }}</RouterLink></th></tr></thead>
      <tbody>
        <tr v-for="(l, i) in data.lines" :key="i">
          <th scope="row" class="text-left font-normal">{{ l.description }}</th><td class="text-right whitespace-nowrap tabular-nums">{{ formatNumber(l.quantity) }} {{ l.unit }}</td>
          <td v-for="o in l.offers" :key="o.quote" class="text-right tabular-nums" :class="o.best && 'bg-brand/10 font-medium'"><template v-if="o.amount !== null">{{ formatMoney(o.amount) }}<span class="block text-xs font-normal text-quiet">{{ formatMoney(o.price) }} each<span v-if="o.best">, lowest</span></span></template><span v-else class="text-quiet">Not offered</span></td>
        </tr>
        <tr class="font-semibold"><th scope="row" class="text-left">Total</th><td /><td v-for="s in data.suppliers" :key="s.quote" class="text-right tabular-nums" :class="s.best && 'bg-brand/10'"><template v-if="s.state !== 'WAITING'">{{ formatMoney(s.net) }}<span class="block text-xs font-normal text-quiet">{{ s.best ? 'Lowest for everything' : s.complete ? '' : 'Not everything' }}</span></template></td></tr>
        <tr><th scope="row" class="text-left font-normal">Delivery</th><td /><td v-for="s in data.suppliers" :key="s.quote" class="text-right">{{ s.days === null ? 'Not said' : `${s.days} days` }}</td></tr>
        <tr><th scope="row" class="text-left font-normal">Holds until</th><td /><td v-for="s in data.suppliers" :key="s.quote" class="text-right">{{ formatDate(s.validUntil) || 'Not said' }}</td></tr>
        <tr><td colspan="2" /><td v-for="s in data.suppliers" :key="s.quote" class="text-right">
          <UButton v-if="data.state === 'SENT' && s.state === 'RECEIVED' && can('purchasing.order.create')" @click="choosing = s">Choose</UButton>
          <span v-else class="text-sm text-quiet">{{ { WAITING: 'Waiting for prices', RECEIVED: 'Received', CHOSEN: 'Chosen', NOT_CHOSEN: 'Not chosen' }[s.state] }}</span>
        </td></tr>
      </tbody>
    </table>
  </div>
  <ModalDialog v-if="choosing" :title="`Choose ${choosing.supplier}?`" @close="choosing = null"><p class="mb-4 text-sm">This starts a draft order for {{ formatMoney(choosing.total) }}. The other quotes stay here to look back at.</p><UButton @click="choose">Start the order</UButton></ModalDialog>
</template>
