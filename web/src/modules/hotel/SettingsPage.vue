<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref, watch } from 'vue'
import { get, put } from '../../core/api'
import { me } from '../../core/session'
import FormField from '../../core/ui/FormField.vue'
import PageHeader from '../../core/ui/PageHeader.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'

interface Values { online: boolean; note: string | null; terms: string | null; houseRules: string | null; comes: string; leaves: string; windowDays: number; mostRooms: number; weekend: string[]; taxName: string; taxEach: string | null; taxNights: number | null; taxChildren: boolean; inspect: boolean; autoClose: boolean; register: boolean; keepCards: number; remindDays: number; texts: boolean }
const DAYS = ['MONDAY', 'TUESDAY', 'WEDNESDAY', 'THURSDAY', 'FRIDAY', 'SATURDAY', 'SUNDAY']
const client = useQueryClient()
const { data, error } = useQuery({ queryKey: ['hotel', 'settings'], queryFn: () => get<Values>('/api/hotel/settings'), refetchOnWindowFocus: false })
const form = useForm()
const v = ref({ online: false, note: '', terms: '', houseRules: '', comes: '15:00', leaves: '11:00', windowDays: '365', mostRooms: '5', weekend: [] as string[], taxName: '', taxEach: '', taxNights: '', taxChildren: false, inspect: false, autoClose: true, register: true, keepCards: '365', remindDays: '2', texts: false })
const address = computed(() => `${location.origin}/rooms/${me.value?.companyId}`)
watch(data, (d) => {
  if (d) v.value = { ...d, note: d.note ?? '', terms: d.terms ?? '', houseRules: d.houseRules ?? '', windowDays: String(d.windowDays), mostRooms: String(d.mostRooms), weekend: [...d.weekend], taxEach: d.taxEach ?? '', taxNights: String(d.taxNights ?? ''), keepCards: String(d.keepCards), remindDays: String(d.remindDays) }
}, { immediate: true })
const whole = (s: string) => (/^\d{1,6}$/.test(s.trim()) ? Number(s) : -1)
async function save() {
  const x = v.value
  if (!(await form.submit(() => put('/api/hotel/settings', { ...x, windowDays: whole(x.windowDays), mostRooms: whole(x.mostRooms), taxEach: x.taxEach.trim() || null, taxNights: x.taxNights.trim() ? whole(x.taxNights) : null, keepCards: whole(x.keepCards), remindDays: whole(x.remindDays) })))) return
  toast('Saved')
  await client.invalidateQueries({ queryKey: ['hotel'] })
}
</script>

<template>
  <PageHeader title="Hotel settings" note="Room types, rooms, price plans, seasons and extras have their own lists in the menu." />
  <p v-if="error" role="alert" class="text-bad">{{ error.message }}</p>
  <form v-else-if="data" class="panel max-w-2xl space-y-5 p-5 sm:p-6" novalidate @submit.prevent="save">
    <fieldset class="space-y-4">
      <legend class="mb-3 font-semibold">Online booking</legend>
      <label class="flex items-start gap-2 text-sm"><input v-model="v.online" type="checkbox" class="mt-0.5"><span><span class="font-medium">Guests can book a room online</span><span class="block text-quiet">They see the room types and price plans that are marked for online booking.</span></span></label>
      <template v-if="v.online">
        <p class="text-sm">The address: <a :href="address" target="_blank" rel="noopener" class="link break-all">{{ address }}</a></p>
        <FormField v-slot="x" label="Words at the top of the page" :error="form.fields.value.note"><textarea :id="x.id" v-model="v.note" class="input min-h-20" maxlength="2000" /></FormField>
        <FormField v-slot="x" label="Terms guests have to accept" help="Leave it empty when there are none." :error="form.fields.value.terms"><textarea :id="x.id" v-model="v.terms" class="input min-h-24" maxlength="50000" /></FormField>
        <div class="grid grid-cols-1 gap-4 sm:grid-cols-2"><TextField v-model="v.windowDays" label="Days ahead" inputmode="numeric" :error="form.fields.value.windowDays" /><TextField v-model="v.mostRooms" label="Most rooms in one booking" inputmode="numeric" :error="form.fields.value.mostRooms" /></div>
      </template>
    </fieldset>
    <fieldset class="space-y-4 border-t border-line pt-5">
      <legend class="sr-only">Arrival and departure</legend><h2 class="font-semibold">Arrival and departure</h2>
      <div class="grid grid-cols-1 gap-4 sm:grid-cols-3"><TextField v-model="v.comes" label="Rooms are ready from" type="time" :error="form.fields.value.comes" /><TextField v-model="v.leaves" label="Guests leave by" type="time" :error="form.fields.value.leaves" /><TextField v-model="v.remindDays" label="Reminder, days before" inputmode="numeric" help="0 for none." :error="form.fields.value.remindDays" /></div>
      <label class="flex items-start gap-2 text-sm"><input v-model="v.register" type="checkbox" class="mt-0.5"><span><span class="font-medium">Guests can check in from home</span><span class="block text-quiet">They fill in the registration card before they come.</span></span></label>
      <label class="flex items-start gap-2 text-sm"><input v-model="v.texts" type="checkbox" class="mt-0.5"><span><span class="font-medium">Text messages too</span><span class="block text-quiet">The reminder before arrival also goes to the phone. Needs a text message service under Settings, Connections. The provider charges for each one.</span></span></label>
      <TextField v-model="v.keepCards" label="Remove registration cards so many days after they left" inputmode="numeric" help="Use what the law of your country says." :error="form.fields.value.keepCards" />
      <FormField v-slot="x" label="House rules" help="Guests see them on the page of their stay." :error="form.fields.value.houseRules"><textarea :id="x.id" v-model="v.houseRules" class="input min-h-20" maxlength="5000" /></FormField>
    </fieldset>
    <fieldset class="space-y-4 border-t border-line pt-5">
      <legend class="sr-only">Prices and tax</legend><h2 class="font-semibold">Prices and tax</h2>
      <fieldset><legend class="mb-1.5 text-sm font-medium">Nights with the weekend price</legend><div class="flex flex-wrap gap-2"><label v-for="d in DAYS" :key="d" class="cursor-pointer rounded-md border border-line px-2.5 py-1.5 text-sm has-checked:border-brand has-checked:bg-brand/10"><input v-model="v.weekend" type="checkbox" :value="d" class="sr-only">{{ d.charAt(0) + d.slice(1, 3).toLowerCase() }}</label></div></fieldset>
      <div class="grid grid-cols-1 gap-4 sm:grid-cols-3"><TextField v-model="v.taxName" label="Tax of the town is called" maxlength="100" :error="form.fields.value.taxName" /><TextField v-model="v.taxEach" label="For one adult and night" inputmode="decimal" help="Empty for no such tax." :error="form.fields.value.taxEach" /><TextField v-model="v.taxNights" label="For at most so many nights" inputmode="numeric" :error="form.fields.value.taxNights" /></div>
      <label class="flex items-start gap-2 text-sm"><input v-model="v.taxChildren" type="checkbox" class="mt-0.5"><span class="font-medium">Children pay it too</span></label>
    </fieldset>
    <fieldset class="space-y-3 border-t border-line pt-5">
      <legend class="sr-only">Every day</legend><h2 class="font-semibold">Every day</h2>
      <label class="flex items-start gap-2 text-sm"><input v-model="v.autoClose" type="checkbox" class="mt-0.5"><span><span class="font-medium">Close the day by itself</span><span class="block text-quiet">Early in the morning, last night goes on every bill. You can also do it by hand at the front desk.</span></span></label>
      <label class="flex items-start gap-2 text-sm"><input v-model="v.inspect" type="checkbox" class="mt-0.5"><span><span class="font-medium">Somebody checks each room after cleaning</span><span class="block text-quiet">Only then can a guest check in.</span></span></label>
    </fieldset>
    <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
    <UButton type="submit" :loading="form.busy.value">Save</UButton>
  </form>
  <USkeleton v-else class="h-96 max-w-2xl rounded-xl" aria-label="Loading" />
</template>
