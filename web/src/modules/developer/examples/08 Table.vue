<!-- The frame scrolls sideways, never the page. Numbers stand under each other. -->
<script setup lang="ts">
import { formatDate, formatMoney } from '../../../core/format'

const rows = [{ name: 'Lens', date: '2026-03-04', amount: '1250.5' }, { name: 'Battery', date: '2026-03-09', amount: '45' }]
</script>

<template>
  <div class="panel overflow-x-auto">
    <table class="table">
      <thead><tr><th>Part</th><th>Ordered</th><th class="text-right">Amount</th></tr></thead>
      <tbody><tr v-for="r in rows" :key="r.name"><td><a class="link" href="#">{{ r.name }}</a></td><td>{{ formatDate(r.date) }}</td><td class="text-right tabular-nums">{{ formatMoney(r.amount) }}</td></tr></tbody>
    </table>
  </div>
</template>
