<script setup lang="ts">
import { keepPreviousData, useQuery } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { useRouter } from 'vue-router'
import { get, post } from '../../core/api'
import { formatDate, formatMoment, formatMoney } from '../../core/format'
import { newWith, type Rec, type RecordType } from '../../core/records/types'
import { can } from '../../core/session'
import { attempt, toast } from '../../core/ui/toast'
import HandDialog from './HandDialog.vue'
import MoneyDialog, { type Kind } from './MoneyDialog.vue'
import BuyDialog from './BuyDialog.vue'
import ComparePhotos from './ComparePhotos.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import RecoveryPanel from './RecoveryPanel.vue'
import SwapDialog from './SwapDialog.vue'
import UntilDialog from './UntilDialog.vue'
import { useRefresh, type Charge, type Line, type Money, type View } from './kit'

/** What happens at the counter: papers, signing, handing over, taking back, and the money. */
const props = defineProps<{ type: RecordType; record: Rec }>()
const router = useRouter()
const refresh = useRefresh()
const v = computed(() => props.record.values as Record<string, string>)
const key = computed(() => [props.record.id, props.record.version])
// The old answer stays while the new one loads. Otherwise an open dialog would vanish and come back.
const { data: view, error } = useQuery({ queryKey: computed(() => ['rental', 'view', ...key.value]), queryFn: () => get<View>(`/api/rental/contracts/${props.record.id}`), placeholderData: keepPreviousData })
const { data: money } = useQuery({ queryKey: computed(() => ['rental', 'money', ...key.value]), queryFn: () => get<Money>(`/api/rental/contracts/${props.record.id}/money`), placeholderData: keepPreviousData })
const dialog = ref<'' | 'out' | 'back' | 'until' | 'photos'>('')
const both = computed(() => ['OUT', 'BACK'].every((kind) => view.value?.handovers.some((h) => h.kind === kind && h.pictures.some((p) => p.kind === 'PHOTO'))))
const paying = ref<Kind | null>(null)
const undoing = ref<Charge | null>(null)
const swapping = ref<Line | null>(null)
const buying = ref<Line | null>(null)
const open = ref<string | null>(null)
const busy = ref(false)
const state = computed(() => v.value.state!)
const live = computed(() => ['WAITING', 'RESERVED', 'OUT'].includes(state.value))
const isOpen = computed(() => !['CLOSED', 'CANCELLED', 'QUOTE'].includes(state.value))
const lineState = (l: Line) => (l.back ? `Back ${formatMoment(l.back)}` : l.out ? `Out since ${formatMoment(l.out)}` : '')
const kinds = { OUT: 'Handed over', BACK: 'Returned', SWAP: 'Swapped' }
const depositWords: Record<string, string> = { RECEIVED: 'Received', RETURNED: 'Given back', KEPT: 'Kept' }
const mayUndo = (c: Charge) => view.value?.canCharge && state.value !== 'CLOSED' && ['LATE', 'METER', 'FUEL', 'SWAP', 'OTHER'].includes(c.kind) && !c.undoes && !money.value!.charges.some((x) => x.undoes === c.id)
async function bill() {
  busy.value = true
  await attempt(async () => {
    const { id } = await post<{ id: string | null }>(`/api/rental/contracts/${props.record.id}/invoice`)
    await refresh()
    if (id && can('accounting.invoice.view')) await router.push(`/r/accounting.invoice/${id}`)
    else toast(id ? 'Invoice started' : 'Nothing is left to invoice')
  })
  busy.value = false
}
</script>

<template>
  <p v-if="error" role="alert" class="panel p-4 text-sm text-bad">{{ error.message }}</p>
  <section v-if="view" class="panel p-4 text-sm" aria-label="At the counter">
    <h2 class="font-semibold">At the counter</h2>
    <p v-if="view.late" class="mt-2 flex items-center gap-1.5 font-medium text-bad"><UIcon name="i-lucide-alarm-clock" class="size-4" />Not back in time</p>
    <p v-if="view.missing.length" class="mt-2 text-quiet">Papers still needed: <span class="text-ink">{{ view.missing.join(', ') }}</span>. <RouterLink v-if="can('rental.customer_document.create')" class="link" :to="{ path: '/r/rental.customer_document/new', query: { with: JSON.stringify({ values: { contactId: v.contactId }, labels: { contactId: record.labels[v.contactId!] ?? '' } }) } }">Add one</RouterLink></p>
    <p v-if="view.signer" class="mt-2 text-quiet">Signed by {{ view.signer }}. Prices and rules stay as they are.</p>
    <ul class="mt-3 divide-y divide-line border-y border-line">
      <li v-for="l in view.lines" :key="l.id" class="flex items-center justify-between gap-3 py-2" :class="l.free && 'pl-4'">
        <span class="min-w-0"><RouterLink v-if="l.unit" class="link" :to="`/r/rental.unit/${l.unit}`">{{ l.text }}</RouterLink><template v-else>{{ l.text }}</template><span v-if="lineState(l)" class="block text-xs text-quiet">{{ lineState(l) }}</span></span>
        <button v-if="view.canCharge && l.buy && l.out && !l.back" type="button" class="link shrink-0" :aria-label="`The customer keeps ${l.text}`" @click="buying = l">Keep it</button>
        <button v-if="view.canWork && live && l.unit && !l.back" type="button" class="link shrink-0" :aria-label="`Swap ${l.text}`" @click="swapping = l">Swap</button>
      </li>
    </ul>
    <div class="mt-3 flex flex-wrap gap-2">
      <UButton v-if="view.canWork && state === 'RESERVED'" icon="i-lucide-hand-helping" @click="dialog = 'out'">Hand over</UButton>
      <UButton v-if="view.canWork && state === 'OUT'" icon="i-lucide-undo-2" @click="dialog = 'back'">Take back</UButton>
      <UButton v-if="type.canEdit && live && !record.archived" color="neutral" variant="outline" icon="i-lucide-calendar-clock" @click="dialog = 'until'">Change the end</UButton>
      <UButton v-if="can('rental.operator_job.create') && !['CLOSED', 'CANCELLED'].includes(state) && !record.archived" color="neutral" variant="outline" icon="i-lucide-hard-hat" :to="newWith('rental.operator_job', { contractId: record.id, startsOn: record.values.startDate, endsOn: record.values.endDate }, { contractId: String(record.values.number) })">Add an operator</UButton>
      <UButton color="neutral" variant="outline" icon="i-lucide-file-text" :href="`/api/rental/contracts/${record.id}/paper`" target="_blank" external>{{ view.signer ? 'Signed contract' : 'Print' }}</UButton>
    </div>
    <ul v-if="view.handovers.length" class="mt-4 space-y-3">
      <li v-for="h in view.handovers" :key="h.id">
        <p><RouterLink class="link" :to="`/r/rental.handover/${h.id}`">{{ kinds[h.kind] }}</RouterLink> <span class="text-quiet">{{ formatMoment(h.at) }}{{ h.person ? `, ${h.person}` : '' }}</span></p>
        <div v-if="h.pictures.length" class="mt-1.5 flex flex-wrap gap-2"><a v-for="p in h.pictures" :key="p.id" :href="`/api/rental/pictures/${p.id}`" target="_blank" rel="noopener"><img :src="`/api/rental/pictures/${p.id}`" :alt="p.kind === 'SIGNATURE' ? 'Signature' : `Photo${p.about ? ` of ${p.about}` : ''}`" loading="lazy" class="size-16 rounded-lg border border-edge bg-white" :class="p.kind === 'SIGNATURE' ? 'object-contain' : 'object-cover'" /></a></div>
      </li>
    </ul>
    <UButton v-if="both" class="mt-3" color="neutral" variant="outline" icon="i-lucide-columns-2" @click="dialog = 'photos'">Compare photos</UButton>
    <ModalDialog v-if="dialog === 'photos'" title="Before and after" wide @close="dialog = ''"><ComparePhotos :handovers="view.handovers" /></ModalDialog>
    <div v-if="view.damages.length" class="mt-4"><h3 class="font-medium">Damage</h3><ul class="mt-1 space-y-1"><li v-for="d in view.damages" :key="d.id" class="flex justify-between gap-3"><RouterLink class="link" :to="`/r/rental.damage/${d.id}`">{{ d.name }}</RouterLink><span class="shrink-0 text-quiet">{{ d.state === 'OPEN' ? 'To decide' : d.state === 'CHARGED' ? formatMoney(d.amount) : 'Dropped' }}</span></li></ul></div>
  </section>

  <RecoveryPanel :record :editable="type.canEdit" />

  <section v-if="money && view" class="panel p-4 text-sm" aria-label="Money">
    <h2 class="font-semibold">Money</h2>
    <p v-if="!money.charges.length" class="mt-2 text-quiet">The rent is charged when the customer signs.</p>
    <ul v-else class="mt-3 divide-y divide-line border-y border-line">
      <li v-for="c in money.charges" :key="c.id" class="py-2">
        <div class="flex justify-between gap-3">
          <button v-if="c.steps.length || c.reason" type="button" class="link min-w-0 text-left" :aria-expanded="open === c.id" @click="open = open === c.id ? null : c.id">{{ c.text }}</button><span v-else class="min-w-0">{{ c.text }}</span>
          <span class="shrink-0 tabular-nums">{{ formatMoney(c.amount) }}</span>
        </div>
        <div v-if="open === c.id" class="mt-1.5 space-y-1 rounded-lg bg-raised p-2.5 text-xs">
          <div v-for="(s, i) in c.steps" :key="i" class="flex justify-between gap-3"><span>{{ s.text }}<template v-if="s.count > 1"> at {{ formatMoney(s.price) }}</template></span><span class="tabular-nums">{{ formatMoney(s.amount) }}</span></div>
          <p v-if="c.quantity > 1 && c.steps.length" class="text-quiet">For each of {{ c.quantity }} pieces</p>
          <p v-if="c.from && c.to" class="text-quiet">{{ formatMoment(c.from) }} to {{ formatMoment(c.to) }}</p>
          <p v-if="c.reason">{{ c.reason }}</p><p v-if="c.person" class="text-quiet">{{ c.person }}, {{ formatMoment(c.at) }}</p>
        </div>
        <button v-if="mayUndo(c)" type="button" class="link text-xs" :aria-label="`Take back ${c.text}`" @click="undoing = c">Take back</button>
      </li>
    </ul>
    <dl class="mt-3 space-y-1.5 tabular-nums">
      <div v-if="money.charges.length" class="flex justify-between gap-3"><dt class="text-quiet">Charged, with tax</dt><dd>{{ formatMoney(money.total) }}</dd></div>
      <div class="flex justify-between gap-3"><dt class="text-quiet">Paid</dt><dd>{{ formatMoney(money.paid) }}</dd></div>
      <div v-if="Number(money.left)" class="flex justify-between gap-3 font-medium"><dt>{{ Number(money.left) > 0 ? 'Left to pay' : 'To give back' }}</dt><dd>{{ formatMoney(Math.abs(Number(money.left))) }}</dd></div>
    </dl>
    <p v-if="money.nextOn" class="mt-2 text-quiet">The next month is billed on {{ formatDate(money.nextOn) }}.</p>
    <ul v-if="money.payments.length || money.bills.length" class="mt-3 divide-y divide-line border-t border-line">
      <li v-for="p in money.payments" :key="p.id" class="flex justify-between gap-3 py-2"><span><component :is="can('accounting.receipt.view') ? 'RouterLink' : 'span'" :to="`/r/accounting.receipt/${p.id}`" :class="can('accounting.receipt.view') && 'link'">{{ p.refund ? 'Given back' : 'Paid' }}</component> <span class="text-quiet">{{ formatDate(p.date) }}, {{ p.account }}{{ p.state === 'POSTED' ? '' : ', reversed' }}</span></span><span class="shrink-0 tabular-nums">{{ formatMoney(p.amount) }}</span></li>
      <li v-for="b in money.bills.filter((x) => x.invoice)" :key="b.id" class="flex justify-between gap-3 py-2"><span><component :is="can('accounting.invoice.view') ? 'RouterLink' : 'span'" :to="`/r/accounting.invoice/${b.invoice}`" :class="can('accounting.invoice.view') && 'link'">{{ b.kind === 'CREDIT' ? 'Credit note' : 'Invoice' }} {{ b.state === 'DRAFT' ? '' : b.number }}</component> <span class="text-quiet">{{ b.state === 'DRAFT' ? 'draft' : b.state === 'PAID' ? 'paid' : 'open' }}</span></span><span class="shrink-0 tabular-nums">{{ formatMoney(b.total) }}</span></li>
    </ul>
    <div class="mt-3 flex flex-wrap gap-2">
      <UButton v-if="view.canPay && state !== 'CANCELLED' && state !== 'QUOTE'" color="neutral" variant="outline" icon="i-lucide-banknote" @click="paying = 'pay'">Record payment</UButton>
      <UButton v-if="view.canPay && Number(money.left) < 0" color="neutral" variant="outline" icon="i-lucide-undo-2" @click="paying = 'refund'">Record refund</UButton>
      <UButton v-if="view.canCharge && isOpen" color="neutral" variant="outline" icon="i-lucide-plus" @click="paying = 'charge'">Add charge</UButton>
      <UButton v-if="view.canBill && money.charges.some((c) => !c.bill)" color="neutral" variant="outline" icon="i-lucide-receipt-text" :loading="busy" @click="bill">Make invoice</UButton>
    </div>
    <h3 class="mt-4 border-t border-line pt-3 font-medium">Deposit</h3>
    <p class="mt-1 text-quiet">Asked {{ formatMoney(money.deposit) }}, held now {{ formatMoney(money.held) }}. It stays the customer's money until some is kept for a charge.</p>
    <ul v-if="money.deposits.length" class="mt-2 space-y-1"><li v-for="(d, i) in money.deposits" :key="i" class="flex justify-between gap-3"><span>{{ depositWords[d.kind] }} <span class="text-quiet">{{ formatDate(d.date) }}{{ d.reason ? `, ${d.reason}` : '' }}</span></span><span class="tabular-nums">{{ formatMoney(d.amount) }}</span></li></ul>
    <div class="mt-3 flex flex-wrap gap-2">
      <UButton v-if="view.canPay && isOpen" color="neutral" variant="outline" @click="paying = 'receive'">Receive deposit</UButton>
      <UButton v-if="view.canPay && Number(money.held)" color="neutral" variant="outline" @click="paying = 'return'">Give back</UButton>
      <UButton v-if="view.canCharge && Number(money.held) && Number(money.left) > 0" color="neutral" variant="outline" @click="paying = 'keep'">Keep part</UButton>
    </div>
  </section>
  <HandDialog v-if="view && (dialog === 'out' || dialog === 'back')" :id="record.id" :view :back="dialog === 'back'" @close="dialog = ''" />
  <UntilDialog v-if="dialog === 'until'" :id="record.id" :date="v.endDate!" :time="v.endTime!" @close="dialog = ''" />
  <BuyDialog v-if="buying && view" :id="record.id" :line="buying" @close="buying = null" />
  <SwapDialog v-if="swapping && view" :id="record.id" :line="swapping" :signed="!!view.signer" :can-charge="view.canCharge" @close="swapping = null" />
  <MoneyDialog v-if="money && (paying || undoing)" :id="record.id" :money :kind="paying ?? 'undo'" :charge="undoing" :rent="v.rent!" @close="paying = undoing = null" />
</template>
