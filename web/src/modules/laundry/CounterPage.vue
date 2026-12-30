<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get } from '../../core/api'
import { formatDate, formatMoney } from '../../core/format'
import PageHeader from '../../core/ui/PageHeader.vue'
import TextField from '../../core/ui/TextField.vue'
import { API, plural, STATES } from './kit'

interface Waiting { id: string; number: string; customer: string; state: string; promisedOn: string; readyOn: string | null; total: string; pieceCount: number; missing: number }
const { data, error } = useQuery({ queryKey: ['laundry', 'counter'], queryFn: () => get<{ today: string; orders: Waiting[]; storageText: string | null }>(API + '/orders') })
const search = ref('')
const onlyReady = ref(false)
const shown = computed(() => data.value?.orders.filter((o) => (!onlyReady.value || o.readyOn) && `${o.number} ${o.customer}`.toLowerCase().includes(search.value.trim().toLowerCase())) ?? [])
</script>

<template>
  <PageHeader title="Laundry counter">
    <UButton to="/laundry/take" icon="i-lucide-plus">Take an order</UButton>
    <UButton to="/laundry/scan" color="neutral" variant="outline" icon="i-lucide-scan-line">Find by tag</UButton>
  </PageHeader>
  <p v-if="error" role="alert" class="text-bad">{{ error.message }}</p>
  <section v-else-if="data" class="max-w-4xl space-y-4">
    <div class="panel grid items-end gap-3 p-4 sm:grid-cols-2">
      <TextField v-model="search" type="search" label="Find an order or customer" />
      <label class="flex items-center gap-2 py-2 text-sm"><input v-model="onlyReady" type="checkbox"> Ready to collect</label>
    </div>
    <p v-if="onlyReady && data.storageText" class="text-sm text-quiet">{{ data.storageText }}</p>
    <ul class="grid gap-3 sm:grid-cols-2">
      <li v-for="o in shown" :key="o.id" class="panel min-w-0 space-y-2 p-4 text-sm">
        <div class="flex flex-wrap items-baseline justify-between gap-2"><RouterLink class="link font-semibold" :to="`/r/laundry.ticket/${o.id}`">{{ o.number }}</RouterLink><span :class="o.readyOn ? 'text-success' : 'text-quiet'">{{ STATES[o.state] }}</span></div>
        <p class="break-words">{{ o.customer }}</p>
        <p :class="!o.readyOn && o.promisedOn < data.today ? 'text-warning' : 'text-quiet'">Promised {{ formatDate(o.promisedOn) }} · {{ plural(o.pieceCount, 'tag') }}</p>
        <p v-if="o.readyOn" class="text-quiet">Ready since {{ formatDate(o.readyOn) }}</p>
        <p v-if="o.missing" class="text-bad">{{ plural(o.missing, 'missing piece') }}</p>
        <p>{{ formatMoney(o.total) }}</p>
      </li>
    </ul>
    <p v-if="!shown.length" class="text-quiet">No orders match.</p>
  </section>
</template>
