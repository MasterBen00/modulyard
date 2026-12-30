<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { ref, watch } from 'vue'
import { get, post, put } from '../../core/api'
import FormField from '../../core/ui/FormField.vue'
import PageHeader from '../../core/ui/PageHeader.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { attempt, toast } from '../../core/ui/toast'
import { many } from './kit'

interface Values { overhead: string; risk: string; profit: string; validDays: number; holdPercent: string; terms: string | null }
const client = useQueryClient()
const { data, error } = useQuery({ queryKey: ['construction', 'settings'], queryFn: () => get<Values>('/api/construction/settings'), refetchOnWindowFocus: false })
const form = useForm()
const v = ref({ overhead: '', risk: '', profit: '', validDays: '', holdPercent: '', terms: '' })
const plain = (n: string | number) => String(Number(n))
watch(data, (d) => { if (d) v.value = { overhead: plain(d.overhead), risk: plain(d.risk), profit: plain(d.profit), validDays: plain(d.validDays), holdPercent: plain(d.holdPercent), terms: d.terms ?? '' } }, { immediate: true })
const number = (s: string) => (/^\d{1,3}([.,]\d{1,2})?$/.test(s.trim()) ? Number(s.trim().replace(',', '.')) : -1)
async function save() {
  const x = v.value
  if (!(await form.submit(() => put('/api/construction/settings', { overhead: number(x.overhead), risk: number(x.risk), profit: number(x.profit), validDays: Math.round(number(x.validDays)), holdPercent: number(x.holdPercent), terms: x.terms.trim() || null })))) return
  toast('Saved')
  await client.invalidateQueries({ queryKey: ['construction'] })
}
const start = () => attempt(async () => { const n = (await post<{ count: number }>('/api/construction/starter')).count; toast(n ? `${many(n, 'new entry', 'new entries')}. Now write what things cost you, under Cost prices.` : 'You have all of them already'); await Promise.all(['list', 'construction'].map((k) => client.invalidateQueries({ queryKey: [k] }))) })
</script>

<template>
  <PageHeader title="Construction settings" />
  <p v-if="error" role="alert" class="text-bad">{{ error.message }}</p>
  <div v-else-if="data" class="max-w-2xl space-y-6 text-sm">
    <section class="panel flex flex-wrap items-center justify-between gap-3 p-5" aria-label="Begin with a usual price book"><p class="min-w-0 flex-1 basis-64"><span class="font-medium">Begin with a usual price book</span><span class="block text-quiet">Trades, materials, rates for digging, concrete, walls and finishes, and checklists for quality and safety. The quantities are a first guess, and you write the costs. What you have already stays as it is.</span></p><UButton color="neutral" variant="outline" @click="start">Add them</UButton></section>
    <form class="panel space-y-5 p-5 sm:p-6" novalidate @submit.prevent="save">
      <fieldset class="space-y-4"><legend class="mb-3 text-base font-semibold">On top of the cost</legend><p class="text-quiet">New estimates begin with these. Each can be changed there.</p>
        <div class="grid grid-cols-1 gap-4 sm:grid-cols-3"><TextField v-model="v.overhead" label="Overhead, %" inputmode="decimal" :error="form.fields.value.overhead" /><TextField v-model="v.risk" label="Risk, %" inputmode="decimal" :error="form.fields.value.risk" /><TextField v-model="v.profit" label="Profit, %" inputmode="decimal" :error="form.fields.value.profit" /></div></fieldset>
      <fieldset class="space-y-4 border-t border-line pt-5"><legend class="sr-only">Offers and projects</legend><h2 class="text-base font-semibold">Offers and projects</h2>
        <div class="grid grid-cols-1 gap-4 sm:grid-cols-2"><TextField v-model="v.validDays" label="An estimate is valid for, days" inputmode="numeric" :error="form.fields.value.validDays" /><TextField v-model="v.holdPercent" label="Clients hold back, %" inputmode="decimal" help="Until the end of the project. 0 when they pay everything." :error="form.fields.value.holdPercent" /></div>
        <FormField v-slot="x" label="Terms" help="Clients read them before they say yes." :error="form.fields.value.terms"><textarea :id="x.id" v-model="v.terms" class="input min-h-28" maxlength="10000" /></FormField></fieldset>
      <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-bad">{{ form.problem.value }}</p><UButton type="submit" :loading="form.busy.value">Save</UButton>
    </form>
  </div>
  <USkeleton v-else class="h-96 max-w-2xl rounded-xl" aria-label="Loading" />
</template>
