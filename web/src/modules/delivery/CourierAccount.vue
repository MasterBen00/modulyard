<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get, post } from '../../core/api'
import { formatDate, formatMoney } from '../../core/format'
import type { Rec } from '../../core/records/types'
import { can } from '../../core/session'
import { attempt } from '../../core/ui/toast'
import { count, useRefresh } from './stops'

/** The money between us and a courier: the cash they collected, less what they charge. */
interface Open { id: string; job: string; jobNumber: string; recipient: string; number: string | null; state: 'DONE' | 'BACK'; endedOn: string; price: string; cash: string }
const props = defineProps<{ record: Rec }>()
const refresh = useRefresh()
const { data } = useQuery({ queryKey: computed(() => ['delivery', 'account', props.record.id]), queryFn: () => get<{ open: Open[]; cash: string; price: string; toGet: string }>(`/api/delivery/couriers/${props.record.id}/account`), enabled: () => can('delivery.cash.manage') })
const out = ref<string[]>([])
const chosen = computed(() => (data.value?.open ?? []).filter((o) => !out.value.includes(o.id)))
const sum = computed(() => chosen.value.reduce((all, o) => all + Number(o.cash) - Number(o.price), 0))
const busy = ref(false)
async function settle() {
  busy.value = true
  if (await attempt(() => post(`/api/delivery/couriers/${props.record.id}/settle`, { ids: chosen.value.map((o) => o.id) }), 'Settled')) out.value = []
  await refresh()
  busy.value = false
}
</script>

<template>
  <section v-if="data" class="panel p-4 text-sm" aria-label="Not settled yet">
    <h2 class="font-semibold">Not settled yet</h2>
    <p v-if="!data.open.length" class="mt-1 text-quiet">Everything is settled.</p>
    <template v-else>
      <ul class="mt-2 max-h-96 divide-y divide-line overflow-y-auto">
        <li v-for="o in data.open" :key="o.id" class="flex items-start gap-2.5 py-2"><input type="checkbox" class="mt-0.5" :checked="!out.includes(o.id)" :aria-label="`Settle ${o.jobNumber}`" @change="out = out.includes(o.id) ? out.filter((x) => x !== o.id) : [...out, o.id]" />
          <span class="min-w-0 flex-1"><RouterLink class="link" :to="`/r/delivery.job/${o.job}`">{{ o.jobNumber }}</RouterLink> {{ o.recipient }}<span class="block text-quiet">{{ o.state === 'DONE' ? 'Delivered' : 'Came back' }} {{ formatDate(o.endedOn) }}</span></span>
          <span class="shrink-0 text-right tabular-nums">{{ formatMoney(o.cash) }}<span class="block text-quiet">-{{ formatMoney(o.price) }}</span></span></li>
      </ul>
      <p class="mt-2 flex justify-between border-t border-line pt-2 font-medium"><span>{{ sum < 0 ? 'You pay them' : 'They pay you' }}</span><span class="tabular-nums">{{ formatMoney(Math.abs(sum)) }}</span></p>
      <UButton class="mt-3" :disabled="!chosen.length" :loading="busy" @click="settle">Settled, {{ count(chosen.length, 'parcel') }}</UButton>
      <p class="mt-2 text-quiet">This books nothing in accounting.</p>
    </template>
  </section>
</template>
