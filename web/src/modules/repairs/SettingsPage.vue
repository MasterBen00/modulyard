<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref, watch } from 'vue'
import { get, post, put } from '../../core/api'
import { me } from '../../core/session'
import FormField from '../../core/ui/FormField.vue'
import PageHeader from '../../core/ui/PageHeader.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { attempt, toast } from '../../core/ui/toast'
import { many } from './kit'

interface Values { pageOpen: boolean; note: string | null; trackOpen: boolean; terms: string | null; warrantyDays: number; checkFee: string | null; checkTaxId: string | null; quoteDays: number; remindDays: number; tellSteps: boolean; remindMail: boolean; serviceMail: boolean; payFirst: boolean; warehouseId: string | null; distanceUnit: string; texts: boolean }
interface Named { id: string; name: string }
const client = useQueryClient()
const { data, error } = useQuery({ queryKey: ['repairs', 'settings'], queryFn: () => get<{ values: Values; warehouses: Named[]; taxes: Named[] }>('/api/repairs/settings'), refetchOnWindowFocus: false })
const form = useForm()
const v = ref({ pageOpen: false, note: '', trackOpen: true, terms: '', warrantyDays: '90', checkFee: '', checkTaxId: '', quoteDays: '14', remindDays: '7', tellSteps: true, remindMail: false, serviceMail: false, payFirst: false, warehouseId: '', distanceUnit: 'KM', texts: false })
const address = computed(() => `${location.origin}/repair/${me.value?.companyId}`)
watch(data, (d) => { if (d) { const x = d.values; v.value = { ...x, note: x.note ?? '', terms: x.terms ?? '', warrantyDays: String(x.warrantyDays), checkFee: x.checkFee === null ? '' : String(Number(x.checkFee)), checkTaxId: x.checkTaxId ?? '', quoteDays: String(x.quoteDays), remindDays: String(x.remindDays), warehouseId: x.warehouseId ?? '' } } }, { immediate: true })
const whole = (s: string) => (/^\d{1,6}$/.test(s.trim()) ? Number(s) : -1)
const fee = (s: string) => { const t = s.trim().replace(',', '.'); return !t ? null : /^\d{1,9}(\.\d{1,4})?$/.test(t) ? t : '-1' }
async function save() {
  const x = v.value
  if (!(await form.submit(() => put('/api/repairs/settings', { ...x, note: x.note.trim() || null, terms: x.terms.trim() || null, warrantyDays: whole(x.warrantyDays), checkFee: fee(x.checkFee), checkTaxId: x.checkTaxId || null, quoteDays: whole(x.quoteDays), remindDays: whole(x.remindDays), warehouseId: x.warehouseId || null })))) return
  toast('Saved')
  await client.invalidateQueries({ queryKey: ['repairs'] })
}
const start = () => attempt(async () => { const n = (await post<{ count: number }>('/api/repairs/starter')).count; toast(n ? many(n, 'new entry', 'new entries') : 'You have all of them already'); await Promise.all(['list', 'repairs'].map((k) => client.invalidateQueries({ queryKey: [k] }))) })
</script>

<template>
  <PageHeader title="Repair shop settings" />
  <p v-if="error" role="alert" class="text-bad">{{ error.message }}</p>
  <div v-else-if="data" class="max-w-2xl space-y-6 text-sm">
    <section class="panel flex flex-wrap items-center justify-between gap-3 p-5" aria-label="Begin with the usual things"><p class="min-w-0 flex-1 basis-64"><span class="font-medium">Begin with the usual things</span><span class="block text-quiet">Phones, computers, bicycles, cars and household appliances, with what is checked and a list of usual repairs. You write the prices. What you have already stays as it is.</span></p><UButton color="neutral" variant="outline" @click="start">Add them</UButton></section>
    <form class="panel space-y-5 p-5 sm:p-6" novalidate @submit.prevent="save">
      <fieldset class="space-y-4"><legend class="mb-3 text-base font-semibold">Page for customers</legend>
        <label class="flex items-start gap-2"><input v-model="v.pageOpen" type="checkbox" class="mt-0.5"><span><span class="font-medium">Show the price list, and let people ask for a repair</span><span class="block text-quiet">Only kinds and prices with "Shown on the page" are there.</span></span></label>
        <label class="flex items-start gap-2"><input v-model="v.trackOpen" type="checkbox" class="mt-0.5"><span><span class="font-medium">People find their repair with its number</span><span class="block text-quiet">They also need the email address or phone we have for them.</span></span></label>
        <p v-if="v.pageOpen || v.trackOpen">The address: <a :href="address" target="_blank" rel="noopener" class="link break-all">{{ address }}</a></p>
        <FormField v-if="v.pageOpen" v-slot="x" label="Words at the top of the page" :error="form.fields.value.note"><textarea :id="x.id" v-model="v.note" class="input min-h-20" maxlength="5000" /></FormField>
        <FormField v-slot="x" label="Terms" help="Customers read them before they sign, ask or say yes." :error="form.fields.value.terms"><textarea :id="x.id" v-model="v.terms" class="input min-h-28" maxlength="10000" /></FormField>
      </fieldset>
      <fieldset class="space-y-4 border-t border-line pt-5"><legend class="sr-only">Prices and warranty</legend><h2 class="text-base font-semibold">Prices and warranty</h2>
        <div class="grid grid-cols-1 gap-4 sm:grid-cols-2"><TextField v-model="v.checkFee" label="Fee when the customer says no" inputmode="decimal" help="For looking at it, with tax. Empty for none." :error="form.fields.value.checkFee" /><FormField v-slot="x" label="Tax on this fee"><select :id="x.id" v-model="v.checkTaxId" class="input"><option value="">None</option><option v-for="t in data.taxes" :key="t.id" :value="t.id">{{ t.name }}</option></select></FormField><TextField v-model="v.quoteDays" label="A price is good for, days" inputmode="numeric" :error="form.fields.value.quoteDays" /><TextField v-model="v.warrantyDays" label="Warranty on our work, days" inputmode="numeric" help="A kind or a line of the price list can have its own." :error="form.fields.value.warrantyDays" /></div>
        <label class="flex items-start gap-2"><input v-model="v.payFirst" type="checkbox" class="mt-0.5"><span><span class="font-medium">Nothing is given back before it is paid</span><span class="block text-quiet">The counter can still say that somebody pays later.</span></span></label>
      </fieldset>
      <fieldset class="space-y-4 border-t border-line pt-5"><legend class="sr-only">Emails</legend><h2 class="text-base font-semibold">Emails to customers</h2><p class="text-quiet">The price, your messages, and that a repair is ready always go out.</p>
        <label class="flex items-start gap-2"><input v-model="v.tellSteps" type="checkbox" class="mt-0.5"><span class="font-medium">Also when it came in and when it was given back</span></label>
        <label class="flex items-start gap-2"><input v-model="v.remindMail" type="checkbox" class="mt-0.5"><span><span class="font-medium">Remind them to collect it or to answer</span><span class="block text-quiet">By itself every morning, at most five times.</span></span></label>
        <TextField v-if="v.remindMail" v-model="v.remindDays" class="sm:max-w-60" label="Days between two reminders" inputmode="numeric" :error="form.fields.value.remindDays" />
        <label class="flex items-start gap-2"><input v-model="v.serviceMail" type="checkbox" class="mt-0.5"><span><span class="font-medium">Remind them of the next service</span><span class="block text-quiet">Two weeks before the day, once.</span></span></label>
        <label class="flex items-start gap-2"><input v-model="v.texts" type="checkbox" class="mt-0.5"><span><span class="font-medium">Text messages too</span><span class="block text-quiet">For the price, and when it can be collected. Needs a text message service under Settings, Connections. The provider charges for each one.</span></span></label>
      </fieldset>
      <fieldset class="space-y-4 border-t border-line pt-5"><legend class="sr-only">Workshop</legend><h2 class="text-base font-semibold">Workshop</h2><div class="grid grid-cols-1 gap-4 sm:grid-cols-2"><FormField v-if="data.warehouses.length" v-slot="x" label="Parts come from"><select :id="x.id" v-model="v.warehouseId" class="input"><option value="">The usual warehouse</option><option v-for="w in data.warehouses" :key="w.id" :value="w.id">{{ w.name }}</option></select></FormField><FormField v-slot="x" label="Distance"><select :id="x.id" v-model="v.distanceUnit" class="input"><option value="KM">Kilometres</option><option value="MI">Miles</option></select></FormField></div></fieldset>
      <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-bad">{{ form.problem.value }}</p>
      <UButton type="submit" :loading="form.busy.value">Save</UButton>
    </form>
  </div>
  <USkeleton v-else class="h-96 max-w-2xl rounded-xl" aria-label="Loading" />
</template>
