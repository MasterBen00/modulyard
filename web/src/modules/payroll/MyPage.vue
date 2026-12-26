<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { get } from '../../core/api'
import { formatMoment } from '../../core/format'
import PageHeader from '../../core/ui/PageHeader.vue'
import { range } from './payroll'
import StateBadge from './StateBadge.vue'

interface Mine { slips: { id: string; number: string; name: string; from: string; to: string; state: string }[]; looks: { person: string | null; reason: string; at: string }[] }
const { data, error } = useQuery({ queryKey: ['payroll', 'me'], queryFn: () => get<Mine>('/api/payroll/me/slips') })
</script>

<template>
  <PageHeader title="My payslips" />
  <p v-if="error" role="alert" class="text-bad">{{ error.message }}</p>
  <div v-else-if="!data" aria-label="Loading"><USkeleton class="h-48 rounded-xl" /></div>
  <div v-else class="grid grid-cols-1 items-start gap-6 xl:grid-cols-[minmax(0,1fr)_23rem]">
    <UEmpty v-if="!data.slips.length" icon="i-lucide-wallet" title="No payslips yet" description="A payslip appears here when the pay run it belongs to is approved. Your login must be on your employee card, which HR can check." />
    <ul v-else class="panel min-w-0 divide-y divide-line" aria-label="Payslips">
      <li v-for="s in data.slips" :key="s.id">
        <RouterLink :to="`/r/payroll.payslip/${s.id}`" class="flex items-center gap-3 px-5 py-4 text-sm hover:bg-raised/50">
          <UIcon name="i-lucide-receipt-text" class="size-5 shrink-0 text-quiet" />
          <span class="min-w-0 flex-1"><span class="block font-medium">{{ range(s.from, s.to) }}</span><span class="block text-quiet">{{ s.number }}</span></span>
          <StateBadge :state="s.state" /><UIcon name="i-lucide-chevron-right" class="size-4 shrink-0 text-quiet" />
        </RouterLink>
      </li>
    </ul>
    <section class="panel p-5 text-sm" aria-label="Who looked">
      <h2 class="font-semibold">Who looked at your pay</h2>
      <p v-if="!data.looks.length" class="mt-2 text-quiet">Nobody opened your payslips yet.</p>
      <ul v-else class="mt-3 max-h-96 space-y-2.5 overflow-y-auto"><li v-for="(l, i) in data.looks" :key="i"><span class="block break-words">{{ l.person ?? 'The app itself' }}: {{ l.reason }}</span><span class="block text-quiet">{{ formatMoment(l.at) }}</span></li></ul>
    </section>
  </div>
</template>
