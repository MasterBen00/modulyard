<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get, post, remove } from '../../core/api'
import { formatDate, formatMoney, formatNumber } from '../../core/format'
import { newWith, type Rec, type RecordType } from '../../core/records/types'
import { can } from '../../core/session'
import NamedLink from '../../core/records/NamedLink.vue'
import FormField from '../../core/ui/FormField.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { attempt, toast } from '../../core/ui/toast'
import BillLines from './BillLines.vue'
import BoxPanel from './BoxPanel.vue'
import ChangeDialog from './ChangeDialog.vue'
import StopDialog from './StopDialog.vue'
import { API, standing, useRefresh, type Attempt, type Overview } from './shared'

const props = defineProps<{ type: RecordType; record: Rec }>()
const refresh = useRefresh()
const v = computed(() => props.record.values as Record<string, string>)
const { data: cards } = useQuery({ queryKey: computed(() => ['side', props.type.key, props.record.id, 'cards']), queryFn: async () => (await post<{ rows: Rec[] }>('/api/records/subscriptions.card/find', { filters: [{ field: 'subscriptionId', operator: 'is', value: props.record.id }] })).rows, enabled: can('subscriptions.card.view') })
const { data, error } = useQuery({ queryKey: computed(() => ['subscriptions', 'overview', props.record.id, props.record.version]), queryFn: () => get<Overview>(`${API}/${props.record.id}/overview`) })
const alive = computed(() => !!data.value?.canRun && !props.record.archived && !['DRAFT', 'ENDED'].includes(v.value.state!))
const dialog = ref<'' | 'change' | 'pause' | 'cancel'>('')
const shown = ref<string | null>(null)
const more = ref(false)
const bills = computed(() => (more.value ? data.value!.bills : (data.value?.bills.slice(0, 4) ?? [])))
const tries: Record<Attempt['state'], string> = { ASKED: 'Waiting for an answer', PAID: 'Collected', REFUSED: 'Refused', SENT: 'Reminder sent' }

const link = ref('')
const busy = ref(false)
const retrying = ref(false)
async function retryBilling() {
  retrying.value = true
  try {
    await attempt(() => post(`${API}/${props.record.id}/billing/retry`), 'Billing retry queued')
  } finally {
    retrying.value = false
  }
}
async function makeLink(send: boolean) {
  busy.value = true
  await attempt(async () => { link.value = (await post<{ url: string | null }>(`${API}/${props.record.id}/link?send=${send}`)).url ?? link.value }, send ? 'Sent' : undefined)
  busy.value = false
}
const copy = () => attempt(() => navigator.clipboard.writeText(link.value), 'Copied')
const stopLinks = () => attempt(async () => { await remove(`${API}/${props.record.id}/links`); link.value = '' }, 'All links are stopped')

const coupon = useForm()
const couponId = ref<string | null>(null)
const couponOpen = ref(false)
async function giveCoupon(id: string | null) {
  if (!(await coupon.submit(() => post(`${API}/${props.record.id}/coupon`, { version: props.record.version, couponId: id })))) return
  toast(id ? 'Coupon added' : 'Coupon removed')
  couponOpen.value = false
  couponId.value = null
  await refresh()
}
const again = async (bill: string) => { await attempt(() => post(`${API}/${props.record.id}/bills/${bill}/again`), 'Invoice made again'); await refresh() }

const clock = useForm()
const to = ref('')
async function move() {
  if (!(await clock.submit(() => post(`${API}/${props.record.id}/clock`, { version: props.record.version, to: to.value || null })))) return
  toast('Clock moved')
  to.value = ''
  await refresh()
}
</script>

<template>
  <section v-if="alive" class="panel p-4 text-sm" aria-label="Change this subscription">
    <div class="flex gap-2">
      <UButton color="neutral" variant="outline" icon="i-lucide-arrow-up-down" class="flex-1 justify-center" :disabled="v.atEnd !== 'RENEW'" @click="dialog = 'change'">Change</UButton>
      <UButton v-if="v.state === 'ACTIVE' || v.state === 'TRIAL'" color="neutral" variant="outline" icon="i-lucide-pause" class="flex-1 justify-center" @click="dialog = 'pause'">Pause</UButton>
      <UButton color="neutral" variant="outline" icon="i-lucide-x" class="flex-1 justify-center" @click="dialog = 'cancel'">Cancel</UButton>
    </div>
    <p v-if="v.atEnd !== 'RENEW'" class="mt-3">It {{ v.atEnd === 'END' ? 'ends' : 'pauses' }} after {{ formatDate(v.periodEnd) }}. Choose "Keep going" to take that back.</p>
    <form v-if="couponOpen" class="mt-3 space-y-3 border-t border-line pt-3" novalidate @submit.prevent="giveCoupon(couponId)">
      <FormField v-slot="x" label="Coupon" help="It counts from the next bill on." :error="coupon.fields.value.couponId"><NamedLink :id="x.id" v-model="couponId" link-to="subscriptions.coupon" :invalid="x.invalid" :describedby="x.describedby" /></FormField>
      <p v-if="coupon.problem.value && !coupon.fields.value.couponId" role="alert" class="text-bad">{{ coupon.problem.value }}</p>
      <div class="flex gap-2"><UButton type="submit" :disabled="!couponId" :loading="coupon.busy.value">Add</UButton><UButton color="neutral" variant="ghost" @click="couponOpen = false">Close</UButton></div>
    </form>
    <div v-else class="mt-3 flex flex-wrap items-center gap-x-3 gap-y-1"><span v-if="v.couponId" class="text-quiet">Coupon {{ record.labels.couponId }}</span><button v-if="can('subscriptions.coupon.view')" type="button" class="link" @click="couponOpen = true">{{ v.couponId ? 'Change coupon' : 'Add a coupon' }}</button><button v-if="v.couponId" type="button" class="link" @click="giveCoupon(null)">Remove it</button></div>
  </section>

  <p v-if="error" role="alert" class="panel p-4 text-sm text-bad">{{ error.message }}</p>
  <USkeleton v-else-if="!data" class="h-48 w-full rounded-xl" aria-label="Loading" />
  <template v-else>
    <section v-if="v.test" class="panel space-y-3 p-4 text-sm" aria-label="Test clock">
      <h2 class="flex items-center gap-2 font-semibold"><UIcon name="i-lucide-flask-conical" class="size-4" />Test clock</h2>
      <p class="text-quiet">For this test it is {{ formatDate(data.today) }}. Move the day forward to see every bill until then. A test makes no invoices, sends no emails and is in no report.</p>
      <form v-if="alive" class="flex items-end gap-2" novalidate @submit.prevent="move"><TextField v-model="to" type="date" label="Go to" class="min-w-0 flex-1" :min="data.today" :error="clock.fields.value.to" /><UButton type="submit" :loading="clock.busy.value" class="mb-px">Go</UButton></form>
      <p v-if="clock.problem.value && !clock.fields.value.to" role="alert" class="text-bad">{{ clock.problem.value }}</p>
    </section>

    <section v-if="data.next || data.problem" class="panel p-4 text-sm" aria-label="Next bill">
      <h2 class="font-semibold">{{ v.state === 'DRAFT' ? 'First bill' : 'Next bill' }}</h2>
      <p v-if="data.problem" role="alert" class="mt-2 text-bad">{{ data.problem }}</p>
      <template v-else-if="data.next">
        <p class="mt-0.5 mb-3 text-quiet">{{ data.next.kind === 'STOP' ? `When it stops on ${formatDate(v.nextOn)}` : `On ${formatDate(data.next.from)}, as it looks today` }}</p>
        <BillLines v-if="data.next.lines.length" :bill="data.next" />
        <p v-else>Nothing to pay.</p>
      </template>
    </section>

    <section v-if="data.canRetryBilling" class="panel p-4 text-sm" aria-label="Billing recovery">
      <UButton color="neutral" variant="outline" icon="i-lucide-refresh-cw" :loading="retrying" @click="retryBilling">Retry due billing</UButton>
    </section>

    <section v-if="data.contract || (can('subscriptions.term.create') && v.state !== 'ENDED')" class="panel p-4 text-sm" aria-label="Contract">
      <template v-if="data.contract">
        <h2 class="font-semibold"><RouterLink class="link" :to="`/r/subscriptions.term/${data.contract.id}`">Contract {{ data.contract.number }}</RouterLink></h2>
        <p v-if="data.contract.leavesOn" class="mt-1">Notice was given. It ends on {{ formatDate(data.contract.leavesOn) }}.</p>
        <p v-else class="mt-1">Until {{ formatDate(data.contract.until) }}<template v-if="data.contract.renewMonths">, then {{ data.contract.renewMonths }} months more each time</template>.<template v-if="data.contract.noticeBy"> Notice by {{ formatDate(data.contract.noticeBy) }}.</template></p>
        <p v-if="data.contract.leastUsage" class="mt-1 text-quiet">Usage costs at least {{ formatMoney(data.contract.leastUsage) }} each period.</p>
        <p v-if="data.contract.increase" class="mt-1 text-quiet">Prices grow by {{ formatNumber(data.contract.increase) }}% on {{ formatDate(data.contract.moreOn) }}.</p>
      </template>
      <template v-else><h2 class="font-semibold">No contract</h2><p class="mt-1 text-quiet">The customer can stop after each period.</p>
        <RouterLink class="link mt-2 inline-block" :to="newWith('subscriptions.term', { subscriptionId: record.id }, { subscriptionId: String(record.values.number) })">Agree on a longer time</RouterLink></template>
    </section>

    <BoxPanel v-if="v.state !== 'DRAFT'" :id="record.id" :version="record.version" />

    <section v-if="data.usage.length" class="panel p-4 text-sm" aria-label="Usage">
      <h2 class="font-semibold">Used, not billed yet</h2>
      <dl class="mt-3 space-y-1.5 tabular-nums"><div v-for="u in data.usage" :key="u.unit" class="flex justify-between gap-3"><dt class="text-quiet">{{ u.unit }}</dt><dd>{{ formatNumber(u.used) }}<span v-if="Number(u.included)" class="text-quiet"> of {{ formatNumber(u.included) }} included</span><span v-if="Number(u.prepaid)" class="block text-right text-quiet">{{ formatNumber(u.prepaid) }} prepaid left</span></dd></div></dl>
      <RouterLink v-if="can('subscriptions.credit.create')" class="link mt-3 inline-block" :to="newWith('subscriptions.credit', { subscriptionId: record.id, unit: data.usage[0]!.unit }, { subscriptionId: String(record.values.number) })">Sell prepaid credits</RouterLink>
    </section>

    <section v-if="data.bills.length" class="panel p-4 text-sm" aria-label="Bills">
      <div class="flex items-baseline justify-between gap-3"><h2 class="font-semibold">Bills</h2><span v-if="Number(data.owed)" class="font-medium">{{ formatMoney(data.owed) }} open</span></div>
      <ul class="mt-2 divide-y divide-line">
        <li v-for="b in bills" :key="b.id!" class="py-2">
          <button type="button" class="flex w-full items-start justify-between gap-3 text-left" :aria-expanded="shown === b.id" @click="shown = shown === b.id ? null : b.id">
            <span class="min-w-0"><span class="block">{{ formatDate(b.from) }} to {{ formatDate(b.to) }}</span><span class="block text-quiet">{{ b.kind === 'CHANGE' ? 'Change, ' : b.kind === 'STOP' ? 'Stopped, ' : '' }}{{ standing(b).toLowerCase() }}</span></span>
            <span class="flex shrink-0 items-center gap-1.5 tabular-nums">{{ formatMoney(b.total) }}<UIcon name="i-lucide-chevron-down" class="size-4 text-quiet transition-transform" :class="shown === b.id && 'rotate-180'" /></span>
          </button>
          <div v-if="shown === b.id" class="mt-2 rounded-lg border border-line bg-raised/40 p-3">
            <BillLines v-if="b.lines.length" :bill="b" />
            <p v-else>Nothing was billed for this time.</p>
            <p v-if="b.invoiceId" class="mt-3">{{ b.document === 'CREDIT' ? 'Credit note' : 'Invoice' }} <component :is="can('accounting.invoice.view') ? 'RouterLink' : 'span'" :to="`/r/accounting.invoice/${b.invoiceId}`" :class="can('accounting.invoice.view') && 'link'">{{ b.number }}</component></p>
            <UButton v-if="alive && b.document === 'INVOICE' && b.state === 'PAID' && !v.test" class="mt-2" size="xs" color="neutral" variant="ghost" title="Only after the whole invoice was credited" @click="again(b.id!)">Credited it? Make it again</UButton>
          </div>
        </li>
      </ul>
      <UButton v-if="data.bills.length > 4 && !more" color="neutral" variant="ghost" size="sm" class="mt-1" @click="more = true">Show all {{ data.bills.length }}</UButton>
    </section>

    <section v-if="data.attempts.length" class="panel p-4 text-sm" aria-label="Payments and reminders">
      <h2 class="font-semibold">Payments and reminders</h2>
      <ul class="mt-2 divide-y divide-line"><li v-for="a in data.attempts" :key="a.invoiceId + a.step" class="flex justify-between gap-3 py-2"><span class="min-w-0"><span class="block" :class="a.state === 'REFUSED' && 'text-bad'">{{ tries[a.state] }}</span><span class="block break-words text-quiet">{{ a.invoice }}, {{ formatDate(a.on) }}{{ a.error ? `. ${a.error}` : '' }}</span></span><span class="tabular-nums">{{ formatMoney(a.amount) }}</span></li></ul>
    </section>

    <section v-if="alive && !v.test && can('subscriptions.card.view') && (cards?.length || can('subscriptions.card.create'))" class="panel p-4 text-sm" aria-label="Membership cards">
      <h2 class="font-semibold">Membership cards</h2>
      <ul v-if="cards?.length" class="mt-2 space-y-1.5"><li v-for="c in cards" :key="c.id" class="flex justify-between gap-3"><RouterLink :to="`/r/subscriptions.card/${c.id}`" class="link min-w-0 break-words">{{ c.values.name }}</RouterLink><span v-if="c.values.state === 'BLOCKED'" class="text-bad">Blocked</span></li></ul>
      <p v-else class="mt-1 text-quiet">A card with a code lets a member in at your doors.</p>
      <UButton v-if="can('subscriptions.card.create')" class="mt-3" color="neutral" variant="outline" icon="i-lucide-plus" :to="newWith('subscriptions.card', { subscriptionId: record.id, name: record.labels.contactId }, { subscriptionId: v.number as string })">Add a card</UButton>
    </section>

    <section v-if="alive && !v.test" class="panel space-y-3 p-4 text-sm" aria-label="Private page">
      <h2 class="font-semibold">Private page</h2>
      <p class="text-quiet">The customer sees the plan and invoices there, and can change or cancel. The link is in every email. Only the customer should have it.</p>
      <div v-if="link" class="flex gap-2"><input class="input min-w-0" readonly :value="link" aria-label="Private link" @focus="($event.target as HTMLInputElement).select()" /><UButton color="neutral" variant="outline" icon="i-lucide-copy" @click="copy">Copy</UButton></div>
      <div class="flex flex-wrap gap-2"><UButton v-if="!link" color="neutral" variant="outline" icon="i-lucide-link" :loading="busy" @click="makeLink(false)">Show a link</UButton><UButton color="neutral" variant="outline" icon="i-lucide-send" :loading="busy" @click="makeLink(true)">Email it</UButton><UButton color="neutral" variant="ghost" @click="stopLinks">Stop all links</UButton></div>
    </section>
  </template>
  <ChangeDialog v-if="dialog === 'change'" :record @close="dialog = ''" />
  <StopDialog v-if="dialog === 'pause' || dialog === 'cancel'" :record :pause="dialog === 'pause'" @close="dialog = ''" />
</template>
