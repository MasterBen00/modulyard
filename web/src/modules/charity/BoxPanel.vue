<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { ref, watch } from 'vue'
import { get, post } from '../../core/api'
import { today } from '../../core/format'
import type { Rec, RecordType } from '../../core/records/types'
import { can } from '../../core/session'
import FormField from '../../core/ui/FormField.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'
import ShortList from './ShortList.vue'
import { amountOf, type Desk, type Short } from './kit'
import { useSide } from './side'

/** Two people count what is in the box. */
const props = defineProps<{ type: RecordType; record: Rec }>()
const path = `/api/charity/boxes/${props.record.id}`
const { data: counted, refresh } = useSide<Short[]>('charity.box', props.record.id, path)
const take = can('charity.gifts.take')
const { data: d } = useQuery({ queryKey: ['charity', 'desk'], enabled: take, queryFn: () => get<Desk>('/api/charity/desk') })
const v = ref({ amount: '', by: '', with: '', account: '', date: today() })
watch(d, (x) => { if (x && !v.value.account) v.value.account = x.accounts[0]?.id ?? '' }, { immediate: true })
const form = useForm()
let request = crypto.randomUUID()
async function count() {
  const x = v.value
  if (!(await form.submit(() => post(`${path}/count`, { amount: amountOf(x.amount), accountId: x.account || null, by: x.by.trim() || null, with: x.with.trim() || null, date: x.date || null, requestId: request })))) return
  request = crypto.randomUUID()
  v.value = { ...x, amount: '' }
  toast('Counted')
  await refresh()
}
</script>

<template>
  <form v-if="take" class="panel space-y-3 p-4 text-sm" novalidate aria-label="Count it" @submit.prevent="count"><h2 class="font-semibold">Count it</h2><TextField v-model="v.amount" label="Amount in it" inputmode="decimal" required :error="form.fields.value.amount" /><div class="grid grid-cols-2 gap-3"><TextField v-model="v.by" label="Counted by" required maxlength="100" :error="form.fields.value.by" /><TextField v-model="v.with" label="And by" required maxlength="100" :error="form.fields.value.with" /></div><FormField v-slot="x" label="Into" :error="form.fields.value.accountId"><select :id="x.id" v-model="v.account" class="input"><option v-for="a in d?.accounts" :key="a.id" :value="a.id">{{ a.name }}</option></select></FormField><TextField v-model="v.date" type="date" label="Day" :error="form.fields.value.date" /><p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-bad">{{ form.problem.value }}</p><UButton type="submit" size="sm" :loading="form.busy.value">Save</UButton></form>
  <section v-if="counted?.length" class="panel p-4 text-sm" aria-label="Counted before"><h2 class="font-semibold">Counted before</h2><ShortList type="charity.gift" :rows="counted" /></section>
</template>
