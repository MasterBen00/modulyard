<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { ref, watch } from 'vue'
import { get, post, put } from '../../core/api'
import { formatDate, today } from '../../core/format'
import FormField from '../../core/ui/FormField.vue'
import PageHeader from '../../core/ui/PageHeader.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'
import { monthTitle, useRefresh } from './hr'

interface Settings { leaveYearMonth: number; awayLimit: number; ownOk: boolean }
const refresh = useRefresh()
const { data, error } = useQuery({ queryKey: ['hr', 'settings'], queryFn: () => get<Settings>('/api/hr/settings') })
const { data: bangladesh } = useQuery({ queryKey: ['hr', 'start'], queryFn: () => get<{ offered: boolean; done: boolean; readOn: string }>('/api/hr/start/bangladesh') })
const form = useForm()
const values = ref<Settings>({ leaveYearMonth: 1, awayLimit: 2, ownOk: false })
watch(data, (d) => { if (d) values.value = { ...d } }, { immediate: true })
async function save() {
  if (await form.submit(() => put('/api/hr/settings', { ...values.value, awayLimit: Number(values.value.awayLimit) || 0 }))) toast('Saved')
  await refresh()
}
const first = useForm()
const start = ref({ startsOn: today(), shiftStarts: '', factory: false, dayOff: '', halfDay: '' })
const { data: country } = useQuery({ queryKey: ['hr', 'start', 'country'], queryFn: () => get<{ law: string | null; done: boolean; readOn: string }>('/api/hr/start') })
const own = useForm()
const week = ref({ startsOn: today(), shiftStarts: '09:00', shiftEnds: '17:30', breakMinutes: '30', workDays: ['MONDAY', 'TUESDAY', 'WEDNESDAY', 'THURSDAY', 'FRIDAY'] })
async function beginCountry() {
  if (await own.submit(() => post('/api/hr/start', { ...week.value, breakMinutes: Number(week.value.breakMinutes) || 0 }))) toast('Your working week and leave are ready')
  await refresh()
}
const weekdays = ['MONDAY', 'TUESDAY', 'WEDNESDAY', 'THURSDAY', 'FRIDAY', 'SATURDAY', 'SUNDAY']
const name = (d: string) => d.charAt(0) + d.slice(1).toLowerCase()
async function begin() {
  const s = start.value
  if (await first.submit(() => post('/api/hr/start/bangladesh', { ...s, dayOff: s.dayOff || null, halfDay: s.factory ? null : s.halfDay || null }))) toast('Your working week and leave are ready')
  await refresh()
}
const pages = [['/r/hr.shift', 'Shifts'], ['/r/hr.week', 'Working weeks'], ['/r/hr.week_rule', 'Weeks in use'], ['/r/hr.holiday', 'Holidays'], ['/r/hr.leave_type', 'Kinds of leave'], ['/r/hr.leave_rule', 'Leave rules'], ['/r/hr.claim_kind', 'Kinds of expense'], ['/r/hr.checklist', 'Joining and leaving lists']]
</script>

<template>
  <PageHeader title="HR settings" />
  <p v-if="error" role="alert" class="text-bad">{{ error.message }}</p>
  <div v-else-if="data" class="max-w-2xl space-y-6">
    <form v-if="bangladesh?.offered && !bangladesh.done" class="panel space-y-5 p-5 sm:p-6" novalidate @submit.prevent="begin">
      <div><h2 class="font-semibold">Start with the Bangladesh Labour Act</h2><p class="mt-1 text-sm text-quiet">This makes a working week, and casual, sick, annual and maternity leave, with the figures of the Labour Act 2006 as amended in April 2026. We read them on {{ formatDate(bangladesh.readOn) }}. Have a professional review them before you use them. Your festival days are not filled in: the law gives 13 a year, and you fix the dates.</p></div>
      <label class="flex items-center gap-2.5 text-sm font-medium"><input v-model="start.factory" type="checkbox" />We are a factory or industry, not a shop or office</label>
      <div class="grid grid-cols-1 gap-4 sm:grid-cols-2">
        <TextField v-model="start.startsOn" label="From" type="date" :error="first.fields.value.startsOn" />
        <TextField v-model="start.shiftStarts" label="Work starts at" type="time" :error="first.fields.value.shiftStarts" />
        <FormField v-slot="x" label="Weekly day off" :error="first.fields.value.dayOff"><select :id="x.id" v-model="start.dayOff" class="input" :aria-invalid="x.invalid" :aria-describedby="x.describedby"><option value="">Choose…</option><option v-for="d in weekdays" :key="d" :value="d">{{ name(d) }}</option></select></FormField>
        <FormField v-if="!start.factory" v-slot="x" label="Half day off" :error="first.fields.value.halfDay"><select :id="x.id" v-model="start.halfDay" class="input" :aria-invalid="x.invalid" :aria-describedby="x.describedby"><option value="">Choose…</option><option v-for="d in weekdays" :key="d" :value="d">{{ name(d) }}</option></select></FormField>
      </div>
      <p v-if="first.problem.value && !Object.keys(first.fields.value).length" role="alert" class="text-sm text-bad">{{ first.problem.value }}</p>
      <UButton type="submit" :loading="first.busy.value">Make these settings</UButton>
    </form>
    <form v-if="country?.law && !country.done" class="panel space-y-5 p-5 sm:p-6" novalidate @submit.prevent="beginCountry">
      <div><h2 class="font-semibold">Start with your working week and leave</h2><p class="mt-1 text-sm text-quiet">{{ country.law }}</p><p class="mt-1 text-sm text-quiet">We read this on {{ formatDate(country.readOn) }}. No lawyer has checked it, so check it before you use it.</p></div>
      <div class="grid grid-cols-1 gap-4 sm:grid-cols-2">
        <TextField v-model="week.startsOn" label="From" type="date" :error="own.fields.value.startsOn" />
        <TextField v-model="week.breakMinutes" label="Break, minutes" :error="own.fields.value.breakMinutes" />
        <TextField v-model="week.shiftStarts" label="Work starts at" type="time" :error="own.fields.value.shiftStarts" />
        <TextField v-model="week.shiftEnds" label="Work ends at" type="time" :error="own.fields.value.shiftEnds" />
      </div>
      <fieldset><legend class="mb-2 text-sm font-medium">People work on</legend><div class="flex flex-wrap gap-x-5 gap-y-2"><label v-for="d in weekdays" :key="d" class="flex items-center gap-2 text-sm"><input v-model="week.workDays" type="checkbox" :value="d" class="size-4 accent-brand" />{{ name(d) }}</label></div><p v-if="own.fields.value.workDays" class="mt-1 text-sm text-bad">{{ own.fields.value.workDays }}</p></fieldset>
      <p v-if="own.problem.value && !Object.keys(own.fields.value).length" role="alert" class="text-sm text-bad">{{ own.problem.value }}</p>
      <UButton type="submit" :loading="own.busy.value">Make these settings</UButton>
    </form>
    <form class="panel space-y-5 p-5 sm:p-6" novalidate @submit.prevent="save">
      <FormField v-slot="x" label="The leave year starts in" :error="form.fields.value.leaveYearMonth"><select :id="x.id" v-model="values.leaveYearMonth" class="input max-w-48"><option v-for="m in 12" :key="m" :value="m">{{ monthTitle(`2000-${String(m).padStart(2, '0')}`).split(' ')[0] }}</option></select></FormField>
      <FormField v-slot="x" label="Warn when this many of a team are away together" :error="form.fields.value.awayLimit"><input :id="x.id" v-model="values.awayLimit" class="input max-w-24" inputmode="numeric" :aria-invalid="x.invalid" :aria-describedby="x.describedby" /></FormField>
      <div><label class="flex items-start gap-2.5 text-sm font-medium"><input v-model="values.ownOk" type="checkbox" class="mt-0.5" />Somebody with nobody above them may approve their own requests</label><p class="mt-1 ml-7 text-sm text-quiet">For the head of the company. Everybody else always needs somebody else.</p></div>
      <p class="text-sm text-quiet">More approvers, for example for large claims, are set under Organisation, Approval rules.</p>
      <UButton type="submit" :loading="form.busy.value">Save</UButton>
    </form>
    <section class="panel p-5 sm:p-6" aria-label="More to set up"><h2 class="font-semibold">More to set up</h2><ul class="mt-3 grid grid-cols-1 gap-2 text-sm sm:grid-cols-2"><li v-for="[to, title] in pages" :key="to"><RouterLink :to="to!" class="link">{{ title }}</RouterLink></li></ul></section>
  </div>
</template>
