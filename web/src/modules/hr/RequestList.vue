<script setup lang="ts">
import { formatDate, formatMoney } from '../../core/format'
import { days, iconFor, type Request } from './hr'
import StateBadge from './StateBadge.vue'

defineProps<{ requests: Request[]; names?: boolean }>()
const about = (r: Request) => [r.type === 'hr.claim' ? r.state !== 'DRAFT' && r.about : r.about.split(' to ').map(formatDate).join(' to '), r.days && days(r.days), r.amount && formatMoney(r.amount, r.currency ?? undefined)].filter(Boolean).join(', ')
</script>

<template>
  <ul class="divide-y divide-line">
    <li v-for="r in requests" :key="r.id">
      <RouterLink :to="r.type === 'hr.claim' && !names && ['DRAFT', 'REFUSED'].includes(r.state) ? `/hr/claim/${r.id}` : `/r/${r.type}/${r.id}`" class="flex items-center gap-3 px-5 py-3 text-sm hover:bg-raised/60">
        <UIcon :name="iconFor(r.type)" class="size-4 shrink-0 text-quiet" />
        <span class="min-w-0 flex-1"><span class="block font-medium break-words">{{ names ? `${r.employee}: ${r.title}` : r.title }}</span><span class="block text-quiet">{{ about(r) }}</span></span>
        <StateBadge :state="r.state" />
      </RouterLink>
    </li>
  </ul>
</template>
