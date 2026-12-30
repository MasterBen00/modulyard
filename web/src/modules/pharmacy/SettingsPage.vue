<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { ref, watch } from 'vue'
import { get, post, put } from '../../core/api'
import FormField from '../../core/ui/FormField.vue'
import PageHeader from '../../core/ui/PageHeader.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { attempt, toast } from '../../core/ui/toast'
import { many, plain, typed, type Named } from './kit'

interface Values { validDays: number; remindDays: number; warehouseId: string | null; labelNote: string | null; secondPerson: boolean; fee: string; remind: boolean; texts: boolean }
const client = useQueryClient()
const { data, error } = useQuery({ queryKey: ['pharmacy', 'settings'], queryFn: () => get<{ values: Values; warehouses: Named[] }>('/api/pharmacy/settings'), refetchOnWindowFocus: false })
const form = useForm()
const v = ref({ validDays: '', remindDays: '', warehouseId: '', labelNote: '', secondPerson: false, fee: '', remind: true, texts: false })
watch(data, (d) => { if (d) v.value = { ...d.values, validDays: plain(d.values.validDays), remindDays: plain(d.values.remindDays), fee: plain(d.values.fee), warehouseId: d.values.warehouseId ?? '', labelNote: d.values.labelNote ?? '' } }, { immediate: true })
const number = (s: string) => typed(s) ?? -1
async function save() {
  const x = v.value
  if (!(await form.submit(() => put('/api/pharmacy/settings', { ...x, validDays: Math.round(number(x.validDays)), remindDays: Math.round(number(x.remindDays)), fee: number(x.fee), warehouseId: x.warehouseId || null, labelNote: x.labelNote.trim() || null })))) return
  toast('Saved')
  await client.invalidateQueries({ queryKey: ['pharmacy'] })
}
const start = () => attempt(async () => { const n = (await post<{ count: number }>('/api/pharmacy/starter')).count; toast(n ? `${many(n, 'new entry', 'new entries')}. What does not go together is for your pharmacist to write down.` : 'You have all of them already'); await Promise.all(['list', 'pharmacy'].map((k) => client.invalidateQueries({ queryKey: [k] }))) })
</script>

<template>
  <PageHeader title="Pharmacy settings" />
  <p v-if="error" role="alert" class="text-bad">{{ error.message }}</p>
  <div v-else-if="data" class="max-w-2xl space-y-6 text-sm">
    <section class="rounded-md bg-warning/10 p-4" aria-label="Before you rely on the checks"><h2 class="font-semibold">Before you rely on the checks</h2><p class="mt-1">The app knows nothing about medicines by itself. It compares only what you wrote down under Substances, Medicines and Not together. A pharmacist fills these in from a source you trust, and still looks at every prescription. The rules for pharmacies differ in each country, so ask your authority which records you have to keep.</p></section>
    <section class="panel flex flex-wrap items-center justify-between gap-3 p-5" aria-label="Begin with common substances"><p class="min-w-0 flex-1 basis-64"><span class="font-medium">Begin with common substances</span><span class="block text-quiet">Twenty names with their families, and a fridge. Look through them before you use them.</span></p><UButton color="neutral" variant="outline" @click="start">Add them</UButton></section>
    <form class="panel space-y-5 p-5 sm:p-6" novalidate @submit.prevent="save">
      <fieldset class="space-y-4"><legend class="mb-3 text-base font-semibold">Prescriptions</legend>
        <div class="grid grid-cols-1 gap-4 sm:grid-cols-2"><TextField v-model="v.validDays" label="A prescription is valid for, days" inputmode="numeric" help="When the paper says nothing else." :error="form.fields.value.validDays" /><TextField v-model="v.fee" label="Our fee each time" inputmode="decimal" :error="form.fields.value.fee" /></div>
        <FormField v-if="data.warehouses.length" v-slot="x" label="Medicines come from" :error="form.fields.value.warehouseId"><select :id="x.id" v-model="v.warehouseId" class="input"><option value="">The usual warehouse</option><option v-for="w in data.warehouses" :key="w.id" :value="w.id">{{ w.name }}</option></select></FormField>
        <label class="flex items-start gap-2"><input v-model="v.secondPerson" type="checkbox" class="mt-0.5"><span>Somebody else checks<span class="block text-quiet">Whoever makes it ready may not check it too.</span></span></label></fieldset>
      <fieldset class="space-y-4 border-t border-line pt-5"><legend class="sr-only">Patients</legend><h2 class="text-base font-semibold">Patients</h2>
        <label class="flex items-center gap-2"><input v-model="v.remind" type="checkbox">Remind them before a medicine is used up</label><TextField v-if="v.remind" v-model="v.remindDays" class="max-w-xs" label="How many days before" inputmode="numeric" :error="form.fields.value.remindDays" />
        <label class="flex items-start gap-2"><input v-model="v.texts" type="checkbox" class="mt-0.5"><span>Send text messages too<span class="block text-quiet">Needs a text service under Connections. No message names a medicine.</span></span></label>
        <FormField v-slot="x" label="At the bottom of each label" :error="form.fields.value.labelNote"><input :id="x.id" v-model="v.labelNote" class="input" maxlength="200" placeholder="Keep medicines away from children."></FormField></fieldset>
      <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-bad">{{ form.problem.value }}</p><UButton type="submit" :loading="form.busy.value">Save</UButton>
    </form>
  </div>
  <USkeleton v-else class="h-96 max-w-2xl rounded-xl" aria-label="Loading" />
</template>
