<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed } from 'vue'
import { get } from '../../core/api'
import { company } from '../../core/session'
import PageHeader from '../../core/ui/PageHeader.vue'
import { qrPath } from '../../core/ui/qr'

/** Cards to print and put on the tables. Each code opens the menu for its own table. */
const { data, error } = useQuery({ queryKey: ['pos', 'menu-cards'], queryFn: () => get<{ id: string; name: string; area: string | null; key: string }[]>('/api/pos/menu-cards') })
const cards = computed(() => (data.value ?? []).map((t) => {
  const url = `${location.origin}/open/menu/${t.key}`
  return { ...t, url, ...qrPath(url) }
}))
const print = () => window.print()
</script>

<template>
  <PageHeader title="Menu codes for the tables" note="Guests scan the code with their phone and see the menu. Each table has its own."><UButton icon="i-lucide-printer" :disabled="!cards.length" @click="print">Print {{ cards.length }}</UButton></PageHeader>
  <p v-if="error" role="alert" class="text-sm text-bad">{{ error.message }}</p>
  <p v-else-if="data && !data.length" class="panel p-8 text-center text-quiet">There are no tables yet. <RouterLink class="link" to="/r/pos.table/new">Add a table</RouterLink></p>
  <ul class="grid grid-cols-2 gap-4 sm:grid-cols-3 xl:grid-cols-4">
    <li v-for="c in cards" :key="c.id" class="panel p-4 text-center text-sm"><svg :viewBox="`0 0 ${c.size} ${c.size}`" class="mx-auto w-full max-w-40 rounded bg-white" role="img" :aria-label="`QR code of ${c.name}`"><path :d="c.path" /></svg><p class="mt-2 font-semibold">{{ c.name }}</p><p v-if="c.area" class="text-quiet">{{ c.area }}</p><a class="link" :href="c.url" target="_blank" rel="noopener">Open it</a></li>
  </ul>
  <p v-if="cards.length" class="mt-4 text-sm text-quiet">When a code gets into the wrong hands, open the table and choose "Make the printed menu code invalid". Then print a new one here.</p>
  <Teleport to="body">
    <div v-if="cards.length" class="menu-cards" aria-hidden="true"><div v-for="c in cards" :key="c.id" class="menu-card"><p>{{ company?.name }}</p><svg :viewBox="`0 0 ${c.size} ${c.size}`"><path :d="c.path" /></svg><strong>{{ c.name }}</strong><small>Scan for our menu</small></div></div>
  </Teleport>
</template>

<style>
.menu-cards { display: none; }
@media print {
  body:has(> .menu-cards) > *:not(.menu-cards) { display: none !important; }
  .menu-cards { display: grid; grid-template-columns: 1fr 1fr; gap: 8mm; color: #000; background: #fff; }
  .menu-card { break-inside: avoid; border: 1px dashed #999; border-radius: 4mm; padding: 6mm; text-align: center; font-size: 11pt; }
  .menu-card svg { display: block; width: 50mm; margin: 3mm auto; shape-rendering: crispEdges; }
  .menu-card strong { display: block; font-size: 18pt; }
}
</style>
