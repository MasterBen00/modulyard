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

interface Values { pageOpen: boolean; note: string | null; places: number | null; stayMinutes: number; riskDays: number; weightUnit: string; lengthUnit: string; needHealth: boolean; missMail: boolean; birthdayMail: boolean; autoCharge: boolean }
const client = useQueryClient()
const { data, error } = useQuery({ queryKey: ['gym', 'settings'], queryFn: () => get<Values>('/api/gym/settings'), refetchOnWindowFocus: false })
const form = useForm()
const v = ref({ pageOpen: false, note: '', places: '', stayMinutes: '75', riskDays: '14', weightUnit: 'KG', lengthUnit: 'CM', needHealth: true, missMail: false, birthdayMail: false, autoCharge: false })
const address = computed(() => `${location.origin}/train/${me.value?.companyId}`)
watch(data, (d) => { if (d) v.value = { ...d, note: d.note ?? '', places: d.places === null ? '' : String(d.places), stayMinutes: String(d.stayMinutes), riskDays: String(d.riskDays) } }, { immediate: true })
const whole = (s: string) => (/^\d{1,6}$/.test(s.trim()) ? Number(s) : -1)
async function save() {
  const x = v.value
  if (!(await form.submit(() => put('/api/gym/settings', { ...x, note: x.note.trim() || null, places: x.places.trim() ? whole(x.places) : null, stayMinutes: whole(x.stayMinutes), riskDays: whole(x.riskDays) })))) return
  toast('Saved')
  await client.invalidateQueries({ queryKey: ['gym'] })
}
const start = () => attempt(async () => { const n = (await post<{ count: number }>('/api/gym/starter')).count; toast(n ? `${many(n, 'new entry', 'new entries')}` : 'You have all of them already'); await client.invalidateQueries({ queryKey: ['list'] }) })
</script>

<template>
  <PageHeader title="Gym settings" note="Memberships and prices are plans of Subscriptions. Classes are in Bookings." />
  <p v-if="error" role="alert" class="text-bad">{{ error.message }}</p>
  <div v-else-if="data" class="max-w-2xl space-y-6 text-sm">
    <section class="panel flex flex-wrap items-center justify-between gap-3 p-5" aria-label="Begin with the usual things"><p class="min-w-0 flex-1 basis-64"><span class="font-medium">Begin with the usual things</span><span class="block text-quiet">30 exercises with a short text, 8 health questions and 2 training programmes. What you have stays as it is. Check the health questions against the rules of your country.</span></p><UButton color="neutral" variant="outline" @click="start">Add them</UButton></section>
    <form class="panel space-y-5 p-5 sm:p-6" novalidate @submit.prevent="save">
      <fieldset class="space-y-4"><legend class="mb-3 text-base font-semibold">Page for visitors</legend>
        <label class="flex items-start gap-2"><input v-model="v.pageOpen" type="checkbox" class="mt-0.5"><span><span class="font-medium">Everybody can open it</span><span class="block text-quiet">It shows how full the gym is and the classes of today, and people can ask for a trial visit. It never shows names of members.</span></span></label>
        <template v-if="v.pageOpen"><p>The address: <a :href="address" target="_blank" rel="noopener" class="link break-all">{{ address }}</a></p><FormField v-slot="x" label="Words at the top of the page" :error="form.fields.value.note"><textarea :id="x.id" v-model="v.note" class="input min-h-20" maxlength="5000" /></FormField></template>
      </fieldset>
      <fieldset class="space-y-4 border-t border-line pt-5"><legend class="sr-only">Visits</legend><h2 class="text-base font-semibold">Visits</h2>
        <div class="grid grid-cols-1 gap-4 sm:grid-cols-3"><TextField v-model="v.places" label="People who fit in" inputmode="numeric" help="Empty when you do not want to show how full it is." :error="form.fields.value.places" /><TextField v-model="v.stayMinutes" label="A visit lasts, minutes" inputmode="numeric" help="After that somebody counts as gone." :error="form.fields.value.stayMinutes" /><TextField v-model="v.riskDays" label="May leave after, days" inputmode="numeric" help="Days without a visit." :error="form.fields.value.riskDays" /></div>
        <label class="flex items-start gap-2"><input v-model="v.needHealth" type="checkbox" class="mt-0.5"><span><span class="font-medium">Everybody answers the health questions</span><span class="block text-quiet">The desk is told when somebody did not. A member who needs the word of a doctor never comes in without a reason.</span></span></label>
      </fieldset>
      <fieldset class="space-y-4 border-t border-line pt-5"><legend class="sr-only">Units</legend><h2 class="text-base font-semibold">Units</h2><div class="grid grid-cols-2 gap-4"><FormField v-slot="x" label="Weight"><select :id="x.id" v-model="v.weightUnit" class="input"><option value="KG">Kilograms</option><option value="LB">Pounds</option></select></FormField><FormField v-slot="x" label="Length"><select :id="x.id" v-model="v.lengthUnit" class="input"><option value="CM">Centimetres</option><option value="IN">Inches</option></select></FormField></div><p class="text-quiet">This changes the words only. Numbers you have are not counted again.</p></fieldset>
      <fieldset class="space-y-4 border-t border-line pt-5"><legend class="sr-only">Every morning</legend><h2 class="text-base font-semibold">Every morning</h2>
        <label class="flex items-start gap-2"><input v-model="v.autoCharge" type="checkbox" class="mt-0.5"><span class="font-medium">Put the rent of lockers on the bills by itself</span></label>
        <label class="flex items-start gap-2"><input v-model="v.missMail" type="checkbox" class="mt-0.5"><span><span class="font-medium">Write to members we miss</span><span class="block text-quiet">Once each time somebody stays away, and only to members who get our messages.</span></span></label>
        <label class="flex items-start gap-2"><input v-model="v.birthdayMail" type="checkbox" class="mt-0.5"><span class="font-medium">Send birthday wishes</span></label>
      </fieldset>
      <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-bad">{{ form.problem.value }}</p>
      <UButton type="submit" :loading="form.busy.value">Save</UButton>
    </form>
  </div>
  <USkeleton v-else class="h-96 max-w-2xl rounded-xl" aria-label="Loading" />
</template>
