<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { ref, watch } from 'vue'
import { get, post, put } from '../../core/api'
import FormField from '../../core/ui/FormField.vue'
import PageHeader from '../../core/ui/PageHeader.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { attempt, toast } from '../../core/ui/toast'
import { numberOf, type Named } from './kit'

interface Values { areaUnit: string; weightUnit: string; warehouse: string | null; hourCost: string; pageOpen: boolean; note: string | null; showField: boolean; readyDays: number; dueDays: number }
const client = useQueryClient()
const { data, error } = useQuery({ queryKey: ['farm', 'settings'], queryFn: () => get<{ values: Values; warehouses: Named[]; started: boolean }>('/api/farm/settings'), refetchOnWindowFocus: false })
const form = useForm()
const v = ref({ areaUnit: '', weightUnit: '', warehouse: '', hourCost: '', pageOpen: false, note: '', showField: true, readyDays: '', dueDays: '' })
watch(data, (d) => { if (d) v.value = { ...d.values, warehouse: d.values.warehouse ?? '', hourCost: String(Number(d.values.hourCost)), note: d.values.note ?? '', readyDays: String(d.values.readyDays), dueDays: String(d.values.dueDays) } }, { immediate: true })
const whole = (s: string) => { const n = numberOf(s) ?? -1; return Number.isInteger(n) ? n : -1 }
async function save() {
  const x = v.value
  if (!(await form.submit(() => put('/api/farm/settings', { ...x, warehouse: x.warehouse || null, hourCost: numberOf(x.hourCost) ?? 0, note: x.note.trim() || null, readyDays: whole(x.readyDays), dueDays: whole(x.dueDays) })))) return
  toast('Saved')
  await client.invalidateQueries({ queryKey: ['farm'] })
}
const start = () => attempt(async () => { const { count } = await post<{ count: number }>('/api/farm/start'); toast(count ? 'Fields and labels are ready. Change them to yours' : 'You have them already'); await client.invalidateQueries({ queryKey: ['farm'] }) })
</script>

<template>
  <PageHeader title="Farm settings"><UButton v-if="data && !data.started" color="neutral" variant="outline" @click="start">Add examples to begin with</UButton></PageHeader>
  <p v-if="error" role="alert" class="text-bad">{{ error.message }}</p>
  <form v-else-if="data" class="panel max-w-2xl space-y-5 p-5 text-sm sm:p-6" novalidate @submit.prevent="save">
    <fieldset class="space-y-4"><legend class="mb-3 text-base font-semibold">Units and store</legend><div class="grid grid-cols-1 gap-4 sm:grid-cols-2"><FormField v-slot="x" label="Areas are in" help="Choose it before you add fields." :error="form.fields.value.areaUnit"><select :id="x.id" v-model="v.areaUnit" class="input"><option value="HA">Hectares (ha)</option><option value="ACRE">Acres</option><option value="SQM">Square metres (m²)</option></select></FormField><FormField v-slot="x" label="Animals are weighed in" :error="form.fields.value.weightUnit"><select :id="x.id" v-model="v.weightUnit" class="input"><option value="KG">Kilograms (kg)</option><option value="LB">Pounds (lb)</option></select></FormField></div>
      <FormField v-slot="x" label="Store of the farm" help="Goods leave it, and harvests come into it." :error="form.fields.value.warehouse"><select :id="x.id" v-model="v.warehouse" class="input"><option value="">The first one</option><option v-for="w in data.warehouses" :key="w.id" :value="w.id">{{ w.name }}</option></select></FormField>
      <TextField v-model="v.hourCost" label="Cost of one hour of work" inputmode="decimal" help="Is added to the cost of a planting or a group for your own count. Wages are booked as before." :error="form.fields.value.hourCost" /></fieldset>
    <fieldset class="space-y-4 border-t border-line pt-5"><legend class="sr-only">Reminders</legend><h2 class="text-base font-semibold">Reminders</h2><div class="grid grid-cols-1 gap-4 sm:grid-cols-2"><TextField v-model="v.readyDays" label="Days before a harvest" inputmode="numeric" :error="form.fields.value.readyDays" /><TextField v-model="v.dueDays" label="Days before a birth" inputmode="numeric" :error="form.fields.value.dueDays" /></div></fieldset>
    <fieldset class="space-y-4 border-t border-line pt-5"><legend class="sr-only">Page for buyers</legend><h2 class="text-base font-semibold">Page for buyers</h2><label class="flex items-start gap-2"><input v-model="v.pageOpen" type="checkbox" class="mt-0.5"><span>Each harvest has a page<span class="block text-quiet">Buyers scan the code on the label and see where it grew, when it was sown and harvested, and what was done. Names of goods, people and costs are never shown.</span></span></label><label class="flex items-center gap-2"><input v-model="v.showField" type="checkbox">Show the name of the field</label><FormField v-slot="x" label="A few words about your farm" :error="form.fields.value.note"><textarea :id="x.id" v-model="v.note" class="input min-h-24" maxlength="4000" /></FormField></fieldset>
    <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-bad">{{ form.problem.value }}</p>
    <UButton type="submit" :loading="form.busy.value">Save</UButton>
  </form>
</template>
