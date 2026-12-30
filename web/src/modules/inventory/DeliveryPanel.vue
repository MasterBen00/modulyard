<script setup lang="ts">
import { useQueryClient } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { post, put } from '../../core/api'
import { formatNumber } from '../../core/format'
import LinkInput from '../../core/records/LinkInput.vue'
import type { Rec, RecordType } from '../../core/records/types'
import { can } from '../../core/session'
import { useForm } from '../../core/ui/form'
import PackagesPanel from './PackagesPanel.vue'
import WorkPanel from './WorkPanel.vue'

const props = defineProps<{ type: RecordType; record: Rec }>()
const client = useQueryClient()
const form = useForm()
const mode = ref<'move' | 'split' | null>(null)
const warehouse = ref<string | null>(null)
const splitId = ref<string | null>(null)
const quantities = ref<Record<string, string>>({})
interface Line { id: string; itemIdLabel: string; unitIdLabel?: string; quantity: string }
const lines = computed(() => props.record.values.lines as Line[] | undefined ?? [])
const selected = computed(() => Object.fromEntries(Object.entries(quantities.value)
  .map(([id, value]) => [id, value.trim().replaceAll(',', '')] as const)
  .filter(([, value]) => value && Number(value) !== 0)))
const canMove = computed(() => !props.record.archived && props.record.values.kind === 'CUSTOMER'
  && ['WAITING', 'READY'].includes(String(props.record.values.state))
  && can('inventory.delivery.edit') && can('inventory.delivery.reserve') && can('inventory.warehouse.view'))

function close() {
  mode.value = null
  warehouse.value = null
  quantities.value = {}
  form.problem.value = ''
}

async function saveWarehouse() {
  const { id, version } = props.record
  if (!warehouse.value) return
  const request = { warehouse: warehouse.value, version }
  if (await form.submit(async () => {
    if (mode.value === 'split') {
      splitId.value = (await post<{ id: string }>(`/api/inventory/deliveries/${id}/split`, { ...request, quantities: selected.value })).id
    } else await put(`/api/inventory/deliveries/${id}/warehouse`, request)
  })) {
    close()
    await Promise.all([
      client.invalidateQueries({ queryKey: ['record', props.type.key, id] }),
      client.invalidateQueries({ queryKey: ['side', props.type.key, id] }),
      client.invalidateQueries({ queryKey: ['list', props.type.key] }),
    ])
  }
}
</script>

<template>
  <WorkPanel :type :record />
  <section v-if="canMove" class="panel space-y-2 p-4 text-sm" aria-label="Delivery warehouse">
    <h2 class="font-semibold">Delivery warehouse</h2>
    <p v-if="record.labels.warehouseId" class="text-quiet">{{ record.labels.warehouseId }}</p>
    <p v-if="splitId" role="status"><RouterLink :to="`/r/inventory.delivery/${splitId}`" class="link">Open the new delivery</RouterLink></p>
    <div v-if="!mode" class="flex flex-wrap gap-2">
      <UButton color="neutral" variant="outline" @click="mode = 'move'">Change warehouse</UButton>
      <UButton v-if="can('inventory.delivery.create')" color="neutral" variant="outline" @click="mode = 'split'">Split delivery</UButton>
    </div>
    <form v-else class="space-y-2" @submit.prevent="saveWarehouse">
      <LinkInput id="delivery-new-warehouse" v-model="warehouse" link-to="inventory.warehouse" name="New warehouse" />
      <div v-if="mode === 'split'" class="space-y-2">
        <p class="text-quiet">Enter what should ship from the new warehouse.</p>
        <label v-for="line in lines" :key="line.id" class="flex flex-wrap items-center justify-between gap-x-3 gap-y-1">
          <span>{{ line.itemIdLabel }} <span class="text-quiet">({{ formatNumber(line.quantity) }} {{ line.unitIdLabel }})</span></span>
          <input v-model="quantities[line.id]" type="text" inputmode="decimal" class="input w-24" :aria-label="`Quantity to move for ${line.itemIdLabel}`" />
        </label>
      </div>
      <p v-if="form.problem.value" role="alert" class="text-bad">{{ form.problem.value }}</p>
      <div class="flex flex-wrap gap-2">
        <UButton type="submit" :disabled="!warehouse || warehouse === record.values.warehouseId || mode === 'split' && !Object.keys(selected).length" :loading="form.busy.value">{{ mode === 'split' ? 'Create split delivery' : 'Reserve at new warehouse' }}</UButton>
        <UButton type="button" color="neutral" variant="ghost" :disabled="form.busy.value" @click="close">Cancel</UButton>
      </div>
    </form>
  </section>
  <PackagesPanel :type :record />
</template>
