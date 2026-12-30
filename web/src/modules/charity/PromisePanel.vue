<script setup lang="ts">
import { useQueryClient } from '@tanstack/vue-query'
import { ref } from 'vue'
import { post } from '../../core/api'
import type { Rec, RecordType } from '../../core/records/types'
import { can } from '../../core/session'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'
import { amountOf } from './kit'

/** Another amount from the next time on. */
const props = defineProps<{ type: RecordType; record: Rec }>()
const client = useQueryClient()
const amount = ref(String(Number(props.record.values.amount)))
const form = useForm()
async function save() {
  if (!(await form.submit(() => post(`/api/charity/promises/${props.record.id}/amount`, { amount: amountOf(amount.value) })))) return
  toast('Saved')
  await Promise.all(['record', 'list', 'side', 'charity'].map((k) => client.invalidateQueries({ queryKey: [k] })))
}
</script>

<template>
  <section class="panel space-y-3 p-4 text-sm" aria-label="This regular gift"><h2 class="font-semibold">This regular gift</h2><p v-if="record.values.trouble" class="rounded-md bg-warning/10 p-2.5">{{ record.values.trouble }}</p><p>{{ record.values.payBy === 'CARD' ? 'On the day it is due, we ask for it from the saved card. When the card is refused three times, it pauses and the giver gets a mail.' : 'On the day it is due, a gift waits for you. Say that it came when you see the money.' }}</p>
    <form v-if="can('charity.promise.edit') && ['ACTIVE', 'PAUSED'].includes(record.values.state as string)" class="space-y-3 border-t border-line pt-3" novalidate @submit.prevent="save"><TextField v-model="amount" label="Amount from the next time on" inputmode="decimal" :error="form.fields.value.amount" /><p v-if="form.problem.value && !form.fields.value.amount" role="alert" class="text-bad">{{ form.problem.value }}</p><UButton type="submit" size="sm" color="neutral" variant="outline" :loading="form.busy.value">Change it</UButton></form></section>
</template>
