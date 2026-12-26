<script setup lang="ts">
import { keepPreviousData, useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { useRouter } from 'vue-router'
import { get, post } from '../../core/api'
import { formatMoney, formatNumber } from '../../core/format'
import { newWith, type Rec, type RecordType } from '../../core/records/types'
import { can } from '../../core/session'
import { attempt } from '../../core/ui/toast'
import LabelPanel from './LabelPanel.vue'

const props = defineProps<{ type: RecordType; record: Rec }>()
interface Part { depth: number; item: string; name: string; unit: string; quantity: string; unitCost: string; cost: string; made: boolean }
interface Cost { quantity: string; parts: Part[]; work: { name: string; centre: string | null; minutes: string; labour: string; machine: string }[]; materials: string; labour: string; machine: string; overhead: string; byProducts: string; total: string; each: string }
const client = useQueryClient()
const router = useRouter()
const many = ref('')
const { data, error } = useQuery({ queryKey: computed(() => ['list', 'list-cost', props.record.id, props.record.version, many.value]), queryFn: () => get<Cost>(`/api/manufacturing/lists/${props.record.id}/cost${many.value ? `?quantity=${encodeURIComponent(many.value)}` : ''}`), enabled: computed(() => can('manufacturing.costs.see')), placeholderData: keepPreviousData, retry: false })
const busy = ref(false)
async function version() {
  busy.value = true
  await attempt(async () => {
    const { id } = await post<{ id: string }>(`/api/manufacturing/lists/${props.record.id}/version`)
    await client.invalidateQueries({ queryKey: ['list'] })
    await router.push(`/r/manufacturing.material_list/${id}`)
  })
  busy.value = false
}
const rules = computed(() => ['lines', 'steps'].some((part) => ((props.record.values[part] ?? []) as { onlyFor?: string[]; sameVariant?: boolean }[]).some((l) => l.onlyFor?.length || l.sameVariant)))
const order = computed(() => newWith('manufacturing.order', { itemId: props.record.values.itemId }, { itemId: props.record.labels.itemId ?? '' }))
</script>

<template>
  <section class="panel p-4 text-sm" aria-label="Use this list">
    <div class="flex flex-wrap gap-2">
      <UButton v-if="record.values.state === 'ACTIVE' && !rules && can('manufacturing.order.create')" color="neutral" variant="outline" icon="i-lucide-hammer" :to="order">Make some</UButton>
      <UButton v-if="record.values.state !== 'DRAFT' && type.canCreate" color="neutral" variant="outline" icon="i-lucide-copy-plus" :disabled="busy" @click="version">Make a new version</UButton>
      <UButton v-if="record.values.state === 'DRAFT' && Number(record.values.edition) > 1 && can('manufacturing.engineering_change.create')" color="neutral" variant="outline" icon="i-lucide-git-compare-arrows" :to="newWith('manufacturing.engineering_change', { listId: record.id }, { listId: String(record.values.name) })">Ask for this change</UButton>
    </div>
    <p v-if="rules" class="mb-2 text-quiet">This list has rules for variants. {{ record.values.state === 'DRAFT' ? 'When you take it into use, each variant gets its own list from it.' : 'Each variant has its own list from it. Make production orders for the variants.' }}</p>
    <p v-if="record.values.state === 'DRAFT'" class="text-quiet">This is a draft. Press "Take into use" when it is right. After that it stays as it is, and changes need a new version.</p>
    <p v-else class="mt-3 text-quiet">Add pictures and drawings under Files. People see them on the floor.</p>
  </section>
  <LabelPanel :record />
  <section v-if="can('manufacturing.costs.see')" class="panel p-4 text-sm" aria-label="What it should cost">
    <div class="flex items-center justify-between gap-3"><h2 class="font-semibold">What it should cost</h2><label class="flex items-center gap-2 text-quiet">for<input v-model.lazy.trim="many" class="input w-20 text-right tabular-nums" inputmode="decimal" :placeholder="formatNumber(record.values.makes as string)" aria-label="How many" /></label></div>
    <p v-if="error" role="alert" class="mt-2 text-bad">{{ error.message }}</p>
    <USkeleton v-else-if="!data" class="mt-3 h-32" aria-label="Loading" />
    <template v-else>
      <p class="mt-2 text-2xl font-semibold tabular-nums">{{ formatMoney(data.each) }}<span class="ml-2 text-sm font-normal text-quiet">each</span></p>
      <ul class="mt-3 divide-y divide-line border-y border-line">
        <li v-for="(p, i) in data.parts" :key="i" class="flex justify-between gap-3 py-1.5" :style="{ paddingLeft: `${Math.min(p.depth, 6) * 0.9}rem` }" :class="p.depth ? 'text-quiet' : ''"><span class="min-w-0 break-words"><RouterLink :to="`/r/catalogue.item/${p.item}`" class="hover:underline">{{ p.name }}</RouterLink><span class="block text-quiet">{{ formatNumber(p.quantity) }} {{ p.unit }}<template v-if="p.made">, made here</template></span></span><span class="tabular-nums">{{ formatMoney(p.cost) }}</span></li>
      </ul>
      <dl class="mt-3 space-y-1 tabular-nums">
        <div class="flex justify-between gap-3"><dt class="text-quiet">Materials</dt><dd>{{ formatMoney(data.materials) }}</dd></div>
        <div v-for="(w, i) in data.work" :key="i" class="flex justify-between gap-3"><dt class="min-w-0 break-words text-quiet">{{ w.name }}, {{ formatNumber(w.minutes) }} min</dt><dd>{{ formatMoney(Number(w.labour) + Number(w.machine)) }}</dd></div>
        <div v-if="Number(data.overhead)" class="flex justify-between gap-3"><dt class="text-quiet">Overhead</dt><dd>{{ formatMoney(data.overhead) }}</dd></div>
        <div v-if="Number(data.byProducts)" class="flex justify-between gap-3"><dt class="text-quiet">By-products, taken off</dt><dd>{{ formatMoney(-Number(data.byProducts)) }}</dd></div>
        <div class="flex justify-between gap-3 border-t border-line pt-1.5 font-semibold"><dt>Together</dt><dd>{{ formatMoney(data.total) }}</dd></div>
      </dl>
      <p v-if="data.parts.some((p) => p.depth)" class="mt-2 text-quiet">Parts that are made here show their own materials below them. Only the first level is added up.</p>
    </template>
  </section>
</template>
