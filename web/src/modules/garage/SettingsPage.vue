<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { ref, watch } from 'vue'
import { get, post, put } from '../../core/api'
import FormField from '../../core/ui/FormField.vue'
import PageHeader from '../../core/ui/PageHeader.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { attempt, toast } from '../../core/ui/toast'
import { numberOf } from './kit'
import { copy } from './side'

interface Values { pageOpen: boolean; note: string | null; opens: string; closes: string; days: number[]; closed: string[]; leadHours: number; aheadDays: number; onlineADay: number | null; leastMinutes: number; offerCar: boolean; dueMail: boolean; dueDays: number; laterMonths: number; tyreRed: string; tyreAmber: string; carTerms: string | null }
const client = useQueryClient()
const { data, error } = useQuery({ queryKey: ['garage', 'settings'], queryFn: () => get<{ values: Values; page: string; started: boolean }>('/api/garage/settings'), refetchOnWindowFocus: false })
const form = useForm()
const v = ref({ pageOpen: false, note: '', opens: '', closes: '', days: [] as number[], closed: '', leadHours: '', aheadDays: '', onlineADay: '', leastMinutes: '', offerCar: false, dueMail: true, dueDays: '', laterMonths: '', tyreRed: '', tyreAmber: '', carTerms: '' })
watch(data, (d) => { if (d) { const x = d.values; v.value = { ...x, note: x.note ?? '', opens: x.opens.slice(0, 5), closes: x.closes.slice(0, 5), closed: x.closed.join('\n'), leadHours: String(x.leadHours), aheadDays: String(x.aheadDays), onlineADay: x.onlineADay === null ? '' : String(x.onlineADay), leastMinutes: String(x.leastMinutes), dueDays: String(x.dueDays), laterMonths: String(x.laterMonths), tyreRed: String(Number(x.tyreRed)), tyreAmber: String(Number(x.tyreAmber)), carTerms: x.carTerms ?? '' } } }, { immediate: true })
const DAYS = ['Monday', 'Tuesday', 'Wednesday', 'Thursday', 'Friday', 'Saturday', 'Sunday']
// Something that is no number is sent as -1, so the server says what is wrong with it.
const number = (s: string) => { const n = numberOf(s); return n === null || Number.isNaN(n) ? -1 : n }
const whole = (s: string) => { const n = number(s); return Number.isInteger(n) ? n : -1 }
async function save() {
  const x = v.value
  const closed = x.closed.split(/[\s,;]+/).filter(Boolean)
  if (closed.some((d) => !/^\d{4}-\d\d-\d\d$/.test(d) || Number.isNaN(Date.parse(d)))) { form.fields.value = { closed: 'Write each day like 2027-12-24.' }; return }
  if (!(await form.submit(() => put('/api/garage/settings', { ...x, closed, note: x.note.trim() || null, opens: x.opens || null, closes: x.closes || null, leadHours: whole(x.leadHours), aheadDays: whole(x.aheadDays), onlineADay: x.onlineADay.trim() ? whole(x.onlineADay) : null, leastMinutes: whole(x.leastMinutes), dueDays: whole(x.dueDays), laterMonths: whole(x.laterMonths), tyreRed: number(x.tyreRed), tyreAmber: number(x.tyreAmber), carTerms: x.carTerms.trim() || null })))) return
  toast('Saved')
  await client.invalidateQueries({ queryKey: ['garage'] })
}
const start = () => attempt(async () => { const { count } = await post<{ count: number }>('/api/garage/starter'); toast(count ? 'Lifts and a sheet are ready' : 'You have both already'); await client.invalidateQueries({ queryKey: ['garage'] }) })
</script>

<template>
  <PageHeader title="Car workshop settings"><UButton v-if="data && !data.started" color="neutral" variant="outline" @click="start">Add lifts and a sheet</UButton></PageHeader>
  <p v-if="error" role="alert" class="text-bad">{{ error.message }}</p>
  <form v-else-if="data" class="panel max-w-2xl space-y-5 p-5 text-sm sm:p-6" novalidate @submit.prevent="save">
    <fieldset class="space-y-4"><legend class="mb-3 text-base font-semibold">When we are open</legend><div class="grid grid-cols-2 gap-4"><TextField v-model="v.opens" type="time" label="From" :error="form.fields.value.opens" /><TextField v-model="v.closes" type="time" label="To" :error="form.fields.value.closes" /></div>
      <div role="group" aria-label="Days"><div class="flex flex-wrap gap-x-4 gap-y-2"><label v-for="(d, i) in DAYS" :key="d" class="flex items-center gap-2"><input v-model="v.days" type="checkbox" :value="i + 1">{{ d }}</label></div><p v-if="form.fields.value.days" class="mt-1 text-bad">{{ form.fields.value.days }}</p></div>
      <FormField v-slot="x" label="Closed on" :error="form.fields.value.closed" help="Holidays, one on each line, such as 2027-12-24."><textarea :id="x.id" v-model="v.closed" class="input min-h-20" /></FormField></fieldset>
    <fieldset class="space-y-4 border-t border-line pt-5"><legend class="sr-only">Booking online</legend><h2 class="text-base font-semibold">Booking online</h2><label class="flex items-start gap-2"><input v-model="v.pageOpen" type="checkbox" class="mt-0.5"><span>Customers book a visit themselves<span class="block text-quiet">They see only times when a lift is free that is open for booking. What they can choose comes from the price list of the repair shop.</span></span></label><p v-if="data.values.pageOpen" class="flex flex-wrap gap-x-4 gap-y-1"><a :href="data.page" target="_blank" rel="noopener" class="link">Open it</a><button type="button" class="link" @click="copy(data.page)">Copy the address</button></p>
      <FormField v-slot="x" label="A few words at the top" :error="form.fields.value.note"><textarea :id="x.id" v-model="v.note" class="input min-h-20" maxlength="4000" /></FormField>
      <div class="grid grid-cols-1 gap-4 sm:grid-cols-2"><TextField v-model="v.leadHours" label="Hours between booking and visit" inputmode="numeric" :error="form.fields.value.leadHours" /><TextField v-model="v.aheadDays" label="Days ahead" inputmode="numeric" :error="form.fields.value.aheadDays" /><TextField v-model="v.leastMinutes" label="Shortest visit in minutes" inputmode="numeric" :error="form.fields.value.leastMinutes" /><TextField v-model="v.onlineADay" label="Most bookings a day" inputmode="numeric" help="Empty means no limit." :error="form.fields.value.onlineADay" /></div>
      <label class="flex items-center gap-2"><input v-model="v.offerCar" type="checkbox">Offer a courtesy car</label></fieldset>
    <fieldset class="space-y-4 border-t border-line pt-5"><legend class="sr-only">Letters</legend><h2 class="text-base font-semibold">Letters</h2><label class="flex items-center gap-2"><input v-model="v.dueMail" type="checkbox">Remind owners of inspections and of work they put off</label><div class="grid grid-cols-1 gap-4 sm:grid-cols-2"><TextField v-model="v.dueDays" label="Days before an inspection" inputmode="numeric" :error="form.fields.value.dueDays" /><TextField v-model="v.laterMonths" label="Months until we ask about work again" inputmode="numeric" :error="form.fields.value.laterMonths" /></div></fieldset>
    <fieldset class="space-y-4 border-t border-line pt-5"><legend class="sr-only">Tyres</legend><h2 class="text-base font-semibold">Tyres</h2><div class="grid grid-cols-1 gap-4 sm:grid-cols-2"><TextField v-model="v.tyreAmber" label="New ones soon, from this depth in mm" inputmode="decimal" :error="form.fields.value.tyreAmber" /><TextField v-model="v.tyreRed" label="Too worn, from this depth in mm" inputmode="decimal" :error="form.fields.value.tyreRed" /></div><p class="text-quiet">Laws differ, also for winter tyres. Use the numbers of your country.</p></fieldset>
    <fieldset class="space-y-4 border-t border-line pt-5"><legend class="sr-only">Courtesy cars</legend><h2 class="text-base font-semibold">Courtesy cars</h2><FormField v-slot="x" label="What drivers agree to" :error="form.fields.value.carTerms"><textarea :id="x.id" v-model="v.carTerms" class="input min-h-28" maxlength="10000" /></FormField></fieldset>
    <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-bad">{{ form.problem.value }}</p>
    <UButton type="submit" :loading="form.busy.value">Save</UButton>
  </form>
</template>
