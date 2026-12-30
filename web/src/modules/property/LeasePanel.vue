<script setup lang="ts">
import { keepPreviousData, useQuery } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { useRouter } from 'vue-router'
import { get, post } from '../../core/api'
import { formatDate, formatMoment, formatMoney, today } from '../../core/format'
import { newWith, type Rec, type RecordType } from '../../core/records/types'
import { can } from '../../core/session'
import { attempt, toast } from '../../core/ui/toast'
import MoneyDialog, { type Kind } from './MoneyDialog.vue'
import StayDialog, { type Stay } from './StayDialog.vue'
import { periods, useRefresh, type Charge, type LeaseView } from './kit'

/** The time in the unit, what was charged and why, and the deposit. */
const props = defineProps<{ type: RecordType; record: Rec }>()
const router = useRouter()
const refresh = useRefresh()
const v = computed(() => props.record.values as Record<string, string>)
// The old answer stays while the new one loads. Otherwise an open dialog would vanish and come back.
const { data: view, error } = useQuery({ queryKey: computed(() => ['property', 'lease', props.record.id, props.record.version]), queryFn: () => get<LeaseView>(`/api/property/leases/${props.record.id}`), placeholderData: keepPreviousData })
const money = computed(() => view.value?.money)
const staying = ref<Stay | null>(null)
const paying = ref<Kind | null>(null)
const undoing = ref<Charge | null>(null)
const open = ref<string | null>(null)
const busy = ref(false)
const all = ref(false)
const state = computed(() => v.value.state!)
const live = computed(() => ['ACTIVE', 'NOTICE'].includes(state.value))
const begun = computed(() => live.value || state.value === 'ENDED')
const groups = computed(() => periods(money.value?.charges ?? []))
const shown = computed(() => (all.value ? groups.value : groups.value.slice(0, 3)))
const depositWords: Record<string, string> = { RECEIVED: 'Received', RETURNED: 'Given back', KEPT: 'Kept' }
const rentWords = { START: 'At the start', YEARLY: 'Yearly increase', AGREED: 'Changed' }
const check = (kind: 'IN' | 'OUT') => newWith('property.inspection', { leaseId: props.record.id, kind }, { leaseId: v.value.number! })
async function bill() {
  busy.value = true
  await attempt(async () => {
    const { id } = await post<{ id: string | null }>(`/api/property/leases/${props.record.id}/invoice`)
    await refresh()
    if (id && can('accounting.invoice.view')) await router.push(`/r/accounting.invoice/${id}`)
    else toast(id ? 'Invoice started' : 'Nothing is left to invoice')
  })
  busy.value = false
}
</script>

<template>
  <p v-if="error" role="alert" class="panel p-4 text-sm text-bad">{{ error.message }}</p>
  <section v-if="view && begun" class="panel p-4 text-sm" aria-label="Living there">
    <h2 class="font-semibold">Living there</h2>
    <p v-if="view.over" class="mt-2 flex items-start gap-1.5 text-bad"><UIcon name="i-lucide-alarm-clock" class="mt-0.5 size-4 shrink-0" />The last day has passed. End the lease, or change its end.</p>
    <p v-else-if="live" class="mt-2 text-quiet">{{ v.lastOn ? `Leaves on ${formatDate(v.lastOn)}` : v.endsOn ? `Until ${formatDate(v.endsOn)}` : 'Without an end' }}</p>
    <ul v-if="view.rents.length" class="mt-3 divide-y divide-line border-y border-line">
      <li v-for="r in view.rents" :key="r.from" class="flex justify-between gap-3 py-2"><span>{{ rentWords[r.kind] }} <span class="block text-xs text-quiet">{{ r.from > today() ? 'From' : 'Since' }} {{ formatDate(r.from) }}{{ r.reason ? `, ${r.reason}` : '' }}</span></span><span class="shrink-0 tabular-nums">{{ formatMoney(r.rent) }}</span></li>
    </ul>
    <ul v-if="view.fees.length" class="mt-3 divide-y divide-line border-y border-line" aria-label="Fees">
      <li v-for="f in view.fees" :key="f.text + f.from" class="flex justify-between gap-3 py-2"><span>{{ f.text }} <span class="block text-xs text-quiet">{{ f.from > today() ? 'From' : 'Since' }} {{ formatDate(f.from) }}{{ f.reason ? `, ${f.reason}` : '' }}</span></span><span class="shrink-0 tabular-nums">{{ Number(f.amount) ? formatMoney(f.amount) : 'Ended' }}</span></li>
    </ul>
    <ul v-if="view.checks.length" class="mt-3 space-y-1"><li v-for="c in view.checks" :key="c.id" class="flex justify-between gap-3"><RouterLink class="link min-w-0" :to="`/r/property.inspection/${c.id}`">{{ c.name }}</RouterLink><span class="shrink-0 text-quiet">{{ c.state === 'DONE' ? 'Finished' : 'Open' }}</span></li></ul>
    <div v-if="type.canEdit && !record.archived" class="mt-3 flex flex-wrap gap-2">
      <template v-if="live">
        <UButton v-if="state === 'ACTIVE'" color="neutral" variant="outline" icon="i-lucide-door-open" @click="staying = 'notice'">Give notice</UButton>
        <UButton color="neutral" variant="outline" icon="i-lucide-calendar-clock" @click="staying = 'change'">Change end, rent or fees</UButton>
        <UButton color="neutral" variant="outline" icon="i-lucide-log-out" @click="staying = 'end'">End lease</UButton>
      </template>
      <UButton v-if="can('property.inspection.create')" color="neutral" variant="outline" icon="i-lucide-clipboard-check" :to="check(state === 'ACTIVE' ? 'IN' : 'OUT')">{{ state === 'ACTIVE' ? 'Move-in check' : 'Move-out check' }}</UButton>
    </div>
  </section>

  <section v-if="view && money && begun" class="panel p-4 text-sm" aria-label="Money">
    <h2 class="font-semibold">Money</h2>
    <p v-if="!groups.length" class="mt-2 text-quiet">The rent of the first period is charged when it begins.</p>
    <div v-for="g in shown" :key="g.from" class="mt-3">
      <div class="flex justify-between gap-3 font-medium"><h3>{{ formatDate(g.from) }}{{ g.to === g.from ? '' : ` to ${formatDate(g.to)}` }}</h3><span class="tabular-nums">{{ formatMoney(g.total) }}</span></div>
      <ul class="mt-1 divide-y divide-line border-y border-line">
        <li v-for="c in g.charges" :key="c.id" class="py-2">
          <div class="flex justify-between gap-3">
            <button v-if="c.steps.length || c.reason" type="button" class="link min-w-0 text-left" :aria-expanded="open === c.id" @click="open = open === c.id ? null : c.id">{{ c.text }}<span v-if="Number(c.amount) < 0 && c.kind !== 'OTHER'" class="font-normal text-quiet">, correction</span></button><span v-else class="min-w-0">{{ c.text }}</span>
            <span class="shrink-0 tabular-nums">{{ formatMoney(c.amount) }}</span>
          </div>
          <div v-if="open === c.id" class="mt-1.5 space-y-1 rounded-lg bg-raised p-2.5 text-xs">
            <div v-for="(s, i) in c.steps" :key="i" class="flex justify-between gap-3"><span>{{ s.text }}</span><span class="tabular-nums">{{ formatMoney(s.amount) }}</span></div>
            <p v-if="c.reason">{{ c.reason }}</p><p v-if="c.person" class="text-quiet">{{ c.person }}, {{ formatMoment(c.at) }}</p>
            <RouterLink v-if="c.cost && can('property.cost.view')" class="link" :to="`/r/property.cost/${c.cost}`">How it was shared</RouterLink>
          </div>
          <button v-if="view.canCharge && c.kind === 'OTHER' && !c.undone" type="button" class="link text-xs" :aria-label="`Take back ${c.text}`" @click="undoing = c">Take back</button>
        </li>
      </ul>
    </div>
    <button v-if="groups.length > 3" type="button" class="link mt-2" @click="all = !all">{{ all ? 'Show less' : `Show ${groups.length - 3} earlier` }}</button>
    <dl class="mt-3 space-y-1.5 tabular-nums">
      <div class="flex justify-between gap-3"><dt class="text-quiet">Not on an invoice yet</dt><dd>{{ formatMoney(money.waiting) }}</dd></div>
      <div class="flex justify-between gap-3" :class="Number(money.owed) > 0 && 'font-medium'"><dt :class="Number(money.owed) > 0 ? '' : 'text-quiet'">Open on invoices</dt><dd>{{ formatMoney(money.owed) }}</dd></div>
      <div v-if="Number(money.unused)" class="flex justify-between gap-3"><dt class="text-quiet">Paid ahead</dt><dd>{{ formatMoney(money.unused) }}</dd></div>
    </dl>
    <ul v-if="money.payments.length || money.invoices.length" class="mt-3 divide-y divide-line border-t border-line">
      <li v-for="b in money.invoices.slice(0, all ? undefined : 4)" :key="b.id" class="flex justify-between gap-3 py-2"><span><component :is="can('accounting.invoice.view') ? 'RouterLink' : 'span'" :to="`/r/accounting.invoice/${b.id}`" :class="can('accounting.invoice.view') && 'link'">{{ b.kind === 'CREDIT' ? 'Credit note' : 'Invoice' }} {{ b.state === 'DRAFT' ? '' : b.number }}</component> <span class="text-quiet">{{ b.state === 'DRAFT' ? 'draft' : b.state === 'PAID' ? 'paid' : b.dueOn ? `pay by ${formatDate(b.dueOn)}` : 'open' }}</span></span><span class="shrink-0 tabular-nums">{{ formatMoney(b.total) }}</span></li>
      <li v-for="p in money.payments.slice(0, all ? undefined : 4)" :key="p.id" class="flex justify-between gap-3 py-2"><span><component :is="can('accounting.receipt.view') ? 'RouterLink' : 'span'" :to="`/r/accounting.receipt/${p.id}`" :class="can('accounting.receipt.view') && 'link'">{{ p.refund ? 'Given back' : 'Paid' }}</component> <span class="text-quiet">{{ formatDate(p.date) }}, {{ p.account }}{{ p.state === 'POSTED' ? '' : ', reversed' }}</span></span><span class="shrink-0 tabular-nums">{{ formatMoney(p.amount) }}</span></li>
    </ul>
    <div class="mt-3 flex flex-wrap gap-2">
      <UButton v-if="view.canPay" color="neutral" variant="outline" icon="i-lucide-banknote" @click="paying = 'pay'">Record payment</UButton>
      <UButton v-if="view.canPay && Number(money.owed) - Number(money.unused) < 0" color="neutral" variant="outline" icon="i-lucide-undo-2" @click="paying = 'refund'">Record refund</UButton>
      <UButton v-if="view.canCharge" color="neutral" variant="outline" icon="i-lucide-plus" @click="paying = 'charge'">Add charge</UButton>
      <UButton v-if="view.canBill && Number(money.waiting)" color="neutral" variant="outline" icon="i-lucide-receipt-text" :loading="busy" @click="bill">Make invoice</UButton>
    </div>
    <h3 class="mt-4 border-t border-line pt-3 font-medium">Deposit</h3>
    <p class="mt-1 text-quiet">Asked {{ formatMoney(money.deposit) }}, held now {{ formatMoney(money.held) }}. It stays the tenant's money until some is kept for an unpaid invoice.</p>
    <ul v-if="money.deposits.length" class="mt-2 space-y-1"><li v-for="(d, i) in money.deposits" :key="i" class="flex justify-between gap-3"><span>{{ depositWords[d.kind] }} <span class="text-quiet">{{ formatDate(d.date) }}{{ d.reason ? `, ${d.reason}` : '' }}</span></span><span class="tabular-nums">{{ formatMoney(d.amount) }}</span></li></ul>
    <div class="mt-3 flex flex-wrap gap-2">
      <UButton v-if="view.canPay && live" color="neutral" variant="outline" @click="paying = 'receive'">Receive deposit</UButton>
      <UButton v-if="view.canPay && Number(money.held)" color="neutral" variant="outline" @click="paying = 'return'">Give back</UButton>
      <UButton v-if="view.canCharge && Number(money.held) && Number(money.owed) > 0" color="neutral" variant="outline" @click="paying = 'keep'">Keep part</UButton>
    </div>
  </section>
  <StayDialog v-if="staying" :id="record.id" :kind="staying" :notice-days="Number(v.noticeDays)" :ends-on="v.endsOn ?? null" :last-on="v.lastOn ?? null" :rent="v.rent!" :fees="(v.fees as unknown as { text: string; amount: string }[] | undefined) ?? []" @close="staying = null" />
  <MoneyDialog v-if="money && (paying || undoing)" :id="record.id" :money :kind="paying ?? 'undo'" :charge="undoing" @close="paying = undoing = null" />
</template>
