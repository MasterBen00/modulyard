<script setup lang="ts">
import { ref } from 'vue'
import { post } from '../../core/api'
import { formatDate, formatMoney } from '../../core/format'
import type { Rec, RecordType } from '../../core/records/types'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'
import ShortList from './ShortList.vue'
import { EVERY, STATES, amountOf, type Short } from './kit'
import { copy, useSide } from './side'

/** What somebody gave, their regular gifts, and their own page. */
const props = defineProps<{ type: RecordType; record: Rec }>()
interface View { gifts: Short[]; promises: { id: string; amount: string; every: string; state: string; nextOn: string | null; payBy: string }[]; years: number[]; address: string; canTake: boolean }
const { data: g, refresh } = useSide<View>('charity.giver', props.record.id, `/api/charity/givers/${props.record.id}`)
const adding = ref(false)
const v = ref({ amount: '', every: 'MONTH', startsOn: '', untilOn: '' })
const form = useForm()
async function add() {
  const x = v.value
  if (!(await form.submit(() => post('/api/charity/promises', { contactId: props.record.values.contactId, amount: amountOf(x.amount), every: x.every, startsOn: x.startsOn || null, untilOn: x.untilOn || null, tax: false })))) return
  adding.value = false
  toast('Saved')
  await refresh()
}
</script>

<template>
  <section v-if="g" class="panel space-y-4 p-4 text-sm" aria-label="Gifts"><h2 class="font-semibold">Gifts</h2><p v-if="!g.gifts.length" class="text-quiet">Nothing yet.</p><ShortList v-else type="charity.gift" :rows="g.gifts" />
    <div v-if="g.promises.length" class="border-t border-line pt-3"><h3 class="font-medium">Regular gifts</h3><ul class="mt-1 space-y-1.5"><li v-for="p in g.promises" :key="p.id"><RouterLink :to="`/r/charity.promise/${p.id}`" class="link">{{ formatMoney(p.amount) }} {{ EVERY[p.every] }}</RouterLink><span class="block text-quiet">{{ p.state === 'ACTIVE' && p.nextOn ? `Next on ${formatDate(p.nextOn)}` : STATES[p.state] }}, {{ p.payBy === 'CARD' ? 'from a card' : 'by their bank' }}</span></li></ul></div>
    <div v-if="g.canTake" class="flex flex-wrap gap-2"><UButton size="sm" icon="i-lucide-hand-coins" :to="`/charity/take?contact=${record.values.contactId}`">Write down a gift</UButton><UButton size="sm" color="neutral" variant="outline" icon="i-lucide-repeat" @click="form.problem.value = ''; adding = true">Regular gift</UButton></div>
    <div class="border-t border-line pt-3"><h3 class="font-medium">Their page</h3><p class="mt-1 flex flex-wrap gap-x-4 gap-y-1"><a :href="g.address" target="_blank" rel="noopener" class="link">Open</a><button type="button" class="link" @click="copy(g.address)">Copy the address</button><a v-for="y in g.years.slice(0, 4)" :key="y" :href="`${g.address}?year=${y}`" target="_blank" rel="noopener" class="link">Statement {{ y }}</a></p></div></section>
  <ModalDialog v-if="adding" title="A regular gift by bank" @close="adding = false"><form class="space-y-4 text-sm" novalidate @submit.prevent="add"><p>They pay with a standing order at their bank. On each day it is due, a gift waits here until you see the money. To use a card, they start it on your page.</p><div class="grid grid-cols-1 gap-4 sm:grid-cols-2"><TextField v-model="v.amount" label="Amount" inputmode="decimal" required :error="form.fields.value.amount" /><FormField v-slot="x" label="How often" :error="form.fields.value.every"><select :id="x.id" v-model="v.every" class="input"><option value="MONTH">Each month</option><option value="QUARTER">Every three months</option><option value="YEAR">Each year</option></select></FormField><TextField v-model="v.startsOn" type="date" label="First time" help="Today, when it is empty." :error="form.fields.value.startsOn" /><TextField v-model="v.untilOn" type="date" label="Until" :error="form.fields.value.untilOn" /></div><p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-bad">{{ form.problem.value }}</p><div class="flex justify-end"><UButton type="submit" :loading="form.busy.value">Save</UButton></div></form></ModalDialog>
</template>
