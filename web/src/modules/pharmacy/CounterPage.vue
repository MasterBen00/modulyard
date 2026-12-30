<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { useRouter } from 'vue-router'
import { get, post } from '../../core/api'
import { formatDate, formatMoment, formatMoney } from '../../core/format'
import { can } from '../../core/session'
import PageHeader from '../../core/ui/PageHeader.vue'
import { attempt } from '../../core/ui/toast'
import { many, type Board, type Card } from './kit'

/** Everything that waits at the counter: what is made ready, what lies ready, who runs out, and who asked something. */
const client = useQueryClient()
const router = useRouter()
const { data: b, error } = useQuery({ queryKey: ['pharmacy', 'board'], queryFn: () => get<Board>('/api/pharmacy/board'), refetchInterval: 30_000 })
const search = ref('')
const found = (cards: Card[]) => { const q = search.value.trim().toLowerCase(); return q ? cards.filter((c) => c.patient.toLowerCase().includes(q) || c.number.toLowerCase().includes(q)) : cards }
const columns = computed(() => (b.value ? [
  { key: 'preparing', title: 'Being made ready', empty: 'Nothing on the bench.', cards: found(b.value.preparing) },
  { key: 'ready', title: 'Lies ready', empty: 'Nothing waits to be collected.', cards: found(b.value.ready) },
] : []))
const prepare = (path: string) => attempt(async () => {
  const { id } = await post<{ id: string }>(path, [])
  await client.invalidateQueries({ queryKey: ['pharmacy'] })
  await router.push(`/pharmacy/bench/${id}`)
})
</script>

<template>
  <PageHeader title="Counter"><UButton v-if="can('pharmacy.prescription.create')" icon="i-lucide-plus" to="/r/pharmacy.prescription/new">New prescription</UButton></PageHeader>
  <p v-if="error && !b" role="alert" class="text-bad">{{ error.message }}</p>
  <USkeleton v-else-if="!b" class="h-96 rounded-xl" aria-label="Loading" />
  <div v-else class="space-y-4 text-sm">
    <p v-if="b.fridges || b.books" class="flex flex-wrap gap-x-6 gap-y-1 rounded-md bg-warning/10 p-3"><RouterLink v-if="b.fridges" to="/pharmacy/fridges" class="link">{{ many(b.fridges, 'fridge') }} to look at</RouterLink><RouterLink v-if="b.books" to="/pharmacy/book" class="link">{{ many(b.books, 'controlled medicine') }} with another number on the shelf than in the book</RouterLink></p>
    <input v-model="search" type="search" class="input max-w-sm" aria-label="Find a patient or a number" placeholder="Find a patient or a number">
    <div class="grid grid-cols-1 items-start gap-4 lg:grid-cols-3">
      <section v-for="c in columns" :key="c.key" class="panel p-4" :aria-label="c.title"><h2 class="font-semibold">{{ c.title }} <span class="font-normal text-quiet">{{ c.cards.length }}</span></h2>
        <p v-if="!c.cards.length" class="mt-2 text-quiet">{{ search ? 'Nobody with this name.' : c.empty }}</p>
        <ul class="mt-3 space-y-2"><li v-for="x in c.cards" :key="x.id"><RouterLink :to="`/pharmacy/bench/${x.id}`" class="block rounded-md border border-line p-3 hover:border-brand">
          <span class="flex justify-between gap-3"><span class="font-medium">{{ x.patient }}</span><span class="shrink-0 text-quiet">{{ x.number }}</span></span>
          <span class="mt-0.5 block text-quiet">{{ many(x.medicines, 'medicine') }}, {{ formatMoment(x.since) }}</span>
          <span v-if="x.open || x.controlled || x.cold || Number(x.toPay)" class="mt-2 flex flex-wrap gap-2 text-xs"><span v-if="x.open" class="rounded-full bg-error/10 px-2.5 py-1 text-bad">{{ many(x.open, 'finding') }} to answer</span><span v-if="x.cold" class="rounded-full border border-line px-2.5 py-1">In the fridge</span><span v-if="x.controlled" class="rounded-full border border-line px-2.5 py-1">In the safe</span><span v-if="Number(x.toPay)" class="rounded-full border border-line px-2.5 py-1">{{ formatMoney(x.toPay) }} to pay</span></span>
        </RouterLink></li></ul></section>
      <div class="space-y-4">
        <section v-if="can('pharmacy.request.view')" class="panel p-4" aria-label="Patients asked"><h2 class="font-semibold">Patients asked <span class="font-normal text-quiet">{{ b.requests.length }}</span></h2><p v-if="!b.requests.length" class="mt-2 text-quiet">No open question.</p>
          <ul class="mt-3 divide-y divide-line"><li v-for="q in b.requests" :key="q.id" class="py-3 first:pt-0"><p class="font-medium">{{ q.patient }}</p><p>{{ q.about }}</p><p v-if="q.text" class="text-quiet">{{ q.text }}</p><p class="mt-1 flex flex-wrap gap-x-4 gap-y-1"><button v-if="q.prescription && can('pharmacy.request.edit')" type="button" class="link" @click="prepare(`/api/pharmacy/requests/${q.id}/prepare`)">Make it ready</button><RouterLink :to="`/r/pharmacy.request/${q.id}`" class="link">Answer</RouterLink></p></li></ul></section>
        <section v-if="can('pharmacy.prescription.view')" class="panel p-4" aria-label="Runs out soon"><h2 class="font-semibold">Runs out soon <span class="font-normal text-quiet">{{ b.due.length }}</span></h2><p v-if="!b.due.length" class="mt-2 text-quiet">Nobody needs more in the next days.</p>
          <ul class="mt-3 divide-y divide-line"><li v-for="d in b.due" :key="d.id" class="flex flex-wrap items-center justify-between gap-2 py-2.5"><span><RouterLink :to="`/r/pharmacy.prescription/${d.id}`" class="link">{{ d.patient }}</RouterLink><span class="block text-quiet">{{ d.number }}, around {{ formatDate(d.on) }}</span></span><UButton v-if="can('pharmacy.fill.edit')" size="sm" color="neutral" variant="outline" :aria-label="`Make ready for ${d.patient}`" @click="prepare(`/api/pharmacy/prescriptions/${d.id}/prepare`)">Make ready</UButton></li></ul></section>
      </div>
    </div>
  </div>
</template>
