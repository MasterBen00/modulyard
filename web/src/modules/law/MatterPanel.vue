<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get } from '../../core/api'
import type { Rec, RecordType } from '../../core/records/types'
import { can } from '../../core/session'
import DatesPanel from './DatesPanel.vue'
import FilesPanel from './FilesPanel.vue'
import IntakePanel from './IntakePanel.vue'
import MoneyPanel from './MoneyPanel.vue'
import TimePanel from './TimePanel.vue'
import { type MatterData } from './office'

const props = defineProps<{ record: Rec; type: RecordType }>()
const path = computed(() => `/api/law/matters/${props.record.id}`)
const client = useQueryClient()
const { data, error } = useQuery({ queryKey: computed(() => ['law', path.value]), queryFn: () => get<MatterData>(path.value), retry: false })
const refresh = () => Promise.all(['law', 'record', 'list'].map((key) => client.invalidateQueries({ queryKey: [key] })))
const tab = ref('Intake')
const tabs = computed(() => [
  'Intake', 'Dates',
  ...(can('law.time.write') ? ['Time'] : []),
  ...(can('law.bill.write') ? ['Bills'] : []),
  ...(can('law.trust.move') || can('law.trust.approve') ? ['Client money'] : []),
  'Files',
])
</script>

<template>
  <section class="panel min-w-0 space-y-4 p-4 text-sm sm:p-5" aria-label="Law office">
    <nav aria-label="Matter sections" class="flex flex-wrap gap-1 border-b border-line pb-2">
      <button v-for="name in tabs" :key="name" type="button" class="rounded-md px-2.5 py-2 text-sm font-medium" :class="tab === name ? 'bg-brand/10 text-brand' : 'text-quiet hover:bg-muted'" :aria-current="tab === name ? 'page' : undefined" @click="tab = name">{{ name }}</button>
    </nav>
    <p v-if="error" role="alert" class="text-bad">{{ error.message }}</p>
    <p v-else-if="!data" role="status" class="text-quiet">Loading matter</p>
    <template v-else>
      <IntakePanel v-if="tab === 'Intake'" :key="record.id" v-bind="{ record, data, path, refresh }" />
      <DatesPanel v-else-if="tab === 'Dates'" :key="record.id" v-bind="{ record, data, path, refresh }" />
      <TimePanel v-else-if="tab === 'Time'" :key="record.id" v-bind="{ record, data, path, refresh }" />
      <MoneyPanel v-else-if="tab === 'Bills' || tab === 'Client money'" :key="record.id + tab" v-bind="{ record, data, path, refresh }" :trust="tab === 'Client money'" />
      <FilesPanel v-else :key="record.id" v-bind="{ record, data, path, refresh }" />
    </template>
  </section>
</template>
