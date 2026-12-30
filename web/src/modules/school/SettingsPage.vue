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
import { DAYS } from './kit'

interface Values { applyOpen: boolean; note: string | null; lessonDays: string[]; byLesson: boolean; tellAbsent: boolean; showMarks: boolean; showPlace: boolean; passPercent: string; chargeDay: number; autoCharge: boolean; autoInvoice: boolean; secondChild: string; thirdChild: string; texts: boolean }
const client = useQueryClient()
const { data, error } = useQuery({ queryKey: ['school', 'settings'], queryFn: () => get<Values>('/api/school/settings'), refetchOnWindowFocus: false })
const form = useForm()
const v = ref({ applyOpen: false, note: '', lessonDays: [] as string[], byLesson: false, tellAbsent: true, showMarks: true, showPlace: false, passPercent: '40', chargeDay: '1', autoCharge: false, autoInvoice: false, secondChild: '0', thirdChild: '0', texts: false })
const address = computed(() => `${location.origin}/apply/${me.value?.companyId}`)
watch(data, (d) => { if (d) v.value = { ...d, note: d.note ?? '', lessonDays: [...d.lessonDays], passPercent: String(Number(d.passPercent)), chargeDay: String(d.chargeDay), secondChild: String(Number(d.secondChild)), thirdChild: String(Number(d.thirdChild)) } }, { immediate: true })
const number = (s: string) => (/^\d{1,3}([.,]\d{1,2})?$/.test(s.trim()) ? s.trim().replace(',', '.') : '-1')
async function save() {
  const x = v.value
  if (!(await form.submit(() => put('/api/school/settings', { ...x, note: x.note.trim() || null, passPercent: number(x.passPercent), chargeDay: /^\d+$/.test(x.chargeDay.trim()) ? Number(x.chargeDay) : -1, secondChild: number(x.secondChild), thirdChild: number(x.thirdChild) })))) return
  toast('Saved')
  await client.invalidateQueries({ queryKey: ['school'] })
}
</script>

<template>
  <PageHeader title="School settings" note="Years, lesson times, levels, subjects, grades and fee plans have their own lists in the menu." />
  <p v-if="error" role="alert" class="text-bad">{{ error.message }}</p>
  <form v-else-if="data" class="panel max-w-2xl space-y-5 p-5 text-sm sm:p-6" novalidate @submit.prevent="save">
    <fieldset class="space-y-4"><legend class="mb-3 text-base font-semibold">Applying online</legend>
      <label class="flex items-start gap-2"><input v-model="v.applyOpen" type="checkbox" class="mt-0.5"><span><span class="font-medium">Families can apply for a place</span><span class="block text-quiet">For the levels where people can apply.</span></span></label>
      <template v-if="v.applyOpen"><p>The address: <a :href="address" target="_blank" rel="noopener" class="link break-all">{{ address }}</a></p><FormField v-slot="x" label="Words at the top of the page" :error="form.fields.value.note"><textarea :id="x.id" v-model="v.note" class="input min-h-20" maxlength="5000" /></FormField></template>
    </fieldset>
    <fieldset class="space-y-4 border-t border-line pt-5"><legend class="sr-only">Lessons and register</legend><h2 class="text-base font-semibold">Lessons and register</h2>
      <fieldset><legend class="mb-1.5 font-medium">Days with lessons</legend><div class="flex flex-wrap gap-2"><label v-for="d in DAYS" :key="d" class="cursor-pointer rounded-md border border-line px-2.5 py-1.5 has-checked:border-brand has-checked:bg-brand/10 has-focus-visible:outline-2"><input v-model="v.lessonDays" type="checkbox" :value="d" class="sr-only">{{ d.charAt(0) + d.slice(1, 3).toLowerCase() }}</label></div><p v-if="form.fields.value.lessonDays" class="mt-1.5 text-bad">{{ form.fields.value.lessonDays }}</p></fieldset>
      <fieldset class="space-y-1.5"><legend class="mb-1.5 font-medium">Teachers take the register</legend><label class="flex gap-2"><input v-model="v.byLesson" type="radio" :value="false">Once a day</label><label class="flex gap-2"><input v-model="v.byLesson" type="radio" :value="true">In every lesson</label></fieldset>
      <label class="flex items-start gap-2"><input v-model="v.tellAbsent" type="checkbox" class="mt-0.5"><span><span class="font-medium">Tell the family at once when a child is missing</span><span class="block text-quiet">One email a day, and only when they did not write to us before.</span></span></label>
      <label class="flex items-start gap-2"><input v-model="v.texts" type="checkbox" class="mt-0.5"><span><span class="font-medium">Also as a text message</span><span class="block text-quiet">When a child is missing, the family gets a text too. Needs a text message service under Settings, Connections. The provider charges for each one.</span></span></label>
    </fieldset>
    <fieldset class="space-y-4 border-t border-line pt-5"><legend class="sr-only">Marks</legend><h2 class="text-base font-semibold">Marks</h2>
      <TextField v-model="v.passPercent" label="Passed from, %" inputmode="decimal" :error="form.fields.value.passPercent" />
      <label class="flex items-start gap-2"><input v-model="v.showMarks" type="checkbox" class="mt-0.5"><span><span class="font-medium">Families see marks on their page</span><span class="block text-quiet">Only after the teacher publishes them. Report cards are always shown once they are published.</span></span></label>
      <label class="flex items-start gap-2"><input v-model="v.showPlace" type="checkbox" class="mt-0.5"><span class="font-medium">Report cards say the place in the class</span></label>
    </fieldset>
    <fieldset class="space-y-4 border-t border-line pt-5"><legend class="sr-only">Fees</legend><h2 class="text-base font-semibold">Fees</h2>
      <label class="flex items-start gap-2"><input v-model="v.autoCharge" type="checkbox" class="mt-0.5"><span><span class="font-medium">Put fees on the bills by itself</span><span class="block text-quiet">Early in the morning, for students with a fee plan and somebody who pays.</span></span></label>
      <label v-if="v.autoCharge" class="flex items-start gap-2"><input v-model="v.autoInvoice" type="checkbox" class="mt-0.5"><span><span class="font-medium">Make and post the invoice too</span><span class="block text-quiet">Turn it on when your fee plans are right. A posted invoice is corrected with a credit note.</span></span></label>
      <div class="grid grid-cols-1 gap-4 sm:grid-cols-3"><TextField v-model="v.chargeDay" label="Monthly fees on day" inputmode="numeric" help="1 to 28." :error="form.fields.value.chargeDay" /><TextField v-model="v.secondChild" label="Second child, % less" inputmode="decimal" :error="form.fields.value.secondChild" /><TextField v-model="v.thirdChild" label="Third and more, % less" inputmode="decimal" :error="form.fields.value.thirdChild" /></div>
      <p class="text-quiet">Children count together when the same person pays. The oldest pays the full fee. A student with an own discount gets the better one of the two.</p>
    </fieldset>
    <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-bad">{{ form.problem.value }}</p>
    <UButton type="submit" :loading="form.busy.value">Save</UButton>
  </form>
  <USkeleton v-else class="h-96 max-w-2xl rounded-xl" aria-label="Loading" />
</template>
