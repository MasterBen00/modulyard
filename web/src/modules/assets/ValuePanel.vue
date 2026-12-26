<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get, post } from '../../core/api'
import { formatDate, formatMoney } from '../../core/format'
import type { Rec, RecordType } from '../../core/records/types'
import { can } from '../../core/session'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import { attempt } from '../../core/ui/toast'
import { monthOf, useRefresh, type Worth } from './kit'
import AdjustDialog from './AdjustDialog.vue'
import LeaveDialog from './LeaveDialog.vue'
import ValueDialog from './ValueDialog.vue'

const props = defineProps<{ type: RecordType; record: Rec }>()
const refresh = useRefresh()
const { data, error } = useQuery({ queryKey: computed(() => ['side', props.type.key, props.record.id, 'value', props.record.version]), queryFn: () => get<Worth>(`/api/assets/${props.record.id}/value`), enabled: computed(() => can('assets.money.see')), placeholderData: (before) => before })
const dialog = ref<'' | 'value' | 'terms' | 'adjust' | 'leave' | 'undo' | 'all'>('')
const busy = ref(false)
const depreciated = computed(() => data.value?.changes.some((c) => c.kind === 'DEPRECIATION' && !c.undoneOn))
const latest = computed(() => (data.value?.changes ?? []).slice(-4).reverse())
async function undo() {
  busy.value = true
  await attempt(() => post(`/api/assets/${props.record.id}/value/undo`), 'Undone')
  await refresh()
  busy.value = false
  dialog.value = ''
}
</script>

<template>
  <p v-if="error" role="alert" class="panel p-4 text-sm text-bad">{{ error.message }}</p>
  <section v-if="data" class="panel space-y-4 p-4 text-sm" aria-label="Value">
    <h2 class="font-semibold">Value</h2>
    <template v-if="data.started">
      <dl class="space-y-1.5 tabular-nums">
        <div class="flex justify-between gap-3"><dt class="text-quiet">Bought for</dt><dd>{{ formatMoney(data.cost) }}</dd></div>
        <div class="flex justify-between gap-3"><dt class="text-quiet">Lost until now</dt><dd>{{ formatMoney(data.depreciated) }}</dd></div>
        <div class="flex justify-between gap-3 border-t border-line pt-1.5 font-medium"><dt>Worth in the books</dt><dd>{{ formatMoney(data.bookValue) }}</dd></div>
      </dl>
      <p v-if="Number(data.surplus)" class="text-quiet">Kept in equity from new values: {{ formatMoney(data.surplus) }}</p>
      <p v-if="data.note" class="text-quiet">{{ data.note }}</p>
      <p v-else-if="data.plan.length" class="text-quiet">Next: {{ formatMoney(data.plan[0]!.amount) }} for {{ monthOf(data.plan[0]!.month) }}. It reaches {{ formatMoney(data.residual) }} in {{ monthOf(data.plan[data.plan.length - 1]!.month) }}.</p>
      <div>
        <h3 class="font-medium">How this value came about</h3>
        <ol class="mt-2 space-y-2.5">
          <li v-for="c in latest" :key="c.id" :class="c.undoneOn && 'text-quiet'"><div class="flex justify-between gap-3"><span class="min-w-0 break-words" :class="c.undoneOn && 'line-through'">{{ c.about }}</span><span class="shrink-0 tabular-nums">{{ formatMoney(c.bookValue) }}</span></div><p class="text-quiet">{{ formatDate(c.date) }}<template v-if="c.entry">, <RouterLink :to="`/r/accounting.entry/${c.entryId}`" class="link">{{ c.entry }}</RouterLink></template><template v-if="c.undoneOn">, undone</template></p></li>
        </ol>
        <button type="button" class="link mt-2" @click="dialog = 'all'">Everything, with the plan</button>
      </div>
    </template>
    <p v-else class="text-quiet">{{ record.values.state === 'DISPOSED' ? 'It had no value in the books.' : 'No value is recorded yet, so it is not in the books.' }}</p>
    <div v-if="data.canPost" class="flex flex-wrap gap-2">
      <UButton v-if="!data.started" icon="i-lucide-banknote" @click="dialog = 'value'">Record its value</UButton>
      <UButton v-else color="neutral" variant="outline" @click="dialog = 'adjust'">Change its value</UButton>
      <UButton v-if="data.started && !depreciated && !data.building && data.terms.method" color="neutral" variant="outline" @click="dialog = 'terms'">How it loses value</UButton>
      <UButton color="neutral" variant="outline" @click="dialog = 'leave'">Sell or dispose</UButton>
      <UButton v-if="data.canUndo" color="neutral" variant="ghost" icon="i-lucide-undo-2" @click="dialog = 'undo'">Undo the last</UButton>
    </div>
    <ValueDialog v-if="dialog === 'value' || dialog === 'terms'" :asset="record.id" :worth="data" :change="dialog === 'terms'" :bought-on="(record.values.boughtOn as string | null)" @close="dialog = ''" />
    <AdjustDialog v-if="dialog === 'adjust'" :asset="record.id" :worth="data" @close="dialog = ''" />
    <LeaveDialog v-if="dialog === 'leave'" :asset="record.id" :name="(record.values.name as string)" :worth="data" @close="dialog = ''" />
    <ModalDialog v-if="dialog === 'undo'" title="Undo the last change?" @close="dialog = ''">
      <p class="mb-4 text-sm">This takes back: {{ data.canUndo }}. What was posted is taken back with a new entry, so the books keep both.</p>
      <UButton :loading="busy" @click="undo">Undo it</UButton>
    </ModalDialog>
    <ModalDialog v-if="dialog === 'all'" title="How this value came about" wide @close="dialog = ''">
      <div class="space-y-6 text-sm">
        <div class="overflow-x-auto rounded-lg border border-line">
          <table class="table"><thead><tr><th scope="col">Date</th><th scope="col">What</th><th scope="col" class="text-right">Change</th><th scope="col" class="text-right">Worth after it</th></tr></thead>
            <tbody><tr v-for="c in data.changes" :key="c.id" :class="c.undoneOn && 'text-quiet'"><td class="whitespace-nowrap">{{ formatDate(c.date) }}</td><td class="min-w-48"><span :class="c.undoneOn && 'line-through'">{{ c.about }}</span><span class="block text-quiet"><RouterLink v-if="c.billId && can('accounting.bill.view')" :to="`/r/accounting.bill/${c.billId}`" class="link">The bill</RouterLink><template v-if="c.billId && c.entry">, </template><RouterLink v-if="c.entry" :to="`/r/accounting.entry/${c.entryId}`" class="link">{{ c.entry }}</RouterLink><template v-if="c.undoneOn">, undone on {{ formatDate(c.undoneOn) }}<template v-if="c.undoEntry"> with <RouterLink :to="`/r/accounting.entry/${c.undoEntryId}`" class="link">{{ c.undoEntry }}</RouterLink></template></template></span></td><td class="text-right tabular-nums">{{ formatMoney(Number(c.cost) ? c.cost : `-${c.depreciation}`) }}</td><td class="text-right tabular-nums">{{ formatMoney(c.bookValue) }}</td></tr></tbody>
          </table>
        </div>
        <div v-if="data.plan.length">
          <h3 class="mb-2 font-medium">Still to come</h3>
          <div class="max-h-80 overflow-auto rounded-lg border border-line"><table class="table"><thead><tr><th scope="col">Month</th><th scope="col" class="text-right">Loses</th><th scope="col" class="text-right">Worth after it</th></tr></thead><tbody><tr v-for="p in data.plan" :key="p.month"><td>{{ monthOf(p.month) }}</td><td class="text-right tabular-nums">{{ formatMoney(p.amount) }}</td><td class="text-right tabular-nums">{{ formatMoney(p.bookValue) }}</td></tr></tbody></table></div>
        </div>
      </div>
    </ModalDialog>
  </section>
</template>
