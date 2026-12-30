<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { get } from '../../core/api'
import { formatMoment, formatNumber } from '../../core/format'
import PageHeader from '../../core/ui/PageHeader.vue'

interface Line { id: string; name: string; balance: string; stock: string | null; countedAt: string | null }
const { data, error } = useQuery({ queryKey: ['pharmacy', 'books'], queryFn: () => get<Line[]>('/api/pharmacy/books') })
const differs = (l: Line) => l.stock !== null && Number(l.stock) !== Number(l.balance)
</script>

<template>
  <PageHeader title="Controlled medicines" note="Each one that comes in, leaves or is counted is a line in the book. No line can be changed." />
  <p v-if="error" role="alert" class="text-bad">{{ error.message }}</p>
  <USkeleton v-else-if="!data" class="h-64 rounded-xl" aria-label="Loading" />
  <p v-else-if="!data.length" class="panel max-w-2xl p-6 text-sm text-quiet">No medicine is marked as controlled. You do that on the medicine.</p>
  <ul v-else class="grid grid-cols-1 gap-4 text-sm md:grid-cols-2 xl:grid-cols-3"><li v-for="l in data" :key="l.id"><RouterLink :to="`/pharmacy/book/${l.id}`" class="panel flex h-full flex-col gap-1 p-5 hover:border-brand"><span class="text-base font-semibold">{{ l.name }}</span><span>{{ formatNumber(l.balance) }} in the book</span>
    <span v-if="l.stock !== null" :class="differs(l) ? 'text-bad' : 'text-quiet'">{{ formatNumber(l.stock) }} on the shelf{{ differs(l) ? '. Count it.' : '' }}</span><span class="text-quiet">{{ l.countedAt ? `Counted ${formatMoment(l.countedAt)}` : 'Not counted yet' }}</span></RouterLink></li></ul>
</template>
