<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref, watch } from 'vue'
import { get, put } from '../../core/api'
import FormField from '../../core/ui/FormField.vue'
import PageHeader from '../../core/ui/PageHeader.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { attempt, toast } from '../../core/ui/toast'

interface Values { code: string | null; pageOn: boolean; title: string; intro: string | null; emailNote: string | null; holdMinutes: number; remindHours: number; offerHours: number; meetingUrl: string | null; textCustomers: boolean }
interface Settings { values: Values; page: string | null; companyZone: string; branches: { id: string; name: string; timeZone: string | null }[] }
const client = useQueryClient()
const { data, error } = useQuery({ queryKey: ['bookings', 'settings'], queryFn: () => get<Settings>('/api/bookings/settings'), refetchOnWindowFocus: false })
const form = useForm()
const v = ref({ pageOn: false, title: '', intro: '', emailNote: '', meetingUrl: '', textCustomers: false })
const branches = ref<Settings['branches']>([])
const numbers = ref<Record<string, string>>({})
const questions = [
  { key: 'holdMinutes', title: 'Keep a chosen time for, in minutes', about: 'While a customer fills in the details, nobody else can take it. Then it is free again by itself.' },
  { key: 'remindHours', title: 'Send a reminder, in hours before', about: 'Enter 0 to send no reminders.' },
  { key: 'offerHours', title: 'Keep a place for the waiting list for, in hours', about: 'When a place gets free, the first in line has this long to take it. Then the next one gets it.' },
] as const
watch(data, (d) => {
  if (!d) return
  v.value = { pageOn: d.values.pageOn, title: d.values.title, intro: d.values.intro ?? '', emailNote: d.values.emailNote ?? '', meetingUrl: d.values.meetingUrl ?? '', textCustomers: d.values.textCustomers }
  branches.value = d.branches.map((b) => ({ ...b }))
  numbers.value = Object.fromEntries(questions.map((q) => [q.key, String(d.values[q.key])]))
}, { immediate: true })
async function save() {
  const whole = Object.fromEntries(Object.entries(numbers.value).map(([k, n]) => [k, /^\d{1,6}$/.test(n.trim()) ? Number(n) : -1]))
  if (!(await form.submit(() => put('/api/bookings/settings', { values: { ...v.value, ...whole }, branches: branches.value })))) return
  toast('Saved')
  await client.invalidateQueries({ queryKey: ['bookings'] })
}
const copy = () => attempt(() => navigator.clipboard.writeText(data.value!.page!), 'Copied')
const widget = computed(() => { const page = data.value?.page; return page ? `<script src="${new URL(page).origin}/booking-widget.js" data-page="${page.split('/').pop()}" async></` + 'script>' : '' })
const copyWidget = () => attempt(() => navigator.clipboard.writeText(widget.value), 'Copied')
const zones = Intl.supportedValuesOf('timeZone')
</script>

<template>
  <PageHeader title="Booking settings" />
  <p v-if="error" role="alert" class="text-bad">{{ error.message }}</p>
  <form v-else-if="data" class="max-w-2xl space-y-6" novalidate @submit.prevent="save">
    <section class="panel space-y-5 p-5 sm:p-6" aria-label="Online booking page">
      <h2 class="font-semibold">Online booking page</h2>
      <label class="flex items-start gap-2.5 text-sm"><input v-model="v.pageOn" type="checkbox" class="mt-0.5" /><span><span class="font-medium">Customers can book online</span><span class="block text-quiet">The page shows every service that is marked as online, with its free times.</span></span></label>
      <div v-if="data.page && data.values.pageOn" class="flex flex-wrap gap-2"><input class="input min-w-0 flex-1 basis-56" readonly :value="data.page" aria-label="Address of the booking page" @focus="($event.target as HTMLInputElement).select()" /><UButton color="neutral" variant="outline" icon="i-lucide-copy" @click="copy">Copy</UButton><UButton color="neutral" variant="outline" icon="i-lucide-external-link" external :to="data.page" target="_blank">Open</UButton></div>
      <div v-if="data.page && data.values.pageOn" class="text-sm"><p class="font-medium">On your own website</p><p class="mb-2 text-quiet">Put this line where customers should book.</p><div class="flex flex-wrap gap-2"><input class="input min-w-0 flex-1 basis-56 font-mono text-xs" readonly :value="widget" aria-label="Line for your website" @focus="($event.target as HTMLInputElement).select()" /><UButton color="neutral" variant="outline" icon="i-lucide-copy" @click="copyWidget">Copy</UButton></div></div>
      <TextField v-model="v.title" label="Heading" required maxlength="200" :error="form.fields.value.title" />
      <FormField v-slot="x" label="Text under the heading" :error="form.fields.value.intro"><textarea :id="x.id" v-model="v.intro" class="input min-h-20" maxlength="5000" /></FormField>
      <FormField v-slot="x" label="Text in every confirmation and reminder" help="Such as how to find you and how to pay the deposit." :error="form.fields.value.emailNote"><textarea :id="x.id" v-model="v.emailNote" class="input min-h-20" maxlength="5000" :aria-describedby="x.describedby" /></FormField>
    </section>
    <section class="panel space-y-5 p-5 sm:p-6" aria-label="Times">
      <h2 class="font-semibold">Times</h2>
      <FormField v-for="q in questions" :key="q.key" v-slot="x" :label="q.title" :help="q.about" :error="form.fields.value[q.key]"><input :id="x.id" v-model="numbers[q.key]" class="input max-w-24 text-right tabular-nums" inputmode="numeric" :aria-invalid="x.invalid" :aria-describedby="x.describedby" /></FormField>
      <label class="flex items-start gap-2.5 text-sm"><input v-model="v.textCustomers" type="checkbox" class="mt-0.5" /><span><span class="font-medium">Also send reminders, new times and cancellations as text messages</span><span class="block text-quiet">For customers with a phone number. Connect an SMS service under Settings, Connections first. The service charges you for each message.</span></span></label>
    </section>
    <section class="panel space-y-5 p-5 sm:p-6" aria-label="Video calls">
      <h2 class="font-semibold">Video calls</h2>
      <TextField v-model="v.meetingUrl" label="Address of your meeting server" placeholder="https://meet.example.com/" maxlength="300" help="Such as your own Jitsi Meet. Each booking of a service that is held as a video call gets a room there, and the link is in the emails. Everyone with the link can enter the room." :error="form.fields.value.meetingUrl" />
    </section>
    <section v-if="branches.length" class="panel space-y-5 p-5 sm:p-6" aria-label="Time zones of branches">
      <div><h2 class="font-semibold">Time zones of branches</h2><p class="mt-1 text-sm text-quiet">Only for a branch in another time zone. Empty means the company's own, {{ data.companyZone }}.</p></div>
      <TextField v-for="b in branches" :key="b.id" :model-value="b.timeZone ?? ''" :label="b.name" list="booking-zones" :placeholder="data.companyZone" autocomplete="off" class="max-w-72" :error="form.fields.value[`zone.${b.id}`]" @update:model-value="b.timeZone = $event || null" />
      <datalist id="booking-zones"><option v-for="z in zones" :key="z" :value="z" /></datalist>
    </section>
    <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
    <UButton type="submit" :loading="form.busy.value">Save</UButton>
  </form>
  <USkeleton v-else class="h-96 max-w-2xl rounded-xl" aria-label="Loading" />
</template>
