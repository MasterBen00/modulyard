<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { get, post } from '../../core/api'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import { useForm } from '../../core/ui/form'
import TimePicker from './TimePicker.vue'
import VisitForm, { type Form } from './VisitForm.vue'
import { nowIn, type ClassDate, type Free } from './times'

/** The customer's own booking, opened with the private link from the email. */
interface Mine { company: string; number: string; serviceName: string; isClass: boolean; when: string; people: number; state: string; price: string | null; deposit: string | null; paid: string | null; pay: string | null; payAll: string | null; pass: string | null; withPass: boolean; noMove: string | null; noCancel: string | null; mayArrive: boolean; fee: string | null; keeps: string | null; rule: string | null; form: Form | null; meeting: string | null }
const route = useRoute()
const base = `/api/open/bookings/my/${encodeURIComponent(route.params.token as string)}`
const client = useQueryClient()
const { data, error } = useQuery({ queryKey: ['open', base], queryFn: () => get<Mine>(base), retry: false })
watch(data, (d) => { if (d) document.title = `${d.serviceName}, ${d.company}` }, { immediate: true })
const form = useForm()
const moving = ref(false)
const asking = ref(false)
const told = ref('')
const states: Record<string, string> = { BOOKED: 'Booked', ARRIVED: 'You are here', DONE: 'Finished', NO_SHOW: 'Missed', CANCELLED: 'Cancelled' }
const today = nowIn(Intl.DateTimeFormat().resolvedOptions().timeZone).day
const load = (from: string) => get<Free>(`${base}/free?from=${from}`)
async function change(path: string, body: object, text: string) {
  told.value = ''
  const worked = await form.submit(async () => { client.setQueryData(['open', base], await post<Mine>(`${base}/${path}`, body)) })
  asking.value = false
  await client.invalidateQueries({ queryKey: ['bookings', 'free'] })
  if (!worked) return
  moving.value = false
  told.value = text
}
const move = (date: string, time: string) => change('move', { date, time }, 'Your booking has a new time.')
const moveClass = (s: ClassDate) => change('move', { session: s.id }, 'Your booking has a new date.')
const pay = (all: boolean) => form.submit(async () => { location.href = (await post<{ url: string }>(`${base}/pay`, { all })).url })
const back = computed(() => ({ yes: 'Thank you. We received your payment.', soon: 'Thank you. Your bank is still working on the payment, and you do not have to do anything.', no: 'The payment was not finished, so nothing was taken.' })[route.query.paid as string])
const again = ref(false)
async function sendForm(body: object) {
  await change('form', body, 'Thank you. We have your answers.')
  if (told.value) again.value = false
}
const facts = computed(() => (data.value ? [['When', data.value.when], ['People', data.value.people > 1 ? data.value.people : null], ['Price', data.value.withPass ? 'Paid with your pass' : data.value.price], ['Deposit', data.value.deposit], ['Paid', data.value.paid], ['Booking number', data.value.number]].filter((f) => f[1]) : []))
</script>

<template>
  <main class="mx-auto min-h-dvh w-full max-w-2xl px-4 py-8 sm:py-14">
    <div v-if="error" role="alert" class="panel p-6"><h1 class="text-lg font-semibold">This link does not work</h1><p class="mt-2 text-sm text-quiet">It may be an older one. Use the link in our newest email, or contact us.</p></div>
    <USkeleton v-else-if="!data" class="h-80 w-full rounded-xl" aria-label="Loading" />
    <template v-else>
      <header class="mb-6"><p class="text-sm text-quiet">{{ data.company }}</p><h1 class="text-2xl font-semibold tracking-tight break-words">{{ data.serviceName }}</h1></header>
      <p v-if="told" role="status" class="panel mb-4 flex items-center gap-2 p-4 text-sm"><UIcon name="i-lucide-circle-check" class="size-5 shrink-0 text-success" />{{ told }}</p>
      <UAlert v-if="back" role="status" class="mb-4" :color="route.query.paid === 'no' ? 'warning' : 'success'" variant="subtle" :icon="route.query.paid === 'no' ? 'i-lucide-circle-alert' : 'i-lucide-circle-check'" :title="back" />
      <section class="panel p-5 sm:p-6" aria-label="Your booking">
        <UBadge :color="data.state === 'CANCELLED' || data.state === 'NO_SHOW' ? 'neutral' : 'success'" variant="subtle" class="rounded-full">{{ states[data.state] }}</UBadge>
        <dl class="mt-4 grid grid-cols-[auto_minmax(0,1fr)] gap-x-6 gap-y-2 text-sm"><template v-for="[k, v] in facts" :key="k!"><dt class="text-quiet">{{ k }}</dt><dd class="font-medium break-words">{{ v }}</dd></template></dl>
        <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="mt-4 text-sm text-bad">{{ form.problem.value }}</p>
        <div v-if="data.pay" class="mt-5 flex flex-wrap gap-2 border-t border-line pt-5">
          <UButton icon="i-lucide-credit-card" :loading="form.busy.value" @click="pay(false)">Pay {{ data.pay }}</UButton>
          <UButton v-if="data.payAll" color="neutral" variant="outline" :disabled="form.busy.value" @click="pay(true)">Pay all, {{ data.payAll }}</UButton>
        </div>
        <div v-if="data.pass" class="mt-5 border-t border-line pt-5"><p class="text-sm">You have a pass for this: {{ data.pass }}.</p><UButton class="mt-3" color="neutral" variant="outline" icon="i-lucide-ticket" :loading="form.busy.value" @click="change('pass', {}, 'Your pass pays for this booking.')">Use my pass</UButton></div>
        <template v-if="data.state === 'BOOKED'">
          <div class="mt-5 flex flex-wrap gap-2 border-t border-line pt-5">
            <UButton v-if="data.meeting" icon="i-lucide-video" :to="data.meeting" target="_blank" external>Join the video call</UButton>
            <UButton v-if="data.mayArrive" icon="i-lucide-map-pin-check" :loading="form.busy.value" @click="change('arrive', {}, 'Thank you. We know that you are here.')">I am here</UButton>
            <UButton v-if="!data.noMove" icon="i-lucide-calendar-clock" :color="moving ? 'neutral' : 'primary'" :variant="moving ? 'outline' : 'solid'" @click="moving = !moving">{{ moving ? 'Keep this time' : 'Choose another time' }}</UButton>
            <UButton v-if="!data.noCancel" color="neutral" variant="outline" icon="i-lucide-calendar-x" @click="asking = true">Cancel booking</UButton>
          </div>
          <p v-for="no in new Set([data.noMove, data.noCancel].filter(Boolean))" :key="no!" class="mt-3 text-sm text-quiet">{{ no }}</p>
          <p v-if="data.rule" class="mt-3 text-sm text-quiet">{{ data.rule }}</p>
          <p v-if="data.fee" class="mt-3 text-sm text-quiet">You agreed to pay {{ data.fee }} if you do not come and do not cancel before.</p>
        </template>
      </section>
      <section v-if="data.form" class="panel mt-4 p-5 sm:p-6" aria-label="Before your visit">
        <h2 class="font-semibold">Before your visit</h2>
        <p v-if="data.form.sentAt && !again" class="mt-2 text-sm">You have answered our questions. <button type="button" class="link" @click="again = true">Answer them again</button></p>
        <template v-else><p class="mt-1 text-sm text-quiet">Only our team reads this.</p><VisitForm :form="data.form" :problems="form.fields.value" :busy="form.busy.value" @send="sendForm" /></template>
      </section>
      <section v-if="moving" class="panel mt-4 p-5 sm:p-6" aria-label="Another time"><TimePicker :name="base" :load="load" :start="today" :people="data.people" :is-class="data.isClass" :busy="form.busy.value" @pick="move" @session="moveClass" /></section>
    </template>
    <ModalDialog v-if="asking && data" title="Cancel this booking?" @close="asking = false">
      <p class="text-sm">{{ data.keeps ? `It is late, so we keep ${data.keeps} of your deposit.` : data.paid ? 'We give back what you paid.' : 'Your place goes to someone else.' }}</p>
      <div class="mt-5 flex flex-wrap gap-2"><UButton color="error" :loading="form.busy.value" @click="change('cancel', {}, 'Your booking is cancelled.')">Yes, cancel it</UButton><UButton color="neutral" variant="outline" @click="asking = false">Keep it</UButton></div>
    </ModalDialog>
  </main>
</template>
