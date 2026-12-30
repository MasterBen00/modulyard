<script setup lang="ts">
import { ref, watch } from 'vue'
import { post } from '../../core/api'
import { formatMoney, today } from '../../core/format'
import type { Rec, RecordType } from '../../core/records/types'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'
import { METHODS, type Named } from './kit'
import { copy, useSide } from './side'

/** The gift came, or it goes back. */
const props = defineProps<{ type: RecordType; record: Rec }>()
const path = `/api/charity/gifts/${props.record.id}`
interface View { canReceive: boolean; canGiveBack: boolean; card: boolean; accounts: Named[]; address: string; email: string | null }
const { data: g, refresh } = useSide<View>('charity.gift', props.record.id, path)
const doing = ref<'receive' | 'back' | null>(null)
const v = ref({ account: '', method: 'BANK', reference: '', date: today(), why: '' })
watch(g, (x) => { if (x && !v.value.account) v.value.account = x.accounts[0]?.id ?? '' }, { immediate: true })
const form = useForm()
const start = (what: 'receive' | 'back') => { form.problem.value = ''; form.fields.value = {}; doing.value = what }
async function go() {
  const x = v.value, back = doing.value === 'back'
  if (!(await form.submit(() => (back ? post(`${path}/back`, { accountId: x.account || null, why: x.why.trim() || null }) : post(`${path}/receive`, { accountId: x.account || null, method: x.method, reference: x.reference.trim() || null, date: x.date || null }))))) return
  doing.value = null
  toast(back ? 'Given back' : 'Received')
  await refresh()
}
</script>

<template>
  <section v-if="g" class="panel space-y-3 p-4 text-sm" aria-label="This gift"><h2 class="font-semibold">{{ record.values.state === 'EXPECTED' ? 'We expect this gift' : 'This gift' }}</h2><p v-if="g.card" class="rounded-md bg-warning/10 p-2.5">We are asking for it from the saved card. This takes a moment.</p><p v-if="!g.email" class="text-quiet">There is no email, so nobody got a receipt. Print it from its page.</p>
    <div v-if="g.canReceive || g.canGiveBack" class="flex flex-wrap gap-2"><UButton v-if="g.canReceive" size="sm" icon="i-lucide-check" @click="start('receive')">It came</UButton><UButton v-if="g.canGiveBack" size="sm" color="neutral" variant="outline" icon="i-lucide-undo-2" @click="start('back')">Give it back</UButton></div>
    <p class="flex flex-wrap gap-x-4 gap-y-1"><a :href="g.address" target="_blank" rel="noopener" class="link">{{ record.values.state === 'RECEIVED' ? 'Open the receipt' : 'Open its page' }}</a><button type="button" class="link" @click="copy(g.address)">Copy the address</button></p></section>
  <ModalDialog v-if="doing && g" :title="doing === 'back' ? 'Give this gift back' : 'The gift came'" @close="doing = null"><form class="space-y-4 text-sm" novalidate @submit.prevent="go"><p class="text-base font-medium">{{ formatMoney(record.values.amount as string) }} from {{ record.values.name }}</p>
    <template v-if="record.values.kind === 'MONEY'"><p v-if="doing === 'back' && record.values.method === 'CARD'">What was paid by card on our page goes back to that card by itself. Anything else you give back from this account.</p><FormField v-slot="x" :label="doing === 'back' ? 'From' : 'Into'" :error="form.fields.value.accountId"><select :id="x.id" v-model="v.account" class="input"><option v-for="a in g.accounts" :key="a.id" :value="a.id">{{ a.name }}</option></select></FormField></template>
    <template v-if="doing === 'receive'"><div v-if="record.values.kind === 'MONEY'" class="grid grid-cols-1 gap-4 sm:grid-cols-2"><FormField v-slot="x" label="How" :error="form.fields.value.method"><select :id="x.id" v-model="v.method" class="input"><option v-for="(name, key) in METHODS" :key="key" :value="key">{{ name }}</option></select></FormField><TextField v-model="v.reference" label="Reference" maxlength="100" :error="form.fields.value.reference" /></div><TextField v-model="v.date" type="date" label="Day" :error="form.fields.value.date" /></template>
    <TextField v-else v-model="v.why" label="Why" required maxlength="300" :error="form.fields.value.why" />
    <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-bad">{{ form.problem.value }}</p><div class="flex justify-end"><UButton type="submit" :loading="form.busy.value">{{ doing === 'back' ? 'Give it back' : 'Save' }}</UButton></div></form></ModalDialog>
</template>
