<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { useRouter } from 'vue-router'
import { get, post } from '../../core/api'
import { formatDate, formatMoment, formatMoney } from '../../core/format'
import type { Rec, RecordType } from '../../core/records/types'
import { can } from '../../core/session'
import { attempt, toast } from '../../core/ui/toast'
import CancelDialog from './CancelDialog.vue'
import MoveDialog from './MoveDialog.vue'
import PayDialog from './PayDialog.vue'
import RepeatDialog from './RepeatDialog.vue'
import { useRefresh, type Money } from './times'

const props = defineProps<{ type: RecordType; record: Rec }>()
const router = useRouter()
const refresh = useRefresh()
const v = computed(() => props.record.values as Record<string, string>)
const lines = computed(() => (props.record.values.resources ?? []) as { resourceId: string; resourceIdLabel?: string }[])
const open = computed(() => !props.record.archived && ['BOOKED', 'ARRIVED'].includes(v.value.state!))
const { data: money } = useQuery({ queryKey: computed(() => ['bookings', 'money', props.record.id, props.record.version]), queryFn: () => get<Money>(`/api/bookings/${props.record.id}/money`) })
const { data: resources } = useQuery({ queryKey: ['bookings', 'resources'], queryFn: () => get<{ id: string; label: string }[]>('/api/records/bookings.resource/options?search='), enabled: computed(() => can('bookings.resource.view')) })
const choices = computed(() => { const all = (resources.value ?? []).map((r) => ({ id: r.id, name: r.label })); return [...all, ...lines.value.filter((l) => !all.some((a) => a.id === l.resourceId)).map((l) => ({ id: l.resourceId, name: l.resourceIdLabel ?? 'The same' }))] })
const dialog = ref<'' | 'move' | 'cancel' | 'repeat' | 'pay' | 'back'>('')
const moving = computed(() => ({ type: 'booking' as const, id: props.record.id, version: props.record.version, title: v.value.number!, service: v.value.serviceId!, minutes: Number(v.value.minutes), date: v.value.date!, time: v.value.time!, resource: lines.value[0]?.resourceId ?? '', from: lines.value[0]?.resourceId ?? '' }))
const link = ref('')
const busy = ref(false)
async function makeLink(send: boolean) {
  busy.value = true
  await attempt(async () => { link.value = (await post<{ url: string }>(`/api/bookings/${props.record.id}/link?send=${send}`)).url }, send ? 'Sent' : undefined)
  busy.value = false
}
const copy = () => attempt(() => navigator.clipboard.writeText(link.value), 'Copied')
async function bill() {
  busy.value = true
  if (await attempt(async () => {
    const { id } = await post<{ id: string }>(`/api/bookings/${props.record.id}/invoice`)
    await refresh()
    if (can('accounting.invoice.view')) await router.push(`/r/accounting.invoice/${id}`)
    else toast('Invoice started')
  })) { /* The invoice is open now. */ }
  busy.value = false
}
interface Filled { asked: boolean; filled: { name: string; at: string; answers: { question: string; answer: string | null }[]; agreement: string | null } | null }
const { data: visit } = useQuery({ queryKey: computed(() => ['bookings', 'form', props.record.id, props.record.version]), queryFn: () => get<Filled>(`/api/bookings/${props.record.id}/form`) })
const { data: others } = useQuery({ queryKey: computed(() => ['bookings', 'same-visit', props.record.id, props.record.version]), queryFn: () => get<{ id: string; number: string; service: string; time: string; state: string }[]>(`/api/bookings/${props.record.id}/visit`), enabled: computed(() => !!v.value.visit) })
const pay = computed(() => can('bookings.payments.record') && !props.record.archived)
</script>

<template>
  <section v-if="open && type.canEdit" class="panel p-4 text-sm" aria-label="Change this booking">
    <UButton v-if="v.meetingLink" class="mb-2 w-full justify-center" icon="i-lucide-video" :to="String(v.meetingLink)" target="_blank" external>Join the video call</UButton>
    <div class="grid grid-cols-2 gap-2">
      <UButton v-if="!v.sessionId" color="neutral" variant="outline" icon="i-lucide-calendar-clock" class="justify-center" @click="dialog = 'move'">Move</UButton>
      <UButton v-if="type.canCreate && !v.sessionId" color="neutral" variant="outline" icon="i-lucide-repeat" class="justify-center" @click="dialog = 'repeat'">Repeat</UButton>
      <UButton color="neutral" variant="outline" icon="i-lucide-calendar-x" class="justify-center" @click="dialog = 'cancel'">Cancel, with reason</UButton>
      <UButton color="neutral" variant="outline" icon="i-lucide-calendar-days" class="justify-center" :to="`/bookings/calendar?day=${v.date}`">Calendar</UButton>
    </div>
  </section>
  <section v-if="others?.length" class="panel p-4 text-sm" aria-label="Same visit">
    <h2 class="font-semibold">Same visit, {{ v.visit }}</h2>
    <ul class="mt-2 space-y-1"><li v-for="o in others" :key="o.id" class="flex justify-between gap-3"><RouterLink :to="`/r/bookings.booking/${o.id}`" class="link min-w-0 break-words">{{ o.service }}</RouterLink><span class="shrink-0 tabular-nums" :class="o.state === 'CANCELLED' && 'line-through'">{{ o.time }}</span></li></ul>
    <p class="mt-2 text-quiet">Moving or cancelling this one leaves the others as they are.</p>
  </section>
  <section v-if="money" class="panel p-4 text-sm" aria-label="Money">
    <h2 class="font-semibold">Money</h2>
    <dl class="mt-3 space-y-1.5 tabular-nums">
      <div class="flex justify-between gap-3"><dt class="text-quiet">Price, with tax</dt><dd>{{ formatMoney(money.price) }}</dd></div>
      <div v-if="Number(money.deposit)" class="flex justify-between gap-3"><dt class="text-quiet">Deposit</dt><dd>{{ formatMoney(money.deposit) }}</dd></div>
      <div v-if="Number(money.depositDue)" class="flex justify-between gap-3"><dt class="text-quiet">Deposit still due</dt><dd>{{ formatMoney(money.depositDue) }}</dd></div>
      <div v-if="Number(money.kept)" class="flex justify-between gap-3"><dt class="text-quiet">We keep</dt><dd>{{ formatMoney(money.kept) }}</dd></div>
      <div class="flex justify-between gap-3"><dt class="text-quiet">Paid</dt><dd>{{ formatMoney(money.paid) }}</dd></div>
      <div v-if="Number(money.left)" class="flex justify-between gap-3 font-medium"><dt>Left to pay</dt><dd>{{ formatMoney(money.left) }}</dd></div>
      <div v-if="Number(money.giveBack)" class="flex justify-between gap-3 font-medium"><dt>To give back</dt><dd>{{ formatMoney(money.giveBack) }}</dd></div>
      <div v-if="money.consent && Number(money.consent.agreedFee)" class="flex justify-between gap-3">
        <dt class="text-quiet">Agreed no-show fee</dt>
        <dd class="text-right">{{ formatMoney(money.consent.agreedFee) }}<span class="block text-quiet">{{ money.consent.waivedAt ? `Waived ${formatMoment(money.consent.waivedAt)}` : formatMoment(money.consent.agreedAt) }}</span></dd>
      </div>
    </dl>
    <ul v-if="money.payments.length" class="mt-3 divide-y divide-line border-t border-line">
      <li v-for="p in money.payments" :key="p.id" class="flex justify-between gap-3 py-2"><span class="min-w-0"><component :is="can('accounting.receipt.view') ? 'RouterLink' : 'span'" :to="`/r/accounting.receipt/${p.id}`" :class="can('accounting.receipt.view') && 'link'">{{ p.number }}</component><span class="block text-quiet">{{ p.refund ? 'Refund' : 'Payment' }}, {{ formatDate(p.date) }}, {{ p.account }}{{ p.state === 'POSTED' ? '' : ' (cancelled)' }}</span></span><span class="tabular-nums">{{ p.refund ? '−' : '' }}{{ formatMoney(p.amount) }}</span></li>
    </ul>
    <p v-if="money.invoice" class="mt-3 border-t border-line pt-3">Invoice <component :is="can('accounting.invoice.view') ? 'RouterLink' : 'span'" :to="`/r/accounting.invoice/${money.invoice.id}`" :class="can('accounting.invoice.view') && 'link'">{{ money.invoice.number ?? 'draft' }}</component><span class="text-quiet">, {{ money.invoice.state === 'DRAFT' ? 'not posted yet' : Number(money.invoice.balance) ? `${formatMoney(money.invoice.balance)} open` : 'paid' }}</span></p>
    <div class="mt-3 flex flex-wrap gap-2">
      <UButton v-if="pay && Number(money.left)" color="neutral" variant="outline" icon="i-lucide-banknote" @click="dialog = 'pay'">Record payment</UButton>
      <UButton v-if="pay && Number(money.paid) && (Number(money.giveBack) || !money.invoice)" color="neutral" variant="outline" icon="i-lucide-undo-2" @click="dialog = 'back'">Record refund</UButton>
      <UButton v-if="can('bookings.invoices.create') && money.billable" color="neutral" variant="outline" icon="i-lucide-receipt-text" :loading="busy" @click="bill">Make invoice</UButton>
    </div>
  </section>
  <section v-if="visit && (visit.asked || visit.filled)" class="panel p-4 text-sm" aria-label="Before the visit">
    <h2 class="font-semibold">Before the visit</h2>
    <p v-if="!visit.filled" class="mt-2 text-quiet">The customer has not answered the questions yet. They find them behind their private link.</p>
    <template v-else>
      <dl class="mt-2 space-y-2"><div v-for="(a, i) in visit.filled.answers" :key="i"><dt class="text-quiet">{{ a.question }}</dt><dd class="whitespace-pre-line break-words">{{ a.answer ?? 'No answer' }}</dd></div></dl>
      <details v-if="visit.filled.agreement" class="mt-3"><summary class="cursor-pointer font-medium">Agreed to this</summary><p class="mt-1 whitespace-pre-line break-words">{{ visit.filled.agreement }}</p></details>
      <p class="mt-3 text-quiet">{{ visit.filled.name }}, {{ formatMoment(visit.filled.at) }}</p>
    </template>
  </section>
  <section v-if="open && type.canEdit" class="panel space-y-3 p-4 text-sm" aria-label="Private link">
    <h2 class="font-semibold">Private link</h2>
    <p class="text-quiet">The customer can move or cancel the booking with it, within your rules. It is in the confirmation email. Only the customer should have it.</p>
    <div v-if="link" class="flex gap-2"><input class="input min-w-0" readonly :value="link" aria-label="Private link" @focus="($event.target as HTMLInputElement).select()" /><UButton color="neutral" variant="outline" icon="i-lucide-copy" @click="copy">Copy</UButton></div>
    <div class="flex flex-wrap gap-2"><UButton v-if="!link" color="neutral" variant="outline" icon="i-lucide-link" :loading="busy" @click="makeLink(false)">Show a link</UButton><UButton color="neutral" variant="outline" icon="i-lucide-send" :loading="busy" @click="makeLink(true)">Email it again</UButton></div>
  </section>
  <MoveDialog v-if="dialog === 'move'" :moving :resources="choices" @close="dialog = ''" />
  <CancelDialog v-if="dialog === 'cancel'" :id="record.id" :title="v.number!" @close="dialog = ''" />
  <RepeatDialog v-if="dialog === 'repeat'" :id="record.id" type="booking" @close="dialog = ''" />
  <PayDialog v-if="money && (dialog === 'pay' || dialog === 'back')" :id="record.id" :money :back="dialog === 'back'" @close="dialog = ''" />
</template>
