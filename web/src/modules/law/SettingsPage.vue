<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { ref, watch } from 'vue'
import { get, Problem, put } from '../../core/api'
import { formatMoney } from '../../core/format'
import PageHeader from '../../core/ui/PageHeader.vue'
import LawForm from './LawForm.vue'
import { split, useChoices, words, type Amount, type Option } from './office'

interface Office {
  values: { step: number; hourly: Amount; workDays: number[]; holidays: string[] }
  members: Option[]
  rates: { id: string; hourly: Amount; personId: string | null; matterId: string | null; field: string | null }[]
  goals: { personId: string; weeklyMinutes: number }[]
}
const path = '/api/law/settings'
const { data, error, refetch } = useQuery({ queryKey: ['law', 'settings'], queryFn: () => get<Office>(path), refetchOnWindowFocus: false, retry: false })
const { data: matters } = useChoices('law.matter')
const days = ['Monday', 'Tuesday', 'Wednesday', 'Thursday', 'Friday', 'Saturday', 'Sunday']
const workDays = ref<number[]>([])
watch(data, (office) => { if (office) workDays.value = [...office.values.workDays] }, { immediate: true })
const tokens = '{{client}}, {{matter}}, {{number}}, {{otherSide}}, {{court}}, {{reference}}, {{field}}, {{date}}, {{office}}'
</script>
<template>
  <div class="max-w-3xl space-y-4">
    <PageHeader title="Law office settings" />
    <p v-if="error" class="text-bad" role="alert">{{ error.message }}</p>
    <template v-else-if="data">
      <section class="panel space-y-3 p-4 sm:p-5"><h2 class="font-semibold">Time and working days</h2>
        <fieldset><legend class="mb-2 text-sm font-medium">Working days</legend><div class="flex flex-wrap gap-x-4 gap-y-2">
          <label v-for="(name, i) in days" :key="name" class="flex items-center gap-2 text-sm"><input v-model="workDays" type="checkbox" :value="i + 1">{{ name }}</label>
        </div></fieldset>
        <LawForm keep label="Save settings" :initial="{ step: String(data.values.step), hourly: String(data.values.hourly), holidays: data.values.holidays.join('\n') }" :fields="[{ key: 'step', label: 'Round up in steps of minutes', type: 'number', required: true }, { key: 'hourly', label: 'Default hourly rate', type: 'money', required: true }, { key: 'holidays', label: 'Holidays', type: 'area', help: 'One date on each line, for example 2027-12-24.' }]" :save="async (v) => {
          const holidays = split(v.holidays)
          if (holidays.some((d) => !/^\d{4}-\d{2}-\d{2}$/.test(d) || Number.isNaN(Date.parse(d)) || new Date(d).toISOString().slice(0, 10) !== d)) throw new Problem('Check the holidays.', 422, { holidays: 'Enter valid dates like 2027-12-24.' })
          await put(path, { step: Number(v.step), hourly: words(v.hourly), workDays, holidays }); await refetch()
        }" />
      </section>
      <section class="panel space-y-3 p-4 sm:p-5"><h2 class="font-semibold">Hourly rates</h2><p class="text-sm text-quiet">Use the matter rate first, then the person rate, then the field rate, then the default.</p>
        <LawForm label="Save rate" :fields="[{ key: 'hourly', label: 'Hourly rate', type: 'money', required: true }, { key: 'personId', label: 'Person', options: data.members }, { key: 'matterId', label: 'Matter', options: matters ?? [] }, { key: 'field', label: 'Field of law' }]" :save="async (v) => { await put(path + '/rate', { hourly: words(v.hourly), personId: words(v.personId), matterId: words(v.matterId), field: words(v.field) }); await refetch() }" />
        <ul v-if="data.rates.length" class="divide-y divide-line text-sm"><li v-for="r in data.rates" :key="r.id" class="flex flex-wrap justify-between gap-2 py-2"><span class="wrap-anywhere">{{ r.field || data.members.find((m) => m.id === r.personId)?.name || matters?.find((m) => m.id === r.matterId)?.name || 'Matter rate' }}</span><b>{{ formatMoney(r.hourly) }}</b></li></ul>
      </section>
      <section class="panel space-y-3 p-4 sm:p-5"><h2 class="font-semibold">Weekly goals</h2>
        <LawForm label="Save weekly goal" :fields="[{ key: 'personId', label: 'Person', options: data.members, required: true }, { key: 'weeklyMinutes', label: 'Minutes per week', type: 'number', required: true }]" :save="async (v) => { await put(path + '/goal', { personId: words(v.personId), weeklyMinutes: words(v.weeklyMinutes) }); await refetch() }" />
        <ul v-if="data.goals.length" class="divide-y divide-line text-sm"><li v-for="g in data.goals" :key="g.personId" class="flex flex-wrap justify-between gap-2 py-2"><span>{{ data.members.find((m) => m.id === g.personId)?.name || 'Former member' }}</span><b>{{ g.weeklyMinutes }} min</b></li></ul>
      </section>
      <section class="panel space-y-2 p-4 text-sm sm:p-5"><h2 class="font-semibold">Rules and letter templates</h2>
        <p class="flex flex-wrap gap-4"><RouterLink class="link" to="/r/law.deadline_rule">Deadline rules</RouterLink><RouterLink class="link" to="/r/law.template">Letter templates</RouterLink></p>
        <p class="text-quiet wrap-anywhere">Use these fields in a letter: {{ tokens }}</p>
      </section>
    </template>
  </div>
</template>
