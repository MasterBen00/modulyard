<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get } from '../../core/api'
import { formatMoney, today } from '../../core/format'
import { newWith, type Rec, type RecordType } from '../../core/records/types'
import { can } from '../../core/session'
import TextField from '../../core/ui/TextField.vue'
import FormField from '../../core/ui/FormField.vue'
import type { Place, Step } from './kit'

/** Answers the question on the phone: is it free, and what does it cost? */
const props = defineProps<{ type: RecordType; record: Rec }>()
const next = (day: string) => new Date(Date.parse(day) + 86_400_000).toISOString().slice(0, 10)
const v = ref({ startDate: today(), startTime: '09:00', endDate: next(today()), endTime: '09:00' })
const ready = computed(() => Object.values(v.value).every(Boolean))
const branch = ref('')
const { data, error } = useQuery({
  queryKey: computed(() => ['rental', 'offer', props.record.id, props.record.version, { ...v.value }, branch.value]), enabled: ready, retry: false,
  queryFn: () => get<{ price: string | null; steps: Step[]; free: number; deposit: string; branches: Place[] }>(`/api/rental/offer?${new URLSearchParams({ item: props.record.id, ...v.value, ...(branch.value && { branch: branch.value }) })}`),
})
const name = computed(() => props.record.values.name as string)
</script>

<template>
  <section v-if="can('rental.contract.view') && !record.archived" class="panel space-y-3 p-4 text-sm" aria-label="Free and price">
    <h2 class="font-semibold">Is it free, and what does it cost?</h2>
    <div class="grid grid-cols-2 gap-3"><TextField v-model="v.startDate" label="From" type="date" /><TextField v-model="v.startTime" label="Time" type="time" /><TextField v-model="v.endDate" label="Until" type="date" /><TextField v-model="v.endTime" label="Time back" type="time" /></div>
    <FormField v-if="data?.branches.length || branch" v-slot="x" label="In branch"><select :id="x.id" v-model="branch" class="input"><option value="">Any</option><option v-for="b in data?.branches" :key="b.id" :value="b.id">{{ b.name }}</option></select></FormField>
    <p v-if="error" role="alert" class="text-bad">{{ error.message }}</p>
    <template v-else-if="data">
      <p class="flex items-center gap-1.5 font-medium" :class="data.free ? '' : 'text-bad'"><UIcon :name="data.free ? 'i-lucide-check' : 'i-lucide-x'" class="size-4" />{{ data.free ? `${data.free} free` : 'None free' }}</p>
      <div v-if="data.price !== null" class="space-y-1 tabular-nums"><div v-for="(s, i) in data.steps" :key="i" class="flex justify-between gap-3 text-quiet"><span>{{ s.text }} at {{ formatMoney(s.price) }}</span><span>{{ formatMoney(s.amount) }}</span></div><div class="flex justify-between gap-3 border-t border-line pt-1 font-medium"><span>For one, with tax</span><span>{{ formatMoney(data.price) }}</span></div></div>
      <p v-else class="text-quiet">Its price list has no price for this time.</p>
      <UButton v-if="can('rental.contract.create') && data.free && data.price !== null" color="neutral" variant="outline" icon="i-lucide-plus" :to="newWith('rental.contract', { ...v, ...(branch && { branchId: branch, branchIdLabel: data.branches.find((b) => b.id === branch)?.name }), lines: [{ itemId: record.id, itemIdLabel: name, quantity: 1 }] })">Start a rental</UButton>
    </template>
  </section>
</template>
