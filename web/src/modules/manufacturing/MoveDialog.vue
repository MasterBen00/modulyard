<script setup lang="ts">
import { useQueryClient } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { post } from '../../core/api'
import { formatNumber } from '../../core/format'
import LinkInput from '../../core/records/LinkInput.vue'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'
import { type Material, readLots } from './lots'

const props = defineProps<{ order: string; line: Material | null; back: boolean }>()
const emit = defineEmits<{ close: [] }>()
const client = useQueryClient()
const form = useForm()
const item = ref<string | null>(null)
const quantity = ref(props.line && !props.back ? formatNumber(Math.max(0, Number(props.line.quantity) - Number(props.line.used)) || '').replace(/[^\d.,-]/g, '') : '')
const lots = ref('')
const title = computed(() => (props.back ? `Put ${props.line!.name} back` : props.line ? `Take ${props.line.name}` : 'Take something else'))
const field = (name: string) => form.fields.value[name] ?? form.fields.value[`lines.0.${name}`]
async function save() {
  const amount = quantity.value.replace(/[\s,]/g, '')
  const url = `/api/manufacturing/orders/${props.order}`
  if (!(await form.submit(() => props.back ? post(`${url}/back`, { material: props.line!.id, quantity: amount, lots: readLots(lots.value) }) : post(`${url}/take`, { lines: [{ material: props.line?.id ?? null, item: item.value, quantity: amount, lots: readLots(lots.value) }] })))) return
  toast(props.back ? 'Back in stock' : 'Taken from stock')
  emit('close')
  await client.invalidateQueries()
}
</script>

<template>
  <ModalDialog :title @close="emit('close')">
    <form class="space-y-4 text-sm" novalidate @submit.prevent="save">
      <p v-if="!line" class="text-quiet">For what the list does not name, or for more than it says. Its cost goes to this order.</p>
      <FormField v-if="!line" v-slot="x" label="Item" :error="field('item')"><LinkInput :id="x.id" v-model="item" link-to="catalogue.item" where="kind=GOODS" :invalid="x.invalid" :describedby="x.describedby" /></FormField>
      <FormField v-slot="x" :label="line ? `Quantity in ${line.unit}` : 'Quantity'" :error="field('quantity')" :help="back ? `${formatNumber(line!.used)} were taken.` : line ? `${formatNumber(line.reserved)} kept for this order, ${formatNumber(line.free)} more in stock.` : undefined"><input :id="x.id" v-model="quantity" class="input text-right tabular-nums" inputmode="decimal" :aria-invalid="x.invalid" :aria-describedby="x.describedby" /></FormField>
      <FormField v-if="!line || line.tracking !== 'NONE'" v-slot="x" label="Batch or serial numbers" help="Leave it empty to take them in the usual order."><textarea :id="x.id" v-model="lots" class="input min-h-20 font-mono" :aria-describedby="x.describedby" /></FormField>
      <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-bad">{{ form.problem.value }}</p>
      <UButton type="submit" :loading="form.busy.value">{{ back ? 'Put back' : 'Take from stock' }}</UButton>
    </form>
  </ModalDialog>
</template>
