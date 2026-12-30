<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { ref } from 'vue'
import { get, post } from '../../core/api'
import { formatMoment } from '../../core/format'
import type { Rec } from '../../core/records/types'
import { can } from '../../core/session'

import AskDialog from './AskDialog.vue'
import type { Asking } from './ask'
import { SIZES, type Visit } from './kit'
import { copy, useRefresh } from './side'

/** The page where people rent, the list of those who wait, and the key for the gate. */
const props = defineProps<{ record: Rec }>()
const client = useQueryClient()
const refresh = useRefresh()
const manage = can('storerooms.settings.manage')
const path = `/api/storerooms/houses/${props.record.id}/gate`
const { data } = useQuery({ queryKey: ['side', 'storerooms-gate', props.record.id], queryFn: () => get<{ key: string; path: string; visits: Visit[]; page: string }>(path), enabled: manage })
const shown = ref(false)
const asking = ref<Asking | null>(null)
const origin = location.origin
const renew = () => { asking.value = { title: 'Make a new key?', text: 'The gate stops working until its controller has the new key.', button: 'Make a new key', bad: true, fields: [], save: async () => { await post(path); await client.invalidateQueries({ queryKey: ['side', 'storerooms-gate'] }) } } }
const wait = () => { asking.value = { title: 'Somebody waits for a room', text: 'We write to them when a room of this size is free, one after another.', button: 'Put on the list', fields: [{ key: 'name', label: 'Name', required: true }, { key: 'email', label: 'Email', kind: 'email', required: true }, { key: 'phone', label: 'Phone' }, { key: 'size', label: 'Size', kind: 'choice', value: 'SMALL', required: true, options: Object.entries(SIZES).map(([id, name]) => ({ id, name })) }], save: (v) => post('/api/storerooms/waiting', { houseId: props.record.id, ...v }) } }

</script>

<template>
  <section class="panel space-y-3 p-4 text-sm" aria-label="Renting"><h2 class="font-semibold">Renting</h2>
    <p v-if="record.values.online && data" class="flex flex-wrap gap-x-4 gap-y-1"><a :href="data.page" target="_blank" rel="noopener" class="link">Page where people rent</a><button type="button" class="link" @click="copy(data.page)">Copy the address</button></p><p v-else-if="!record.values.online" class="text-quiet">Turn on "Offer rooms online" and people rent on your own page.</p>
    <div class="flex flex-wrap gap-2"><UButton size="sm" color="neutral" variant="outline" :to="{ path: '/storage/plan', query: { house: record.id } }">Plan</UButton><UButton v-if="can('storerooms.desk.work')" size="sm" color="neutral" variant="outline" @click="wait">Add to the waiting list</UButton></div></section>
  <section v-if="manage && data" class="panel mt-4 space-y-3 p-4 text-sm" aria-label="Gate"><h2 class="font-semibold">Gate</h2><p class="text-quiet">Give this address and this key to the controller of your gate. It asks here before it opens.</p>
    <dl class="space-y-2"><div><dt class="text-quiet">Address</dt><dd class="font-mono text-xs break-all">{{ origin }}{{ data.path }}</dd></div><div><dt class="text-quiet">Key</dt><dd class="font-mono text-xs break-all">{{ shown ? data.key : '••••••••••••' }}</dd></div></dl>
    <div class="flex flex-wrap gap-x-4 gap-y-1"><button type="button" class="link" @click="shown = !shown">{{ shown ? 'Hide the key' : 'Show the key' }}</button><button type="button" class="link" @click="copy(data.key)">Copy the key</button><button type="button" class="link" @click="renew">Make a new key</button></div>
    <template v-if="data.visits.length"><h3 class="pt-1 font-medium">Who came last</h3><ul class="max-h-64 divide-y divide-line overflow-y-auto"><li v-for="(v, i) in data.visits" :key="i" class="flex justify-between gap-3 py-1.5"><span class="min-w-0 break-words">{{ v.who }}<span class="block text-quiet">{{ formatMoment(v.at) }}</span></span><span :class="v.allowed ? 'text-success' : 'text-bad'">{{ v.allowed ? 'Opened' : 'Stayed closed' }}</span></li></ul></template></section>
  <AskDialog v-if="asking" v-bind="asking" @close="asking = null" @done="asking = null; refresh()" />
</template>
