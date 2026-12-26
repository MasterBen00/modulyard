<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get, post } from '../../core/api'
import { formatMoney, formatNumber } from '../../core/format'
import type { Rec, RecordType } from '../../core/records/types'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'

/** Ordered, received and billed next to each other. */
const props = defineProps<{ type: RecordType; record: Rec }>()
interface Line { description: string; order: string; orderId: string; ordered: string; received: string; before: string; billed: string; orderPrice: string; price: string; problem: string | null }
interface View { lines: Line[]; held: string | null; acceptedBy: string | null; note: string | null; canAccept: boolean }
const base = computed(() => `/api/purchasing/match/${props.record.id}`)
const client = useQueryClient()
const { data } = useQuery({ queryKey: computed(() => ['match', props.record.id, props.record.version]), queryFn: () => get<View>(base.value) })
const form = useForm()
const note = ref('')
async function accept() {
  if (!(await form.submit(() => post(`${base.value}/accept`, { note: note.value })))) return
  toast('Accepted. The bill can be posted now.')
  await Promise.all([client.invalidateQueries({ queryKey: ['match'] }), client.invalidateQueries({ queryKey: ['side'] })])
}
</script>

<template>
  <section v-if="data?.lines.length" class="panel p-4 text-sm" aria-label="Compared with the order">
    <h2 class="mb-1 font-semibold">Compared with the order</h2>
    <p class="mb-3" :class="data.held ? 'text-bad' : 'text-quiet'">{{ data.held ? 'This bill is held.' : data.acceptedBy ? `${data.acceptedBy} accepted the difference: ${data.note}` : 'Everything fits.' }}</p>
    <ul class="space-y-3">
      <li v-for="(l, i) in data.lines" :key="i">
        <p class="font-medium break-words">{{ l.description }} <RouterLink :to="`/r/purchasing.order/${l.orderId}`" class="link font-normal">{{ l.order }}</RouterLink></p>
        <dl class="mt-1 grid grid-cols-3 gap-2 tabular-nums"><div><dt class="text-quiet">Ordered</dt><dd>{{ formatNumber(l.ordered) }} at {{ formatMoney(l.orderPrice) }}</dd></div><div><dt class="text-quiet">Received</dt><dd>{{ formatNumber(l.received) }}</dd></div><div><dt class="text-quiet">Billed</dt><dd>{{ formatNumber(l.billed) }} at {{ formatMoney(l.price) }}<span v-if="Number(l.before)" class="block text-quiet">and {{ formatNumber(l.before) }} before</span></dd></div></dl>
        <p v-if="l.problem" class="mt-1" :class="data.held && 'text-bad'">{{ l.problem }}</p>
      </li>
    </ul>
    <form v-if="data.held && data.canAccept" class="mt-4 space-y-2 border-t border-line pt-4" @submit.prevent="accept">
      <textarea v-model="note" class="input min-h-16" aria-label="Why is this right?" placeholder="Why is it right to pay this?" />
      <p v-if="form.problem.value" role="alert" class="text-bad">{{ form.fields.value.note ?? form.problem.value }}</p>
      <UButton type="submit" color="neutral" variant="outline" :disabled="form.busy.value">Accept the difference</UButton>
    </form>
  </section>
</template>
