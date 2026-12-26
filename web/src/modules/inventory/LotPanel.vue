<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get, post } from '../../core/api'
import { formatDate, formatNumber } from '../../core/format'
import type { Rec, RecordType } from '../../core/records/types'
import { can } from '../../core/session'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import FormField from '../../core/ui/FormField.vue'
import { useForm } from '../../core/ui/form'
import { attempt, toast } from '../../core/ui/toast'

const props = defineProps<{ type: RecordType; record: Rec }>()
interface Batch { id: string; item: string; number: string; state: string; here: string; unit: string }
interface Who { id: string; name: string; email: string | null; phone: string | null; number: string; quantity: string; unit: string; last: string; told: string | null }
const path = `/api/inventory/lots/${props.record.id}`
const client = useQueryClient()
const { data, error } = useQuery({ queryKey: ['recall', props.record.id], queryFn: () => get<{ batches: Batch[]; customers: Who[] }>(`${path}/recall`), enabled: can('inventory.stock.view') })
const state = computed(() => props.record.values.state as string)
const made = computed(() => data.value?.batches.filter((b) => b.id !== props.record.id) ?? [])
const loose = computed(() => state.value !== 'FINE' && made.value.some((b) => b.state === 'FINE'))
const toTell = computed(() => new Set(data.value?.customers.filter((c) => c.email && !c.told).map((c) => c.id)).size)
const toCall = computed(() => new Set(data.value?.customers.filter((c) => !c.email).map((c) => c.id)).size)
const names: Record<string, string> = { FINE: 'Fine', HELD: 'Held', RECALLED: 'Called back' }
const telling = ref(false)
const message = ref('')
const form = useForm()
async function hold() {
  await attempt(() => post(`${path}/hold-made-with-it`), 'Held')
  await client.invalidateQueries()
}
async function tell() {
  if (!(await form.submit(() => post(`${path}/tell`, { message: message.value })))) return
  telling.value = false
  toast('Emails are on their way')
  await client.invalidateQueries()
}
</script>

<template>
  <section v-if="can('inventory.stock.view')" class="panel p-4 text-sm" aria-label="Where it went">
    <h2 class="flex items-center gap-2 font-semibold"><UIcon name="i-lucide-route" class="size-4 text-quiet" />Where it went</h2>
    <p v-if="state !== 'FINE'" class="mt-2 text-warning">{{ names[state] }}: {{ record.values.holdReason }}. It cannot be sent or used.</p>
    <p v-if="error" role="alert" class="mt-3 text-bad">{{ error.message }}</p>
    <template v-else-if="data">
      <ul class="mt-3 space-y-1">
        <li v-for="b in data.batches" :key="b.id" class="flex justify-between gap-3">
          <span v-if="b.id === record.id">Still here</span>
          <RouterLink v-else :to="`/r/inventory.lot/${b.id}`" class="link min-w-0 truncate">{{ b.item }}, {{ b.number }}</RouterLink>
          <span class="shrink-0 tabular-nums">{{ formatNumber(b.here) }} {{ b.unit }}<span v-if="b.id !== record.id" class="text-quiet">, {{ names[b.state] }}</span></span>
        </li>
      </ul>
      <p v-if="made.length" class="mt-1 text-quiet">The other batches were made with this one.</p>
      <UButton v-if="loose && can('inventory.lot.edit')" class="mt-2" color="neutral" variant="outline" @click="hold">Hold what was made with it</UButton>
      <h3 class="mt-4 font-medium">Customers who have some</h3>
      <p v-if="!data.customers.length" class="mt-1 text-quiet">Nobody.</p>
      <ul v-else class="mt-1 max-h-72 space-y-2 overflow-y-auto">
        <li v-for="c in data.customers" :key="c.id + c.number" class="flex justify-between gap-3">
          <span class="min-w-0"><RouterLink :to="`/r/contacts.contact/${c.id}`" class="link">{{ c.name }}</RouterLink><span class="block text-quiet">{{ c.told ? `Told on ${formatDate(c.told.slice(0, 10))}` : (c.email ?? c.phone ?? 'No email or phone') }}</span></span>
          <span class="shrink-0 text-right tabular-nums">{{ formatNumber(c.quantity) }} {{ c.unit }}<span class="block text-quiet">{{ formatDate(c.last) }}</span></span>
        </li>
      </ul>
      <template v-if="state === 'RECALLED' && can('inventory.lot.recall')">
        <UButton v-if="toTell" class="mt-3" icon="i-lucide-mail" @click="telling = true">Email {{ toTell }} {{ toTell === 1 ? 'customer' : 'customers' }}</UButton>
        <p v-if="toCall" class="mt-2 text-warning">{{ toCall }} without an email address. Call them.</p>
      </template>
    </template>
    <ModalDialog v-if="telling" title="Call this batch back" @close="telling = false">
      <form class="space-y-4" novalidate @submit.prevent="tell">
        <FormField v-slot="x" label="What is wrong, and what should they do?" :error="form.fields.value.message"><textarea :id="x.id" v-model="message" class="input min-h-32" maxlength="5000" /></FormField>
        <p class="text-sm text-quiet">Their name goes above it, and your company name below. Nobody gets it twice.</p>
        <p v-if="form.problem.value" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
        <UButton type="submit" :loading="form.busy.value">Send</UButton>
      </form>
    </ModalDialog>
  </section>
</template>
