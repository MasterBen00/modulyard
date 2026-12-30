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

interface Values { online: boolean; menuOnline: boolean; note: string | null; mostOnline: number; noticeMinutes: number; windowDays: number; lateMinutes: number; depositFrom: number | null; depositEach: string | null; cancelHours: number; remind: boolean; askFeedback: boolean; texts: boolean }
const client = useQueryClient()
const { data, error } = useQuery({ queryKey: ['restaurant', 'settings'], queryFn: () => get<Values>('/api/restaurant/settings'), refetchOnWindowFocus: false })
const form = useForm()
const v = ref({ online: false, menuOnline: false, note: '', mostOnline: '8', noticeMinutes: '60', windowDays: '60', lateMinutes: '15', depositFrom: '', depositEach: '', cancelHours: '24', remind: true, askFeedback: true, texts: false })
const address = computed(() => `${location.origin}/table/${me.value?.companyId}`)
watch(data, (d) => {
  if (d) v.value = { ...d, note: d.note ?? '', mostOnline: String(d.mostOnline), noticeMinutes: String(d.noticeMinutes), windowDays: String(d.windowDays), lateMinutes: String(d.lateMinutes), cancelHours: String(d.cancelHours), depositFrom: d.depositFrom === null ? '' : String(d.depositFrom), depositEach: d.depositEach === null ? '' : String(Number(d.depositEach)) }
}, { immediate: true })
const whole = (s: string) => (/^\d{1,6}$/.test(s.trim()) ? Number(s) : -1)
async function save() {
  const x = v.value
  if (!(await form.submit(() => put('/api/restaurant/settings', { ...x, mostOnline: whole(x.mostOnline), noticeMinutes: whole(x.noticeMinutes), windowDays: whole(x.windowDays), lateMinutes: whole(x.lateMinutes), cancelHours: whole(x.cancelHours), depositFrom: x.depositFrom.trim() ? whole(x.depositFrom) : null, depositEach: x.depositEach.trim() || null })))) return
  toast('Saved')
  await client.invalidateQueries({ queryKey: ['restaurant'] })
}
</script>

<template>
  <PageHeader title="Restaurant settings" note="Opening times, tables that go together and closed days have their own lists in the menu." />
  <p v-if="error" role="alert" class="text-bad">{{ error.message }}</p>
  <form v-else-if="data" class="panel max-w-2xl space-y-5 p-5 sm:p-6" novalidate @submit.prevent="save">
    <fieldset class="space-y-4">
      <legend class="mb-3 font-semibold">Online</legend>
      <label class="flex items-start gap-2 text-sm"><input v-model="v.online" type="checkbox" class="mt-0.5"><span><span class="font-medium">Guests can book a table online</span><span class="block text-quiet">They only see times when a table is free and the kitchen has room.</span></span></label>
      <label class="flex items-start gap-2 text-sm"><input v-model="v.menuOnline" type="checkbox" class="mt-0.5"><span><span class="font-medium">Show the menu with its allergens</span><span class="block text-quiet">Every dish with "On the online menu", with its price.</span></span></label>
      <template v-if="v.online || v.menuOnline">
        <p class="text-sm">The address: <a :href="v.online ? address : `${address}/menu`" target="_blank" rel="noopener" class="link break-all">{{ v.online ? address : `${address}/menu` }}</a></p>
        <FormField v-slot="x" label="Words at the top of the page" :error="form.fields.value.note"><textarea :id="x.id" v-model="v.note" class="input min-h-20" maxlength="2000" /></FormField>
      </template>
      <div class="grid grid-cols-1 gap-4 sm:grid-cols-3">
        <TextField v-model="v.mostOnline" label="Largest party online" inputmode="numeric" :error="form.fields.value.mostOnline" />
        <TextField v-model="v.noticeMinutes" label="Latest, minutes before" inputmode="numeric" :error="form.fields.value.noticeMinutes" />
        <TextField v-model="v.windowDays" label="Days ahead" inputmode="numeric" :error="form.fields.value.windowDays" />
      </div>
    </fieldset>
    <fieldset class="space-y-4 border-t border-line pt-5">
      <legend class="sr-only">Deposits</legend>
      <h2 class="font-semibold">Deposits</h2>
      <div class="grid grid-cols-1 gap-4 sm:grid-cols-2">
        <TextField v-model="v.depositFrom" label="Ask for one from so many people" inputmode="numeric" help="Empty for no deposits." :error="form.fields.value.depositFrom" />
        <TextField v-model="v.depositEach" label="For each person" inputmode="decimal" :error="form.fields.value.depositEach" />
        <TextField v-model="v.cancelHours" label="Free to cancel until, hours before" inputmode="numeric" help="Later than this, you may keep the deposit." :error="form.fields.value.cancelHours" />
        <TextField v-model="v.lateMinutes" label="Late after, minutes" inputmode="numeric" :error="form.fields.value.lateMinutes" />
      </div>
    </fieldset>
    <fieldset class="space-y-3 border-t border-line pt-5">
      <legend class="sr-only">Emails</legend>
      <label class="flex items-start gap-2 text-sm"><input v-model="v.remind" type="checkbox" class="mt-0.5"><span><span class="font-medium">Remind guests the day before</span><span class="block text-quiet">They can confirm or cancel with one click, so fewer tables stay empty.</span></span></label>
      <label class="flex items-start gap-2 text-sm"><input v-model="v.texts" type="checkbox" class="mt-0.5"><span><span class="font-medium">Text messages too</span><span class="block text-quiet">The reminder, and one when the table of a waiting guest is ready. Needs a text message service under Settings, Connections. The provider charges for each one.</span></span></label>
      <label class="flex items-start gap-2 text-sm"><input v-model="v.askFeedback" type="checkbox" class="mt-0.5"><span class="font-medium">Ask how it was after the visit</span></label>
    </fieldset>
    <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
    <UButton type="submit" :loading="form.busy.value">Save</UButton>
  </form>
  <USkeleton v-else class="h-96 max-w-2xl rounded-xl" aria-label="Loading" />
</template>
