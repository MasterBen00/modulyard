<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get, post } from '../../core/api'
import { formatDate, formatMoney, today } from '../../core/format'
import { can, company } from '../../core/session'
import LinkInput from '../../core/records/LinkInput.vue'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { attempt, toast } from '../../core/ui/toast'
import { days, useRefresh, type Detail } from './hr'
import ReceiptList from './ReceiptList.vue'
import StateBadge from './StateBadge.vue'

/** What an approver needs to answer. `full` also shows the request itself, for people without the record page. */
const props = defineProps<{ type: string; id: string; full?: boolean }>()
const refresh = useRefresh()
const { data, error } = useQuery({ queryKey: computed(() => ['hr', 'request', props.id]), queryFn: () => get<Detail>(`/api/hr/requests/${props.type}/${props.id}`), retry: false })
const v = computed(() => data.value?.values as Record<string, string | null> | undefined)
const lines = computed(() => (data.value?.values.lines ?? []) as { date: string; kindIdLabel?: string; description: string; amount: string }[])
const rows = computed(() => {
  if (!v.value || !data.value) return []
  const l = data.value.labels
  const span = (a: string | null | undefined, b: string | null | undefined) => (a === b || !b ? formatDate(a) : `${formatDate(a)} to ${formatDate(b)}`)
  const flags = data.value.values
  const all: [string, string | null | undefined][] = props.type === 'hr.leave_request'
    ? [['Employee', l.employeeId], ['Kind of leave', l.leaveTypeId], ['Days', `${span(v.value.startsOn, v.value.endsOn)}, ${days(v.value.days!)}`], ['Half days', [flags.startsMidday && 'starts at midday', flags.endsMidday && 'ends at midday'].filter(Boolean).join(', ')], ['Note', v.value.note]]
    : props.type === 'hr.correction'
      ? [['Employee', l.employeeId], ['Day', formatDate(v.value.day)], ['Now', data.value.before.map((s) => `${s.from ?? '?'} to ${s.to ?? '?'}`).join(', ') || 'Nothing'], ['Asked for', flags.remove ? 'Take it away' : `${v.value.fromTime ?? '?'} to ${v.value.toTime ?? '?'}`], ['Reason', v.value.reason]]
      : [['Employee', l.employeeId], ['What for', v.value.name], ['Total', formatMoney(v.value.total, v.value.currency ?? undefined)], ['Paid back', v.value.paidOn ? formatDate(v.value.paidOn) : null]]
  return all.filter((r) => r[1])
})
const refusing = ref(false)
const note = ref('')
const form = useForm()
async function decide(yes: boolean) {
  if (!(await form.submit(() => post(`/api/hr/requests/${props.type}/${props.id}/decide`, { yes, note: note.value || null })))) {
    if (yes) toast(form.problem.value, true)
    return
  }
  toast(yes ? 'Approved' : 'Not approved')
  refusing.value = false
  await refresh()
}
async function takeBack() { if (await attempt(() => post(`/api/hr/requests/${props.type}/${props.id}/take-back`), 'Taken back')) await refresh() }
const paying = ref(false)
const pay = ref({ on: today(), how: 'BANK', reference: '', bankId: null as string | null })
async function repaid() {
  if (!(await form.submit(() => post('/api/hr/claims/repaid', { claims: [props.id], ...pay.value })))) return
  toast('Marked as paid back')
  paying.value = false
  await refresh()
}
const waitingFor = computed(() => (v.value?.state !== 'WAITING' ? '' : !data.value!.values.managerOk && !data.value!.values.rulesOk ? 'the manager and the approvers' : !data.value!.values.managerOk ? 'the manager' : 'the approvers'))
</script>

<template>
  <p v-if="error" role="alert" class="panel p-5 text-sm">{{ error.message }}</p>
  <USkeleton v-else-if="!data || !v" class="h-40 rounded-xl" aria-label="Loading" />
  <template v-else>
    <section class="panel p-5 text-sm" aria-label="Request">
      <div class="flex items-center justify-between gap-2"><h2 class="font-semibold">{{ full ? 'Request' : 'Answer' }}</h2><StateBadge :state="v.state!" /></div>
      <dl v-if="full" class="mt-4 space-y-2.5"><div v-for="[title, text] in rows" :key="title" class="grid grid-cols-[7rem_minmax(0,1fr)] gap-3"><dt class="text-quiet">{{ title }}</dt><dd class="break-words whitespace-pre-wrap">{{ text }}</dd></div></dl>
      <ul v-if="full && lines.length" class="mt-4 divide-y divide-line border-t border-line"><li v-for="(l, i) in lines" :key="i" class="flex justify-between gap-3 py-2"><span class="min-w-0"><span class="block break-words">{{ l.description }}</span><span class="block text-quiet">{{ formatDate(l.date) }}<template v-if="l.kindIdLabel">, {{ l.kindIdLabel }}</template></span></span><span class="shrink-0 tabular-nums">{{ formatMoney(l.amount) }}</span></li></ul>
      <p v-if="waitingFor" class="mt-3 text-quiet">Waits for {{ waitingFor }}.</p>
      <p v-if="v.decisionNote" class="mt-3 break-words">“{{ v.decisionNote }}”<span v-if="data.labels.decidedById" class="text-quiet"> {{ data.labels.decidedById }}</span></p>
      <p v-for="b in data.balances" :key="b.typeId" class="mt-3 text-quiet tabular-nums">{{ b.name }}: {{ days(b.balance) }} left<template v-if="Number(b.waiting)">, {{ Number(b.waiting) }} of them asked for</template>.</p>
      <UAlert v-if="data.conflicts.length && ['WAITING', 'APPROVED'].includes(v.state!)" class="mt-4" color="warning" variant="subtle" icon="i-lucide-users" title="Others of the team are away too">
        <template #description><p v-for="c in data.conflicts.slice(0, 6)" :key="c.day">{{ formatDate(c.day) }}: {{ c.names.join(', ') }}</p></template>
      </UAlert>
      <div v-if="data.mayDecide || data.mayTakeBack || (type === 'hr.claim' && v.state === 'APPROVED' && can('hr.claim.repay'))" class="mt-5 flex flex-wrap gap-2">
        <template v-if="data.mayDecide"><UButton icon="i-lucide-check" :loading="form.busy.value" @click="decide(true)">Approve</UButton><UButton color="neutral" variant="outline" icon="i-lucide-x" @click="refusing = true">Do not approve</UButton></template>
        <UButton v-if="data.mayTakeBack" color="neutral" variant="outline" @click="takeBack">Take back</UButton>
        <UButton v-if="type === 'hr.claim' && v.state === 'APPROVED' && can('hr.claim.repay')" icon="i-lucide-banknote" @click="paying = true">Mark as paid back</UButton>
      </div>
    </section>
    <ReceiptList v-if="type === 'hr.claim'" :claim="id" :receipts="data.receipts" :change="data.own && ['DRAFT', 'REFUSED'].includes(v.state!)" />
    <ModalDialog v-if="refusing" title="Do not approve" @close="refusing = false">
      <form class="space-y-4" novalidate @submit.prevent="decide(false)">
        <FormField v-slot="x" label="Why?" required :error="form.fields.value.note ?? form.problem.value"><textarea :id="x.id" v-model="note" class="input min-h-24" :aria-invalid="x.invalid" :aria-describedby="x.describedby" /></FormField>
        <UButton type="submit" :loading="form.busy.value">Send</UButton>
      </form>
    </ModalDialog>
    <ModalDialog v-if="paying" title="Mark as paid back" @close="paying = false">
      <form class="space-y-4" novalidate @submit.prevent="repaid">
        <p class="text-sm">{{ formatMoney(v.total, v.currency ?? company?.currencyCode) }} to {{ data.labels.employeeId }}. This only writes it down, also in the books; it sends no money.</p>
        <TextField v-model="pay.on" label="Paid on" type="date" :error="form.fields.value.on" />
        <FormField v-slot="x" label="How" :error="form.fields.value.how"><select :id="x.id" v-model="pay.how" class="input"><option value="BANK">Bank</option><option value="CASH">Cash</option><option value="WALLET">Mobile wallet</option><option value="PAYROLL">With the wages</option></select></FormField>
        <FormField v-if="can('accounting.account.view')" v-slot="x" label="Paid from" :error="form.fields.value.bankId" help="Empty: the usual account."><LinkInput :id="x.id" v-model="pay.bankId" link-to="accounting.account" where="kind=BANK" :invalid="x.invalid" :describedby="x.describedby" /></FormField>
        <TextField v-model="pay.reference" label="Payment reference" maxlength="200" :error="form.fields.value.reference" />
        <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
        <UButton type="submit" :loading="form.busy.value">Save</UButton>
      </form>
    </ModalDialog>
  </template>
</template>
