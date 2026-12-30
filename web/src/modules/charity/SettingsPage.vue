<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { ref, watch } from 'vue'
import { get, put } from '../../core/api'
import FormField from '../../core/ui/FormField.vue'
import PageHeader from '../../core/ui/PageHeader.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'
import { amountOf, type Named } from './kit'
import { copy } from './side'

interface Values { pageOpen: boolean; note: string | null; howToPay: string | null; amounts: number[]; accountId: string | null; thanks: string | null; callFrom: string | null; remind: boolean; taxPercent: string | null; taxText: string | null; twoPeople: boolean; helpOpen: boolean; volunteersOpen: boolean }
const client = useQueryClient()
const { data, error } = useQuery({ queryKey: ['charity', 'settings'], queryFn: () => get<{ values: Values; give: string; shifts: string; help: string; accounts: Named[] }>('/api/charity/settings'), refetchOnWindowFocus: false })
const form = useForm()
const v = ref({ pageOpen: false, note: '', howToPay: '', amounts: '', accountId: '', thanks: '', callFrom: '', remind: true, taxPercent: '', taxText: '', twoPeople: true, helpOpen: false, volunteersOpen: false })
watch(data, (d) => { if (d) { const x = d.values; v.value = { ...x, note: x.note ?? '', howToPay: x.howToPay ?? '', amounts: x.amounts.join(', '), accountId: x.accountId ?? '', thanks: x.thanks ?? '', callFrom: x.callFrom ?? '', taxPercent: x.taxPercent ?? '', taxText: x.taxText ?? '' } } }, { immediate: true })
const said = (s: string) => s.trim() || null
// Something that is no number is sent as -1, so the server says what is wrong with it.
const number = (s: string) => (s.trim() ? (amountOf(s) ?? -1) : null)
async function save() {
  const x = v.value
  if (!(await form.submit(() => put('/api/charity/settings', { ...x, note: said(x.note), howToPay: said(x.howToPay), amounts: x.amounts.split(/[\s,;]+/).filter(Boolean).map((a) => (/^\d{1,8}$/.test(a) ? Number(a) : -1)), accountId: x.accountId || null, thanks: said(x.thanks), callFrom: number(x.callFrom), taxPercent: number(x.taxPercent), taxText: said(x.taxText) })))) return
  toast('Saved')
  await client.invalidateQueries({ queryKey: ['charity'] })
}
</script>

<template>
  <PageHeader title="Charity settings" />
  <p v-if="error" role="alert" class="text-bad">{{ error.message }}</p>
  <form v-else-if="data" class="panel max-w-2xl space-y-5 p-5 text-sm sm:p-6" novalidate @submit.prevent="save">
    <fieldset class="space-y-4"><legend class="mb-3 text-base font-semibold">Our page for giving</legend><label class="flex items-start gap-2"><input v-model="v.pageOpen" type="checkbox" class="mt-0.5"><span>Show it<span class="block text-quiet">With all open appeals, and gifts for whatever is needed most.</span></span></label><p v-if="data.values.pageOpen" class="flex flex-wrap gap-x-4 gap-y-1"><a :href="data.give" target="_blank" rel="noopener" class="link">Open it</a><button type="button" class="link" @click="copy(data.give)">Copy the address</button></p>
      <FormField v-slot="x" label="A few words at the top" :error="form.fields.value.note"><textarea :id="x.id" v-model="v.note" class="input min-h-24" maxlength="4000" /></FormField>
      <TextField v-model="v.amounts" label="Amounts to choose from" help="Such as 10, 25, 50. People can always give another amount." :error="form.fields.value.amounts" />
      <FormField v-slot="x" label="How to give by bank" :error="form.fields.value.howToPay" help="Shown to everybody who does not pay by card. Leave it empty to take only cards."><textarea :id="x.id" v-model="v.howToPay" class="input min-h-24" maxlength="2000" /></FormField></fieldset>
    <fieldset class="space-y-4 border-t border-line pt-5"><legend class="sr-only">Thank you</legend><h2 class="text-base font-semibold">Thank you</h2><FormField v-slot="x" label="Our words in each thank-you mail" :error="form.fields.value.thanks"><textarea :id="x.id" v-model="v.thanks" class="input min-h-24" maxlength="2000" /></FormField><TextField v-model="v.callFrom" label="Call or write ourselves from this amount" inputmode="decimal" help="The receipt still goes out. The gift stays on your list until somebody says thank you." :error="form.fields.value.callFrom" /><label class="flex items-center gap-2"><input v-model="v.remind" type="checkbox">Remind once when a promised gift does not come</label></fieldset>
    <fieldset class="space-y-4 border-t border-line pt-5"><legend class="sr-only">Money</legend><h2 class="text-base font-semibold">Money</h2><FormField v-slot="x" label="Usual account for gifts" :error="form.fields.value.accountId"><select :id="x.id" v-model="v.accountId" class="input"><option value="">Choose each time</option><option v-for="a in data.accounts" :key="a.id" :value="a.id">{{ a.name }}</option></select></FormField><label class="flex items-start gap-2"><input v-model="v.twoPeople" type="checkbox" class="mt-0.5"><span>Two people for each help<span class="block text-quiet">Whoever writes a request down cannot also agree to it.</span></span></label></fieldset>
    <fieldset class="space-y-4 border-t border-line pt-5"><legend class="sr-only">Tax back on gifts</legend><h2 class="text-base font-semibold">Tax back on gifts</h2><p class="text-quiet">Only for countries where the tax office adds something to gifts. Ask your tax office for the percent and the words.</p><TextField v-model="v.taxPercent" label="Percent of the gift" inputmode="decimal" :error="form.fields.value.taxPercent" /><FormField v-slot="x" label="What givers agree to" :error="form.fields.value.taxText"><textarea :id="x.id" v-model="v.taxText" class="input min-h-24" maxlength="2000" /></FormField></fieldset>
    <fieldset class="space-y-3 border-t border-line pt-5"><legend class="sr-only">More pages</legend><h2 class="text-base font-semibold">More pages</h2><label class="flex items-start gap-2"><input v-model="v.volunteersOpen" type="checkbox" class="mt-0.5"><span>Volunteers can sign up and choose when they help<span v-if="data.values.volunteersOpen" class="mt-1 flex flex-wrap gap-x-4"><a :href="data.shifts" target="_blank" rel="noopener" class="link">Open it</a><button type="button" class="link" @click="copy(data.shifts)">Copy the address</button></span></span></label><label class="flex items-start gap-2"><input v-model="v.helpOpen" type="checkbox" class="mt-0.5"><span>People can ask for help<span v-if="data.values.helpOpen" class="mt-1 flex flex-wrap gap-x-4"><a :href="data.help" target="_blank" rel="noopener" class="link">Open it</a><button type="button" class="link" @click="copy(data.help)">Copy the address</button></span></span></label></fieldset>
    <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-bad">{{ form.problem.value }}</p>
    <UButton type="submit" :loading="form.busy.value">Save</UButton>
  </form>
</template>
