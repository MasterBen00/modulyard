<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get, post } from '../../core/api'
import { formatNumber } from '../../core/format'
import LinkInput from '../../core/records/LinkInput.vue'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'
import { readLots } from './lots'

/** What comes out next to the product, such as sawdust. */
const props = defineProps<{ order: string; version: number; run: boolean }>()
interface Line { item: string; name: string; unit: string; tracking: string; expected: string; got: string }
const client = useQueryClient()
const url = computed(() => `/api/manufacturing/orders/${props.order}/by-products`)
const { data } = useQuery({ queryKey: computed(() => ['list', 'by-products', props.order, props.version]), queryFn: () => get<Line[]>(url.value) })
const asking = ref<{ line: Line | null } | null>(null)
const item = ref<string | null>(null)
const quantity = ref('')
const lots = ref('')
const form = useForm()
function open(line: Line | null) {
  form.problem.value = ''
  form.fields.value = {}
  item.value = line?.item ?? null
  quantity.value = line && Number(line.expected) > Number(line.got) ? String(Number((Number(line.expected) - Number(line.got)).toFixed(6))) : ''
  lots.value = ''
  asking.value = { line }
}
async function save() {
  if (!(await form.submit(() => post(url.value, { item: item.value, quantity: quantity.value.replace(/[\s,]/g, '') || null, lots: readLots(lots.value) })))) return
  toast('Added to stock')
  asking.value = null
  await client.invalidateQueries()
}
</script>

<template>
  <section v-if="data && (data.length || run)" class="panel p-4 text-sm" aria-label="By-products">
    <h2 class="font-semibold">By-products</h2>
    <p v-if="!data.length" class="mt-1 text-quiet">Something else came out of this work? Add it to stock here. Its value is taken off the cost.</p>
    <ul v-else class="mt-2 divide-y divide-line">
      <li v-for="l in data" :key="l.item" class="py-2.5">
        <div class="flex justify-between gap-3"><RouterLink :to="`/r/catalogue.item/${l.item}`" class="link min-w-0 break-words">{{ l.name }}</RouterLink><span class="shrink-0 tabular-nums">{{ formatNumber(l.got) }}<template v-if="Number(l.expected)"> of {{ formatNumber(l.expected) }}</template> {{ l.unit }}</span></div>
        <button v-if="run" type="button" class="link mt-1" :aria-label="`Add ${l.name} to stock`" @click="open(l)">Add to stock</button>
      </li>
    </ul>
    <UButton v-if="run" class="mt-3" color="neutral" variant="outline" icon="i-lucide-plus" @click="open(null)">Add something else</UButton>
    <ModalDialog v-if="asking" :title="asking.line ? `Add ${asking.line.name}` : 'Add a by-product'" @close="asking = null">
      <form class="space-y-4" novalidate @submit.prevent="save">
        <FormField v-if="!asking.line" v-slot="x" label="Item" required :error="form.fields.value.item"><LinkInput :id="x.id" v-model="item" link-to="catalogue.item" where="kind=GOODS" :invalid="x.invalid" :describedby="x.describedby" /></FormField>
        <TextField v-model="quantity" :label="asking.line ? `Quantity in ${asking.line.unit}` : 'Quantity'" required inputmode="decimal" :error="form.fields.value.quantity" />
        <FormField v-if="!asking.line || asking.line.tracking !== 'NONE'" v-slot="x" label="Batch or serial numbers" :error="form.fields.value.lots"><textarea :id="x.id" v-model="lots" class="input min-h-16" :aria-invalid="x.invalid" :aria-describedby="x.describedby" /></FormField>
        <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-bad">{{ form.problem.value }}</p>
        <UButton type="submit" :loading="form.busy.value">Add to stock</UButton>
      </form>
    </ModalDialog>
  </section>
</template>
