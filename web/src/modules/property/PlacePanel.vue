<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed } from 'vue'
import { get } from '../../core/api'
import { formatNumber } from '../../core/format'
import { newWith, type Rec, type RecordType } from '../../core/records/types'
import { can } from '../../core/session'
import OpenAccounts from './OpenAccounts.vue'

const props = defineProps<{ type: RecordType; record: Rec }>()
const { data } = useQuery({ queryKey: computed(() => ['property', 'place', props.record.id, props.record.version]), queryFn: () => get<{ units: number; let: number; leaving: number; size: string | null; repairs: number }>(`/api/property/properties/${props.record.id}`) })
const start = (type: string) => newWith(type, { propertyId: props.record.id }, { propertyId: props.record.values.name as string })
</script>

<template>
  <section v-if="data" class="panel p-4 text-sm" aria-label="At a glance">
    <h2 class="font-semibold">At a glance</h2>
    <template v-if="data.units">
      <p class="mt-2 text-2xl font-semibold tabular-nums">{{ data.let }} <span class="text-base font-normal text-quiet">of {{ data.units }} units let</span></p>
      <div class="mt-2 h-2 overflow-hidden rounded-full bg-raised" role="img" :aria-label="`${Math.round((data.let / data.units) * 100)} percent let`"><div class="h-full rounded-full bg-brand" :style="{ width: `${(data.let / data.units) * 100}%` }" /></div>
    </template>
    <p v-else class="mt-2 text-quiet">Add its units, so they can be let.</p>
    <dl class="mt-3 space-y-1.5 tabular-nums"><div class="flex justify-between"><dt class="text-quiet">Tenants who leave</dt><dd>{{ data.leaving }}</dd></div><div class="flex justify-between"><dt class="text-quiet">Open repairs</dt><dd>{{ data.repairs }}</dd></div><div v-if="data.size" class="flex justify-between"><dt class="text-quiet">Size</dt><dd>{{ formatNumber(data.size) }} m²</dd></div></dl>
    <div v-if="!record.archived" class="mt-3 flex flex-wrap gap-2">
      <UButton v-if="can('property.unit.create')" color="neutral" variant="outline" icon="i-lucide-plus" :to="start('property.unit')">Add a unit</UButton>
      <UButton v-if="can('property.cost.create')" color="neutral" variant="outline" icon="i-lucide-split" :to="start('property.cost')">Share a cost</UButton>
      <UButton v-if="can('property.notice.create')" color="neutral" variant="outline" icon="i-lucide-megaphone" :to="start('property.notice')">Write a notice</UButton>
    </div>
    <OpenAccounts v-if="!record.archived && can('property.property.edit')" :id="record.id" />
  </section>
</template>
