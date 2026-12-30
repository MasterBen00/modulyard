<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { ref } from 'vue'
import { useRouter } from 'vue-router'
import { get, post } from '../../core/api'
import { formatDate, formatNumber } from '../../core/format'
import type { Rec, RecordType } from '../../core/records/types'
import { can } from '../../core/session'
import { attempt } from '../../core/ui/toast'
import { STATES, type RxView } from './kit'

/** What may still be handed out for a prescription, and what was. */
const props = defineProps<{ type: RecordType; record: Rec }>()
const client = useQueryClient()
const router = useRouter()
const path = `/api/pharmacy/prescriptions/${props.record.id}`
const { data: x, error } = useQuery({ queryKey: ['side', 'pharmacy.prescription', props.record.id], queryFn: () => get<RxView>(path) })
const without = ref<string[]>([])
const prepare = () => attempt(async () => {
  const lines = x.value!.lines.filter((l) => Number(l.left) > 0 && !without.value.includes(l.id))
  const { id } = await post<{ id: string }>(`${path}/prepare`, lines.map((l) => ({ line: l.id })))
  await Promise.all(['pharmacy', 'record', 'list', 'side'].map((k) => client.invalidateQueries({ queryKey: [k] })))
  await router.push(`/pharmacy/bench/${id}`)
})
</script>

<template>
  <section class="panel space-y-3 p-4 text-sm" aria-label="Hand out">
    <h2 class="font-semibold">Hand out</h2>
    <p v-if="error" role="alert" class="text-bad">{{ error.message }}</p>
    <template v-if="x"><p v-if="x.why" class="text-quiet">{{ x.why }}</p>
      <ul class="space-y-2"><li v-for="l in x.lines" :key="l.id"><component :is="x.usable && Number(l.left) > 0 && x.lines.length > 1 ? 'label' : 'div'" class="flex items-start gap-2"><input v-if="x.usable && Number(l.left) > 0 && x.lines.length > 1" type="checkbox" class="mt-0.5" :checked="!without.includes(l.id)" @change="without = ($event.target as HTMLInputElement).checked ? without.filter((i) => i !== l.id) : [...without, l.id]">
        <span>{{ l.name }}<span class="block text-quiet">{{ Number(l.left) > 0 ? `${formatNumber(l.left)} left` : 'Everything was handed out' }}{{ l.free !== null && Number(l.left) > 0 ? `, ${formatNumber(l.free)} on the shelf` : '' }}</span></span></component></li></ul>
      <UButton v-if="x.current" size="sm" icon="i-lucide-store" :to="`/pharmacy/bench/${x.current}`">It is at the counter</UButton>
      <UButton v-else-if="x.usable && can('pharmacy.fill.edit')" size="sm" icon="i-lucide-shopping-bag" :disabled="x.lines.every((l) => Number(l.left) <= 0 || without.includes(l.id))" @click="prepare">Make it ready</UButton>
      <div v-if="x.fills.length" class="border-t border-line pt-3"><h3 class="font-medium">Until now</h3><ul class="mt-1 space-y-1"><li v-for="f in x.fills" :key="f.id"><RouterLink :to="`/pharmacy/bench/${f.id}`" class="link">{{ f.number }}</RouterLink><span class="text-quiet">, {{ formatDate(f.date) }}, {{ STATES[f.state]?.toLowerCase() }}</span></li></ul></div></template>
  </section>
</template>
