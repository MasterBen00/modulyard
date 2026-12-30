<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { useRouter } from 'vue-router'
import { get, post } from '../../core/api'
import { formatMoney, today } from '../../core/format'
import { can } from '../../core/session'
import PageHeader from '../../core/ui/PageHeader.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { many } from './kit'

/** What is done once a year or once a quarter: statements to all givers, and tax back from the tax office. */
const client = useQueryClient()
const router = useRouter()
const now = Number(today().slice(0, 4))
const year = ref(String(Number(today().slice(5, 7)) > 6 ? now : now - 1))
const mail = useForm()
const told = ref<number | null>(null)
const sure = ref(false)
async function send() {
  told.value = null
  if (await mail.submit(async () => { told.value = (await post<{ count: number }>('/api/charity/statements', { year: Number(year.value) })).count })) sure.value = false
}
const span = ref({ from: `${now}-01-01`, to: today() })
const right = computed(() => /^\d{4}-\d\d-\d\d$/.test(span.value.from) && /^\d{4}-\d\d-\d\d$/.test(span.value.to))
const { data: open, error } = useQuery({ queryKey: computed(() => ['charity', 'claim', span.value.from, span.value.to]), enabled: right, retry: false, queryFn: () => get<{ gifts: number; base: string; percent: string; amount: string }>(`/api/charity/claims/open?from=${span.value.from}&to=${span.value.to}`) })
const tax = useForm()
async function claim() {
  let id = ''
  if (!(await tax.submit(async () => { id = (await post<{ id: string }>('/api/charity/claims', span.value)).id }))) return
  await client.invalidateQueries({ queryKey: ['charity'] })
  await router.push(`/r/charity.claim/${id}`)
}
</script>

<template>
  <PageHeader title="Statements and tax" />
  <div class="grid grid-cols-1 items-start gap-5 text-sm lg:grid-cols-2">
    <form class="panel space-y-4 p-5" novalidate @submit.prevent="sure ? send() : (sure = true)"><h2 class="text-base font-semibold">Statements for givers</h2><p>Everybody with an address who gave in this year gets one mail, with a link to a statement of all their gifts to print.</p>
      <TextField v-model="year" label="Year" inputmode="numeric" maxlength="4" :error="mail.fields.value.year" @update:model-value="sure = false" />
      <p v-if="told !== null" role="status" class="rounded-md bg-success/10 p-3">Sent to {{ many(told, 'giver') }}.</p><p v-if="mail.problem.value && !Object.keys(mail.fields.value).length" role="alert" class="text-bad">{{ mail.problem.value }}</p>
      <p v-if="sure">Send the statements of {{ year }} now?</p><p class="flex gap-2"><UButton type="submit" :loading="mail.busy.value">{{ sure ? 'Yes, send them' : 'Send the statements' }}</UButton><UButton v-if="sure" color="neutral" variant="outline" @click="sure = false">No</UButton></p></form>
    <form class="panel space-y-4 p-5" novalidate @submit.prevent="claim"><h2 class="text-base font-semibold">Tax back on gifts</h2><p>In some countries the tax office adds something to gifts of people who signed a declaration. A claim holds each gift once.</p>
      <div class="grid grid-cols-1 gap-4 sm:grid-cols-2"><TextField v-model="span.from" type="date" label="From" /><TextField v-model="span.to" type="date" label="To" :error="tax.fields.value.to" /></div>
      <p v-if="error" class="rounded-md bg-warning/10 p-3">{{ error.message }} <RouterLink v-if="can('charity.settings.manage')" to="/charity/settings" class="link">Settings</RouterLink></p>
      <p v-else-if="open && !open.gifts" class="text-quiet">No gifts with a declaration that were not claimed yet.</p>
      <template v-else-if="open"><dl class="space-y-1"><div class="flex justify-between"><dt>{{ many(open.gifts, 'gift') }}</dt><dd class="tabular-nums">{{ formatMoney(open.base) }}</dd></div><div class="flex justify-between font-semibold"><dt>{{ Number(open.percent) }}% from the tax office</dt><dd class="tabular-nums">{{ formatMoney(open.amount) }}</dd></div></dl>
        <p v-if="tax.problem.value && !Object.keys(tax.fields.value).length" role="alert" class="text-bad">{{ tax.problem.value }}</p><UButton type="submit" :loading="tax.busy.value">Make the claim</UButton></template>
      <p v-if="can('charity.claim.view')"><RouterLink to="/r/charity.claim" class="link">Claims so far</RouterLink></p></form>
  </div>
</template>
