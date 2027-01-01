<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { get, post } from '../../core/api'
import { formatMoment, formatMoney } from '../../core/format'
import { can, company } from '../../core/session'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import PageHeader from '../../core/ui/PageHeader.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'
import { newKey } from '../../core/offline'
import { typed, useRefresh } from './stops'
import type { CashEntry, Purse } from './types'

/** Cash that drivers collected: who has how much, and taking it from them. */
const route = useRoute()
const router = useRouter()
const refresh = useRefresh()
const form = useForm()
const { data, error } = useQuery({ queryKey: ['delivery', 'cash'], queryFn: () => get<Purse[]>('/api/delivery/cash') })
const who = computed(() => (route.query.driver as string | undefined) ?? data.value?.[0]?.driver)
const one = useQuery({ queryKey: computed(() => ['delivery', 'cash', who.value]), queryFn: () => get<{ purse: Purse; entries: CashEntry[] }>(`/api/delivery/cash/${who.value}`), enabled: computed(() => !!who.value) })
const taking = ref<{ purse: Purse; amount: string; note: string; key: string } | null>(null)
const take = (purse: Purse) => (taking.value = { purse, amount: purse.held, note: '', key: newKey() })
async function save() {
  const t = taking.value!
  if (!(await form.submit(() => post('/api/delivery/handovers', { driver: t.purse.driver, amount: typed(t.amount), note: t.note || null, key: t.key })))) return
  toast('Received')
  taking.value = null
  await refresh()
}
const old = (since: string | null) => !!since && Date.now() - Date.parse(since) > 86_400_000
</script>

<template>
  <PageHeader title="Driver cash" note="What drivers collected at the door is what they handed over plus what they still have." />
  <p v-if="error" role="alert" class="panel p-5 text-bad">{{ error.message }}</p>
  <USkeleton v-else-if="!data" class="h-72 rounded-xl" aria-label="Loading" />
  <div v-else-if="!data.length" class="panel p-8 text-center"><h2 class="font-semibold">No cash yet</h2><p class="mt-1 text-sm text-quiet">When a driver collects cash at the door, it shows up here.</p></div>
  <div v-else class="grid items-start gap-4 lg:grid-cols-[minmax(0,1fr)_minmax(0,1.2fr)]">
    <section class="panel" aria-label="Drivers">
      <ul class="divide-y divide-line">
        <li v-for="p in data" :key="p.driver" class="p-4 text-sm" :class="who === p.driver && 'bg-raised/60'">
          <div class="flex items-start justify-between gap-3"><button type="button" class="min-w-0 text-left font-semibold hover:underline" :aria-pressed="who === p.driver" @click="router.replace({ query: { driver: p.driver } })">{{ p.name }}</button><span class="text-right"><span class="block text-lg font-semibold tabular-nums">{{ formatMoney(p.held) }}</span><span class="text-xs text-quiet">still has</span></span></div>
          <p class="mt-1 text-quiet tabular-nums">Collected {{ formatMoney(p.collected) }}, handed over {{ formatMoney(p.handedOver) }}</p>
          <p v-if="p.since" :class="old(p.since) ? 'text-warning' : 'text-quiet'">Oldest from {{ formatMoment(p.since) }}</p>
          <UButton v-if="Number(p.held)" class="mt-3" size="sm" icon="i-lucide-hand-coins" :aria-label="`Take the cash from ${p.name}`" @click="take(p)">Take the cash</UButton>
        </li>
      </ul>
    </section>
    <section v-if="one.data.value" class="panel overflow-hidden" :aria-label="`Cash of ${one.data.value.purse.name}`">
      <h2 class="border-b border-line p-4 font-semibold">{{ one.data.value.purse.name }}</h2>
      <p v-if="!one.data.value.entries.length" class="p-4 text-sm text-quiet">Nothing yet.</p>
      <ul class="divide-y divide-line text-sm"><li v-for="e in one.data.value.entries" :key="e.id" class="flex justify-between gap-3 px-4 py-3"><span class="min-w-0"><component :is="can(e.job ? 'delivery.job.view' : 'delivery.handover.view') ? 'RouterLink' : 'span'" :to="e.job ? `/r/delivery.job/${e.job}` : `/r/delivery.handover/${e.handover}`" class="font-medium hover:underline">{{ e.jobNumber ?? e.handoverNumber }}</component><span class="block text-quiet">{{ e.why ?? (e.job ? 'Collected' : 'Handed over') }}, {{ formatMoment(e.at) }}</span></span><span class="shrink-0 tabular-nums">{{ e.kind === 'COLLECTED' ? formatMoney(e.amount) : e.amount.startsWith('-') ? formatMoney(e.amount.slice(1)) : `−${formatMoney(e.amount)}` }}</span></li></ul>
    </section>
  </div>
  <p v-if="data" class="mt-4 max-w-2xl text-sm text-quiet">This is not booked in accounting by itself. When the money is in your cash box or bank, record the customer's payment on the invoice as usual.</p>
  <ModalDialog v-if="taking" :title="`Cash from ${taking.purse.name}`" @close="taking = null">
    <form class="space-y-4" novalidate @submit.prevent="save">
      <p class="text-sm">{{ taking.purse.name }} should have <span class="font-semibold">{{ company?.currencyCode }} {{ formatMoney(taking.purse.held) }}</span>. Count it together, and write down what you really got.</p>
      <TextField v-model="taking.amount" label="Amount received" required inputmode="decimal" autocomplete="off" :error="form.fields.value.amount" />
      <TextField v-model="taking.note" label="Note" maxlength="500" :error="form.fields.value.note" />
      <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
      <div class="flex flex-wrap gap-2"><UButton type="submit" :loading="form.busy.value">I have received it</UButton><UButton color="neutral" variant="outline" @click="taking = null">Close</UButton></div>
    </form>
  </ModalDialog>
</template>
