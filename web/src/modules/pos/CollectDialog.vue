<script setup lang="ts">
import { keepPreviousData, useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { formatDate, formatMoment } from '../../core/format'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'
import * as money from './money'
import { newKey } from './store'
import { amount, ask, cashierId, shift, start } from './till'

/** Online orders that customers pick up here. */
interface Order { id: string; type: string; number: string; customer: string; phone: string | null; date: string; ready: string | null; total: string; toPay: string; goods: string[]; note: string | null; comes: string | null }
const emit = defineEmits<{ close: [] }>()
const queries = useQueryClient()
const find = ref('')
const { data, error } = useQuery({ queryKey: computed(() => ['pos', 'collect', find.value.trim()]), queryFn: () => ask<Order[]>('GET', `/api/pos/collect?find=${encodeURIComponent(find.value.trim())}`), staleTime: 0, placeholderData: keepPreviousData })
const one = ref<Order | null>(null)
const methods = start.value!.methods.filter((m) => ['CASH', 'CARD', 'WALLET'].includes(m.kind))
const method = ref(methods[0]?.id ?? '')
let key = newKey()
const { busy, problem, fields, submit } = useForm()
function open(o: Order | null) { one.value = o; key = newKey(); problem.value = '' }
async function hand() {
  const o = one.value!
  if (!(await submit(() => ask('POST', `/api/pos/collect/${o.type}/${o.id}`, { key, shiftId: shift.value!.id, cashierId: cashierId.value, methodId: money.isZero(o.toPay) ? null : method.value })))) return
  open(null)
  toast(`${o.number} was handed over`)
  await queries.invalidateQueries({ queryKey: ['pos', 'collect'] })
}
</script>

<template>
  <ModalDialog :title="one ? `${one.number}, ${one.customer}` : 'Online orders to collect'" @close="emit('close')">
    <template v-if="!one">
      <input v-model="find" type="search" class="input min-h-11" aria-label="Name, phone or number" placeholder="Name, phone or number" autofocus />
      <p v-if="error" role="alert" class="mt-3 text-sm text-bad">{{ error.message }}</p>
      <ul v-else class="mt-2 divide-y divide-line">
        <li v-for="o in data" :key="o.id"><button type="button" class="flex min-h-12 w-full items-center justify-between gap-3 rounded-lg px-2 py-2 text-left text-sm hover:bg-raised" @click="open(o)">
          <span class="min-w-0"><span class="block truncate font-medium">{{ o.customer }}</span><span class="block truncate text-quiet">{{ o.number }}, {{ o.comes ? `comes ${formatMoment(o.comes)}, ` : '' }}{{ o.ready ? `ready since ${formatDate(o.ready)}` : 'not ready yet' }}</span></span>
          <span class="shrink-0 text-right tabular-nums">{{ amount(o.total) }}<span class="block text-quiet">{{ money.isZero(o.toPay) ? 'Paid' : 'To pay' }}</span></span>
        </button></li>
        <li v-if="data && !data.length" class="py-6 text-center text-sm text-quiet">No order waits{{ find ? ' under this name' : ' to be collected' }}.</li>
      </ul>
    </template>
    <form v-else class="space-y-4 text-sm" novalidate @submit.prevent="hand">
      <p v-if="!one.ready" class="rounded-xl bg-warning/15 px-4 py-3">Nobody marked this as ready yet. Check that the goods are complete.</p>
      <ul class="divide-y divide-line border-y border-line"><li v-for="(g, i) in one.goods" :key="i" class="break-words py-2">{{ g }}</li></ul>
      <p v-if="one.comes" class="font-medium">Comes {{ formatMoment(one.comes) }}</p>
      <p v-if="one.phone" class="text-quiet">Phone: {{ one.phone }}</p>
      <p v-if="one.note" class="break-words whitespace-pre-wrap text-quiet">{{ one.note }}</p>
      <p v-if="money.isZero(one.toPay)" class="text-base font-medium">Paid already. Nothing to take.</p>
      <template v-else>
        <p class="flex justify-between text-base font-medium"><span>To pay</span><span class="tabular-nums">{{ amount(one.toPay) }}</span></p>
        <FormField v-slot="f" label="How" :error="fields.methodId"><select :id="f.id" v-model="method" class="input min-h-11"><option v-for="m in methods" :key="m.id" :value="m.id">{{ m.name }}</option></select></FormField>
      </template>
      <p v-if="problem && !Object.keys(fields).length" role="alert" class="text-bad">{{ problem }}</p>
      <div class="flex gap-2"><UButton type="submit" size="lg" :loading="busy">{{ money.isZero(one.toPay) ? 'Hand it over' : 'Paid, hand it over' }}</UButton><UButton color="neutral" variant="outline" size="lg" @click="open(null)">Back</UButton></div>
    </form>
  </ModalDialog>
</template>
