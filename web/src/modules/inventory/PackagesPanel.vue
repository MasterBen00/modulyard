<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get, post } from '../../core/api'
import { formatNumber } from '../../core/format'
import { newWith, type Rec, type RecordType } from '../../core/records/types'
import { can } from '../../core/session'
import { attempt } from '../../core/ui/toast'
import { tree, type Packed } from './packages'

/** The boxes and pallets of a delivery. */
const props = defineProps<{ type: RecordType; record: Rec }>()
const client = useQueryClient()
const { data } = useQuery({ queryKey: computed(() => ['list', 'packages', props.record.id]), queryFn: () => get<Packed>(`/api/inventory/deliveries/${props.record.id}/packages`), enabled: () => can('inventory.package.view') })
const rows = computed(() => tree(data.value?.packages ?? []))
const weight = computed(() => { const outer = rows.value.filter((r) => !r.level); return outer.length && outer.every((r) => r.pack.weight !== null) ? outer.reduce((sum, r) => sum + Number(r.pack.weight), 0) : null })
const more = computed(() => newWith('inventory.package', { deliveryId: props.record.id }, { deliveryId: String(props.record.values.number) }))
const busy = ref(false)
async function rest() {
  busy.value = true
  if (await attempt(() => post(`/api/inventory/deliveries/${props.record.id}/packages`, { kind: 'BOX' }), 'Packed')) await client.invalidateQueries({ queryKey: ['list'] })
  busy.value = false
}
const open = computed(() => can('inventory.package.create') && props.record.values.state !== 'CANCELLED' && !props.record.archived)
</script>

<template>
  <section v-if="data && (rows.length || open)" class="panel p-4 text-sm" aria-label="Packages">
    <h2 class="flex items-center gap-2 font-semibold"><UIcon name="i-lucide-package" class="size-4 text-quiet" />Packages</h2>
    <ul v-if="rows.length" class="mt-3 space-y-1.5">
      <li v-for="r in rows" :key="r.pack.id" class="flex items-baseline justify-between gap-3" :style="{ paddingLeft: `${r.level}rem` }">
        <span class="min-w-0"><RouterLink :to="`/r/inventory.package/${r.pack.id}`" class="link">{{ r.pack.number }}</RouterLink> <span class="text-quiet">{{ r.kind }}{{ r.pack.contents.length ? `, ${r.pack.contents.map((c) => `${formatNumber(c.quantity)} ${c.unit} ${c.item}`).join(', ')}` : '' }}</span></span>
        <span class="shrink-0 tabular-nums">{{ r.pack.weight === null ? '' : `${formatNumber(r.pack.weight)} kg` }}</span>
      </li>
    </ul>
    <p v-if="weight !== null" class="mt-2 font-medium">Together {{ formatNumber(weight) }} kg</p>
    <p v-if="data.left.length" class="mt-2 text-quiet">Not packed yet: {{ data.left.map((c) => `${formatNumber(c.quantity)} ${c.unit} ${c.item}`).join(', ') }}</p>
    <div class="mt-3 flex flex-wrap gap-2">
      <template v-if="open">
        <UButton v-if="data.left.length" :disabled="busy" @click="rest">{{ rows.length ? 'Pack the rest in one' : 'Pack all in one' }}</UButton>
        <UButton color="neutral" variant="outline" icon="i-lucide-plus" :to="more">Add a package</UButton>
      </template>
      <UButton v-if="rows.length" color="neutral" variant="outline" icon="i-lucide-printer" :to="`/inventory/deliveries/${record.id}/labels`">Shipping labels</UButton>
    </div>
  </section>
</template>
