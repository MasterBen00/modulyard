<script setup lang="ts">
import { ref } from 'vue'
import { post } from '../../core/api'
import { formatMoney } from '../../core/format'
import type { Rec } from '../../core/records/types'
import { can } from '../../core/session'
import AskDialog from './AskDialog.vue'
import GoodsLabels from './GoodsLabels.vue'
import type { Asking } from './ask'
import { amount, many } from './kit'
import { usePrint, useRefresh } from './side'

const props = defineProps<{ record: Rec }>()
const refresh = useRefresh()
const store = can('storerooms.store.work')
const asking = ref<Asking | null>(null)
const { printing, print } = usePrint()
const path = `/api/storerooms/goods/${props.record.id}`
const place = () => { asking.value = { title: 'Another place', button: 'Save', fields: [{ key: 'place', label: 'Place in the store', value: String(props.record.values.place ?? ''), required: true }], save: (v) => post(`${path}/place`, v) } }
const order = (kind: 'RETURN' | 'DESTROY') => { asking.value = { title: kind === 'RETURN' ? 'Bring boxes back' : 'Destroy boxes', bad: kind === 'DESTROY', text: kind === 'DESTROY' ? 'This writes the task down. The customer gets a certificate when it is done.' : undefined, button: 'Write it down', fields: [{ key: 'quantity', label: 'How many boxes', kind: 'number', value: String(props.record.values.remaining), required: true }, { key: 'note', label: kind === 'RETURN' ? 'Where to, and when' : 'More words', kind: 'long' }], save: (v) => post(`${path}/order`, { kind, quantity: amount(v.quantity), note: v.note?.trim() || null }) } }
</script>

<template>
  <section class="panel space-y-3 p-4 text-sm" aria-label="In the store"><h2 class="font-semibold">In the store</h2><p>{{ many(Number(record.values.remaining), 'box', 'boxes') }} at <b>{{ record.values.place }}</b>, {{ formatMoney(String(record.values.monthly ?? 0)) }} each for a month.</p>
    <div class="flex flex-wrap gap-2"><template v-if="store && Number(record.values.remaining)"><UButton size="sm" color="neutral" variant="outline" @click="place">Another place</UButton><UButton size="sm" color="neutral" variant="outline" @click="order('RETURN')">Bring back</UButton><UButton size="sm" color="neutral" variant="outline" @click="order('DESTROY')">Destroy</UButton></template><UButton size="sm" color="neutral" variant="outline" icon="i-lucide-printer" @click="print">Labels</UButton></div>
    <GoodsLabels v-if="printing" :record="record" /><AskDialog v-if="asking" v-bind="asking" @close="asking = null" @done="asking = null; refresh()" /></section>
</template>
