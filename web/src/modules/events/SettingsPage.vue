<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { ref, watch } from 'vue'
import { get, put } from '../../core/api'
import FormField from '../../core/ui/FormField.vue'
import PageHeader from '../../core/ui/PageHeader.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { attempt, toast } from '../../core/ui/toast'

interface Values { pageOpen: boolean; note: string | null; howToPay: string | null; holdMinutes: number; offerHours: number; remind: boolean; thanks: boolean }
const client = useQueryClient()
const { data, error } = useQuery({ queryKey: ['events', 'settings'], queryFn: () => get<{ values: Values; address: string }>('/api/events/settings'), refetchOnWindowFocus: false })
const form = useForm()
const v = ref({ pageOpen: false, note: '', howToPay: '', holdMinutes: '', offerHours: '', remind: true, thanks: true })
watch(data, (d) => { if (d) v.value = { ...d.values, note: d.values.note ?? '', howToPay: d.values.howToPay ?? '', holdMinutes: String(d.values.holdMinutes), offerHours: String(d.values.offerHours) } }, { immediate: true })
const whole = (s: string) => (/^\d{1,4}$/.test(s.trim()) ? Number(s) : -1)
async function save() {
  const x = v.value
  if (!(await form.submit(() => put('/api/events/settings', { ...x, note: x.note.trim() || null, howToPay: x.howToPay.trim() || null, holdMinutes: whole(x.holdMinutes), offerHours: whole(x.offerHours) })))) return
  toast('Saved')
  await client.invalidateQueries({ queryKey: ['events'] })
}
const copy = () => attempt(() => navigator.clipboard.writeText(data.value!.address), 'Copied')
</script>

<template>
  <PageHeader title="Event settings" />
  <p v-if="error" role="alert" class="text-bad">{{ error.message }}</p>
  <form v-else-if="data" class="panel max-w-2xl space-y-5 p-5 text-sm sm:p-6" novalidate @submit.prevent="save">
    <fieldset class="space-y-4"><legend class="mb-3 text-base font-semibold">Our page with all events</legend><label class="flex items-start gap-2"><input v-model="v.pageOpen" type="checkbox" class="mt-0.5"><span>Show it<span class="block text-quiet">Events that are on sale have their own page either way.</span></span></label>
      <p v-if="data.values.pageOpen" class="flex flex-wrap gap-x-4 gap-y-1"><a :href="data.address" target="_blank" rel="noopener" class="link">Open it</a><button type="button" class="link" @click="copy">Copy the address</button></p>
      <FormField v-slot="x" label="A few words at the top" :error="form.fields.value.note"><textarea :id="x.id" v-model="v.note" class="input min-h-24" maxlength="4000" /></FormField></fieldset>
    <fieldset class="space-y-4 border-t border-line pt-5"><legend class="sr-only">Buying</legend><h2 class="text-base font-semibold">Buying</h2><div class="grid grid-cols-1 gap-4 sm:grid-cols-2"><TextField v-model="v.holdMinutes" label="Keep places while somebody pays, minutes" inputmode="numeric" :error="form.fields.value.holdMinutes" /><TextField v-model="v.offerHours" label="From the waiting list: time to take the places, hours" inputmode="numeric" :error="form.fields.value.offerHours" /></div>
      <FormField v-slot="x" label="How to pay later" :error="form.fields.value.howToPay" help="Such as your bank account. Shown to people who reserved."><textarea :id="x.id" v-model="v.howToPay" class="input min-h-24" maxlength="2000" /></FormField></fieldset>
    <fieldset class="space-y-3 border-t border-line pt-5"><legend class="sr-only">Mails</legend><h2 class="text-base font-semibold">Mails</h2><label class="flex items-center gap-2"><input v-model="v.remind" type="checkbox">Remind guests the day before</label><label class="flex items-center gap-2"><input v-model="v.thanks" type="checkbox">Say thank you the day after and ask how it was</label></fieldset>
    <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-bad">{{ form.problem.value }}</p>
    <UButton type="submit" :loading="form.busy.value">Save</UButton>
  </form>
</template>
