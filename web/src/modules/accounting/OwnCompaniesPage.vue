<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { ref } from 'vue'
import { get } from '../../core/api'
import { formatMoney, today } from '../../core/format'
import FormField from '../../core/ui/FormField.vue'
import PageHeader from '../../core/ui/PageHeader.vue'

/** What two companies of the same owner have in their books about each other. */
interface Side { currency: string; open: string; sold: string; bought: string }
interface Pair { contactId: string; contact: string; company: string; ours: Side; theirs: Side | null; why: string | null }
const from = ref(`${today().slice(0, 4)}-01-01`)
const to = ref(today())
const { data, error } = useQuery({ queryKey: ['list', 'own-companies', from, to], queryFn: () => get<Pair[]>(`/api/accounting/own-companies?from=${from.value}&to=${to.value}`), enabled: () => !!from.value && !!to.value })
const rows = (p: Pair) => {
  const t = p.theirs
  const same = t?.currency === p.ours.currency
  const row = (title: string, a: string, b: string | undefined, sign: number) => ({ title, ours: formatMoney(a, p.ours.currency), theirs: t ? formatMoney(b, t.currency) : '', difference: same ? Number(a) - sign * Number(b) : null })
  return [row(`${p.company} owes us`, p.ours.open, t?.open, -1), row('We sold to them, before tax', p.ours.sold, t?.bought, 1), row('We bought from them, before tax', p.ours.bought, t?.sold, 1)]
}
</script>

<template>
  <PageHeader title="Between your companies" note="Both books should say the same. Take these amounts out when you add your companies up." />
  <div class="mb-6 flex flex-wrap gap-4">
    <FormField v-slot="x" label="From"><input :id="x.id" v-model="from" type="date" class="input" /></FormField>
    <FormField v-slot="x" label="To"><input :id="x.id" v-model="to" type="date" class="input" /></FormField>
  </div>
  <p v-if="error" role="alert" class="text-bad">{{ error.message }}</p>
  <UEmpty v-else-if="data?.length === 0" icon="i-lucide-building-2" title="No company named yet" description="Open the contact that is your other company, and choose which one it is." class="max-w-3xl" />
  <section v-for="p in data" :key="p.contactId" class="panel mb-6 max-w-4xl p-5" :aria-label="p.company">
    <h2 class="font-semibold"><RouterLink :to="`/r/contacts.contact/${p.contactId}`" class="link">{{ p.company }}</RouterLink></h2>
    <p v-if="p.why" class="mt-1 text-sm text-quiet">{{ p.why }}</p>
    <div class="mt-3 overflow-x-auto"><table class="table">
      <thead><tr><th>What</th><th class="text-right">Our books</th><th class="text-right">Their books</th><th class="text-right">Difference</th></tr></thead>
      <tbody><tr v-for="r in rows(p)" :key="r.title"><td>{{ r.title }}</td><td class="text-right whitespace-nowrap tabular-nums">{{ r.ours }}</td><td class="text-right whitespace-nowrap tabular-nums">{{ r.theirs }}</td>
        <td class="text-right whitespace-nowrap tabular-nums" :class="r.difference ? 'text-bad' : ''">{{ r.difference === null ? '' : r.difference ? formatMoney(r.difference) : 'None' }}</td></tr></tbody>
    </table></div>
    <p v-if="p.theirs && p.theirs.currency === p.ours.currency && rows(p).some((r) => r.difference)" class="mt-3 text-sm text-quiet">A paper is probably still a draft on one side, or was posted on another day.</p>
  </section>
</template>
