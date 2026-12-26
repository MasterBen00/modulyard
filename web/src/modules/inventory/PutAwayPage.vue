<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { reactive, ref, watch } from 'vue'
import { get, post } from '../../core/api'
import { formatNumber } from '../../core/format'
import LinkInput from '../../core/records/LinkInput.vue'
import { can } from '../../core/session'
import PageHeader from '../../core/ui/PageHeader.vue'
import { attempt } from '../../core/ui/toast'

/** Goods that lie where they came in, with a shelf for each. Works on a phone between the shelves. */
interface Waiting { item: string; name: string; unit: string; quantity: string; lot: string | null; warehouse: string; from: string; fromName: string; to: { id: string; name: string } | null; why: 'RULE' | 'SAME' | null }
const client = useQueryClient()
const { data, error } = useQuery({ queryKey: ['inventory', 'put-away'], queryFn: () => get<Waiting[]>('/api/inventory/put-away') })
const key = (w: Waiting) => `${w.item} ${w.from} ${w.lot ?? ''}`
const chosen = reactive<Record<string, { to: string | null; label: string; quantity: string }>>({})
watch(data, (all) => all?.forEach((w) => { chosen[key(w)] = { to: w.to?.id ?? null, label: w.to?.name ?? '', quantity: String(Number(w.quantity)) } }), { immediate: true })
const busy = ref('')
const whys = { RULE: 'By your rule', SAME: 'The same goods lie there' }
async function move(w: Waiting) {
  const c = chosen[key(w)]!
  busy.value = key(w)
  await attempt(() => post('/api/inventory/put-away', { item: w.item, from: w.from, to: c.to, quantity: c.quantity.replaceAll(',', ''), lot: w.lot }), `${w.name} moved to ${c.label || 'its place'}`)
  await client.invalidateQueries({ queryKey: ['inventory', 'put-away'] })
  busy.value = ''
}
</script>

<template>
  <PageHeader title="Put away" note="Goods that still lie where they came in. What is kept for a delivery stays there and is not listed."><UButton v-if="can('inventory.put_rule.view')" color="neutral" variant="outline" to="/r/inventory.put_rule">Rules</UButton></PageHeader>
  <p v-if="error" role="alert" class="text-sm text-bad">{{ error.message }}</p>
  <USkeleton v-else-if="!data" class="h-64 w-full rounded-xl" aria-label="Loading" />
  <UEmpty v-else-if="!data.length" icon="i-lucide-package-check" title="Everything has its place" description="Goods show up here after a receipt, in warehouses that have shelves." class="max-w-3xl" />
  <ul v-else class="panel max-w-4xl divide-y divide-line">
    <li v-for="w in data" :key="key(w)" class="grid items-end gap-3 p-4 text-sm sm:grid-cols-[minmax(0,1fr)_6rem_minmax(0,14rem)_auto]" :aria-label="w.name">
      <div class="min-w-0 self-center"><RouterLink :to="`/r/catalogue.item/${w.item}`" class="font-medium break-words hover:text-brand hover:underline">{{ w.name }}</RouterLink><p class="text-quiet">{{ formatNumber(w.quantity) }} {{ w.unit }}<template v-if="w.lot">, {{ w.lot }}</template>, {{ w.fromName }}</p></div>
      <template v-if="chosen[key(w)] && can('inventory.transfer.post')">
        <label class="block"><span class="mb-1 block text-quiet">Amount</span><input v-model="chosen[key(w)]!.quantity" class="input text-right tabular-nums" inputmode="decimal" :aria-label="`Amount of ${w.name}`" /></label>
        <div class="min-w-0"><p class="mb-1 text-quiet">{{ w.why && chosen[key(w)]!.to === w.to?.id ? whys[w.why] : 'Put it in' }}</p><LinkInput v-model="chosen[key(w)]!.to" link-to="inventory.location" where="kind=STORAGE" :label="chosen[key(w)]!.label" :name="`Place for ${w.name}`" @picked="chosen[key(w)]!.label = $event?.label ?? ''" /></div>
        <UButton class="justify-center" :disabled="!chosen[key(w)]!.to || !!busy" :loading="busy === key(w)" :aria-label="`Move ${w.name}`" @click="move(w)">Move</UButton>
      </template>
    </li>
  </ul>
</template>
