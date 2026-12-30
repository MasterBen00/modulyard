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

interface Values { pageOpen: boolean; note: string | null; terms: string | null; warrantyDays: number; aheadDays: number; roundMinutes: number; warehouseId: string | null; tellPlanned: boolean; tellDayBefore: boolean; tellWay: boolean; texts: boolean; signature: boolean; billDone: boolean }
const client = useQueryClient()
const { data, error } = useQuery({ queryKey: ['fieldservice', 'settings'], queryFn: () => get<{ values: Values; warehouses: { id: string; name: string }[] }>('/api/fieldservice/settings'), refetchOnWindowFocus: false })
const form = useForm()
const v = ref({ pageOpen: false, note: '', terms: '', warrantyDays: '90', aheadDays: '14', roundMinutes: '15', warehouseId: '', tellPlanned: true, tellDayBefore: true, tellWay: true, texts: false, signature: false, billDone: false })
const address = computed(() => `${location.origin}/service/${me.value?.companyId}`)
watch(data, (d) => { if (d) { const x = d.values; v.value = { ...x, note: x.note ?? '', terms: x.terms ?? '', warrantyDays: String(x.warrantyDays), aheadDays: String(x.aheadDays), roundMinutes: String(x.roundMinutes), warehouseId: x.warehouseId ?? '' } } }, { immediate: true })
const whole = (s: string) => (/^\d{1,6}$/.test(s.trim()) ? Number(s) : -1)
async function save() {
  const x = v.value
  if (!(await form.submit(() => put('/api/fieldservice/settings', { ...x, note: x.note.trim() || null, terms: x.terms.trim() || null, warrantyDays: whole(x.warrantyDays), aheadDays: whole(x.aheadDays), roundMinutes: whole(x.roundMinutes), warehouseId: x.warehouseId || null })))) return
  toast('Saved')
  await client.invalidateQueries({ queryKey: ['fieldservice'] })
}
const start = () => attempt(async () => { const n = (await post<{ count: number }>('/api/fieldservice/starter')).count; toast(n ? many(n, 'new kind of visit', 'new kinds of visits') : 'You have all of them already'); await Promise.all(['list', 'fieldservice'].map((k) => client.invalidateQueries({ queryKey: [k] }))) })
</script>

<template>
  <PageHeader title="Field service settings" />
  <p v-if="error" role="alert" class="text-bad">{{ error.message }}</p>
  <div v-else-if="data" class="max-w-2xl space-y-6 text-sm">
    <section class="panel flex flex-wrap items-center justify-between gap-3 p-5" aria-label="Begin with the usual kinds"><p class="min-w-0 flex-1 basis-64"><span class="font-medium">Begin with the usual kinds of visits</span><span class="block text-quiet">Repairs, heating, air conditioning, installation, electricity, plumbing and cleaning, each with a checklist. You write the prices. What you have already stays as it is.</span></p><UButton color="neutral" variant="outline" @click="start">Add them</UButton></section>
    <form class="panel space-y-5 p-5 sm:p-6" novalidate @submit.prevent="save">
      <fieldset class="space-y-4"><legend class="mb-3 text-base font-semibold">Page for customers</legend>
        <label class="flex items-start gap-2"><input v-model="v.pageOpen" type="checkbox" class="mt-0.5"><span><span class="font-medium">People can ask for a visit online</span><span class="block text-quiet">They see the kinds of visits that are open for it, with their prices.</span></span></label>
        <p v-if="v.pageOpen">The address: <a :href="address" target="_blank" rel="noopener" class="link break-all">{{ address }}</a></p>
        <FormField v-if="v.pageOpen" v-slot="x" label="Words at the top of the page" :error="form.fields.value.note"><textarea :id="x.id" v-model="v.note" class="input min-h-20" maxlength="5000" /></FormField>
        <FormField v-slot="x" label="Terms" help="Customers read them before they ask or say yes." :error="form.fields.value.terms"><textarea :id="x.id" v-model="v.terms" class="input min-h-28" maxlength="10000" /></FormField>
      </fieldset>
      <fieldset class="space-y-4 border-t border-line pt-5"><legend class="sr-only">Work</legend><h2 class="text-base font-semibold">Work</h2>
        <div class="grid grid-cols-1 gap-4 sm:grid-cols-2"><TextField v-model="v.roundMinutes" label="Work by the hour is counted in steps of, minutes" inputmode="numeric" help="With 15, 50 minutes count as an hour." :error="form.fields.value.roundMinutes" /><TextField v-model="v.warrantyDays" label="Warranty on our work, days" inputmode="numeric" :error="form.fields.value.warrantyDays" /><TextField v-model="v.aheadDays" label="Visits of a plan are made so many days before" inputmode="numeric" :error="form.fields.value.aheadDays" /><FormField v-if="data.warehouses.length" v-slot="x" label="Parts come from" help="A technician can have a van of their own."><select :id="x.id" v-model="v.warehouseId" class="input"><option value="">The usual warehouse</option><option v-for="w in data.warehouses" :key="w.id" :value="w.id">{{ w.name }}</option></select></FormField></div>
        <label class="flex items-start gap-2"><input v-model="v.signature" type="checkbox" class="mt-0.5"><span class="font-medium">The customer has to sign before a visit is finished</span></label>
        <label class="flex items-start gap-2"><input v-model="v.billDone" type="checkbox" class="mt-0.5"><span><span class="font-medium">Make the invoice as soon as a visit is done</span><span class="block text-quiet">It is a draft. You look at it before it goes out.</span></span></label>
      </fieldset>
      <fieldset class="space-y-4 border-t border-line pt-5"><legend class="sr-only">Emails</legend><h2 class="text-base font-semibold">What customers hear</h2><p class="text-quiet">The price, your messages and the report always go out by email.</p>
        <label class="flex items-start gap-2"><input v-model="v.tellPlanned" type="checkbox" class="mt-0.5"><span class="font-medium">When a visit is planned or moved</span></label>
        <label class="flex items-start gap-2"><input v-model="v.tellDayBefore" type="checkbox" class="mt-0.5"><span class="font-medium">The day before</span></label>
        <label class="flex items-start gap-2"><input v-model="v.tellWay" type="checkbox" class="mt-0.5"><span class="font-medium">When the technician is on the way</span></label>
        <label class="flex items-start gap-2"><input v-model="v.texts" type="checkbox" class="mt-0.5"><span><span class="font-medium">Text messages too</span><span class="block text-quiet">For the price, the day before, and on the way. Needs a text message service under Settings, Connections. The provider charges for each one.</span></span></label>
      </fieldset>
      <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-bad">{{ form.problem.value }}</p>
      <UButton type="submit" :loading="form.busy.value">Save</UButton>
    </form>
  </div>
  <USkeleton v-else class="h-96 max-w-2xl rounded-xl" aria-label="Loading" />
</template>
