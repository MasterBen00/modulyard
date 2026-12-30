<script setup lang="ts">
import { computed } from 'vue'
import { formatDate, formatMoney } from '../../core/format'
import { company } from '../../core/session'
import { qrPath } from '../../core/ui/qr'
import { plural, SERVICES, tagLink, type Order } from './kit'

const props = defineProps<{ order: Order; paper: 'tags' | 'ticket' }>()
const codes = computed(() => props.paper === 'tags' ? props.order.pieces.map((p) => ({ ...p, code: qrPath(location.origin + tagLink(p.tag)) })) : [])
const ticket = computed(() => props.paper === 'ticket' && props.order.address ? qrPath(props.order.address) : null)
</script>

<template>
  <Teleport to="body">
    <div class="laundry-paper" aria-hidden="true">
      <article v-for="p in codes" :key="p.id" class="laundry-label">
        <svg :viewBox="`-4 -4 ${p.code.size + 8} ${p.code.size + 8}`" shape-rendering="crispEdges"><path :d="p.code.path" fill="#000" /></svg>
        <div><strong>{{ p.tag }}</strong><p>{{ p.name }} · {{ SERVICES[p.service] }}</p><p>{{ p.colour }}</p></div>
      </article>
      <article v-if="paper === 'ticket'" class="laundry-ticket">
        <h1>{{ company?.name }}</h1><h2>Laundry ticket {{ order.number }}</h2>
        <p>{{ plural(order.pieces.length, 'tag') }} · Promised {{ formatDate(order.promisedOn) }}</p>
        <ul><li v-for="p in order.pieces" :key="p.id">{{ p.tag }} · {{ p.name }} · {{ SERVICES[p.service] }}</li></ul>
        <p>Total {{ formatMoney(order.total, company?.currencyCode) }}</p>
        <p>Bring this ticket when you collect.</p>
        <p>{{ order.storageText }}</p>
        <svg v-if="ticket" :viewBox="`-4 -4 ${ticket.size + 8} ${ticket.size + 8}`" shape-rendering="crispEdges"><path :d="ticket.path" fill="#000" /></svg>
        <p>Scan to check your order.</p>
      </article>
    </div>
  </Teleport>
</template>

<style>
.laundry-paper { display: none; }
@media print {
  body:has(> .laundry-paper) > *:not(.laundry-paper) { display: none !important; }
  .laundry-paper { display: block; background: white; color: black; }
  .laundry-label { display: flex; align-items: center; gap: 3mm; width: 72mm; padding: 2mm; border: 0.3mm solid black; margin-bottom: 3mm; break-inside: avoid; font-size: 10pt; }
  .laundry-label strong { display: block; overflow-wrap: anywhere; font-size: 13pt; }
  .laundry-label svg { inline-size: 26mm; flex: none; }
  .laundry-ticket { max-width: 100mm; margin: 0 auto; font-size: 11pt; }
  .laundry-ticket h1, .laundry-ticket h2 { font-size: 15pt; font-weight: bold; }
  .laundry-ticket p, .laundry-ticket ul { margin: 2mm 0; }
  .laundry-ticket li { break-inside: avoid; }
  .laundry-ticket svg { width: 32mm; }
}
</style>
