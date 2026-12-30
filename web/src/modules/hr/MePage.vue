<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get, post, put } from '../../core/api'
import { formatDate, formatMoment, formatMoney } from '../../core/format'
import { can } from '../../core/session'
import PageHeader from '../../core/ui/PageHeader.vue'
import { attempt } from '../../core/ui/toast'
import DetailsPanel from './DetailsPanel.vue'
import { contractKinds, days, jobKinds, useRefresh, wageKinds, type Balance, type Request, type Step } from './hr'
import LeaveDialog from './LeaveDialog.vue'
import SurveysBox from './SurveysBox.vue'
import RequestList from './RequestList.vue'
import TimeTable from './TimeTable.vue'

interface Terms { id: string; startsOn: string; endsOn: string | null; kind: string; wageKind: string; probationEndsOn: string | null; confirmedOn: string | null }
interface Me {
  id: string; name: string; code: string; position: string | null; department: string | null; branch: string | null; manager: string | null; joinedOn: string; clockedInAt: string | null; balances: Balance[]
  jobs: { startsOn: string; kind: string; position: string | null; department: string | null; branch: string | null; manager: string | null }[]; contracts: Terms[]; documents: { id: string; name: string; expiresOn: string | null }[]; steps: Step[]; requests: Request[]; team: boolean
}
const refresh = useRefresh()
const { data: me, error } = useQuery({ queryKey: ['hr', 'me'], queryFn: () => get<Me>('/api/hr/me'), retry: false })
const about = computed(() => [me.value?.code, me.value?.position, me.value?.department, me.value?.branch, me.value?.manager && `works for ${me.value.manager}`].filter(Boolean).join(', '))
const asking = ref(false)
const busy = ref(false)
async function punch() {
  busy.value = true
  const direction = me.value!.clockedInAt ? 'OUT' : 'IN'
  await attempt(() => post('/api/hr/me/punch', { direction, key: crypto.randomUUID?.() ?? String(Math.random()) }), direction === 'IN' ? 'You arrived' : 'You left')
  await refresh()
  busy.value = false
}
async function done(step: Step) { if (await attempt(() => put(`/api/hr/steps/${step.id}/done`, { done: true }), 'Done')) await refresh() }
const { data: benefits } = useQuery({ queryKey: ['hr', 'my-benefits'], queryFn: () => get<{ id: string; name: string; provider: string | null; memberNo: string | null; until: string | null; about: string | null; family: string[] }[]>('/api/hr/me/benefits'), retry: false })
const wage = ref<{ terms: Terms; amount: string | null; currency: string | null }[] | null>(null)
const showWage = () => attempt(async () => { wage.value = await get('/api/hr/me/wage') })
const wageOf = (id: string) => wage.value?.find((w) => w.terms.id === id)
</script>

<template>
  <PageHeader title="My HR" :note="about || undefined" />
  <UEmpty v-if="error" class="panel py-14" variant="naked" icon="i-lucide-circle-user-round" title="Not ready yet" :description="error.message" :actions="can('hr.employee.create') ? [{ label: 'Open employees', to: '/r/hr.employee' }] : undefined" />
  <div v-else-if="!me" class="space-y-6" aria-label="Loading"><USkeleton class="h-24 rounded-xl" /><USkeleton class="h-72 rounded-xl" /></div>
  <div v-else class="grid grid-cols-1 items-start gap-6 xl:grid-cols-[minmax(0,1fr)_23rem]">
    <div class="min-w-0 space-y-6">
      <section class="panel flex flex-wrap items-center justify-between gap-4 p-5" aria-label="Clock">
        <p class="min-w-0"><span class="block font-semibold">{{ me.clockedInAt ? 'You are at work' : 'You are not at work' }}</span><span class="block text-sm text-quiet">{{ me.clockedInAt ? `Since ${formatMoment(me.clockedInAt)}` : 'Press the button when you arrive.' }}</span></p>
        <UButton size="lg" class="w-full justify-center sm:w-auto" :color="me.clockedInAt ? 'neutral' : 'primary'" :variant="me.clockedInAt ? 'outline' : 'solid'" :icon="me.clockedInAt ? 'i-lucide-log-out' : 'i-lucide-log-in'" :loading="busy" @click="punch">{{ me.clockedInAt ? 'I am leaving' : 'I am here' }}</UButton>
      </section>
      <SurveysBox />
      <section v-if="me.steps.length" class="panel" aria-label="To do">
        <h2 class="border-b border-line px-5 py-3 font-semibold">To do</h2>
        <ul class="divide-y divide-line"><li v-for="s in me.steps" :key="s.id" class="flex items-center gap-3 px-5 py-3 text-sm"><span class="min-w-0 flex-1"><span class="block font-medium break-words">{{ s.name }}</span><span class="block text-quiet">{{ s.employee }}, by {{ formatDate(s.dueOn) }}</span></span><UButton size="sm" color="neutral" variant="outline" :aria-label="`Done: ${s.name}`" @click="done(s)">Done</UButton></li></ul>
      </section>
      <TimeTable :employee="me.id" own />
      <section class="panel" aria-label="My requests">
        <div class="flex flex-wrap items-center justify-between gap-2 border-b border-line px-5 py-3"><h2 class="font-semibold">My requests</h2><UButton size="sm" color="neutral" variant="outline" icon="i-lucide-receipt" to="/hr/claim/new">Claim expenses</UButton></div>
        <p v-if="!me.requests.length" class="p-5 text-sm text-quiet">Leave, corrections and expenses you ask for are shown here.</p>
        <RequestList v-else :requests="me.requests" />
      </section>
    </div>
    <div class="min-w-0 space-y-6">
      <section class="panel p-5" aria-label="Leave">
        <div class="flex items-center justify-between gap-2"><h2 class="font-semibold">Leave</h2><UButton size="sm" icon="i-lucide-plus" :disabled="!me.balances.length" @click="asking = true">Ask for leave</UButton></div>
        <p v-if="!me.balances.length" class="mt-3 text-sm text-quiet">Your company has not set up any leave yet.</p>
        <ul class="mt-3 divide-y divide-line text-sm">
          <li v-for="b in me.balances" :key="b.typeId" class="py-2.5 last:pb-0">
            <span class="flex justify-between gap-3 font-medium"><span class="min-w-0 break-words">{{ b.name }}</span><span class="shrink-0 tabular-nums">{{ b.mayOverdraw && !Number(b.earned) ? 'No limit' : days(b.balance) }}</span></span>
            <span class="block text-quiet tabular-nums">Earned {{ Number(b.earned) }}, used {{ Number(b.used) }}, expired {{ Number(b.expired) }}<template v-if="Number(b.waiting)">, waiting {{ Number(b.waiting) }}</template></span>
          </li>
        </ul>
      </section>
      <section class="panel p-5 text-sm" aria-label="My job">
        <div class="flex items-center justify-between gap-2"><h2 class="font-semibold">My job</h2><UButton v-if="me.contracts.length && !wage" size="sm" color="neutral" variant="outline" @click="showWage">Show my wage</UButton></div>
        <ul class="mt-3 space-y-3">
          <li v-for="c in me.contracts" :key="c.id"><span class="flex justify-between gap-3"><span class="font-medium">{{ contractKinds[c.kind] }} contract</span><span v-if="wage" class="tabular-nums">{{ wageOf(c.id)?.amount ? `${formatMoney(wageOf(c.id)!.amount, wageOf(c.id)!.currency!)} ${wageKinds[c.wageKind]}` : 'Not filled in' }}</span></span><span class="block text-quiet">{{ formatDate(c.startsOn) }}{{ c.endsOn ? ` to ${formatDate(c.endsOn)}` : ' until further notice' }}<template v-if="c.probationEndsOn && !c.confirmedOn">, probation until {{ formatDate(c.probationEndsOn) }}</template></span></li>
        </ul>
        <h3 class="mt-4 border-t border-line pt-4 font-medium">History</h3>
        <ul class="mt-2 space-y-2"><li v-for="(j, i) in me.jobs" :key="i"><span class="block">{{ jobKinds[j.kind] }}<template v-if="j.position">, {{ j.position }}</template></span><span class="block text-quiet">{{ formatDate(j.startsOn) }}<template v-if="j.department">, {{ j.department }}</template></span></li></ul>
        <template v-if="me.documents.length"><h3 class="mt-4 border-t border-line pt-4 font-medium">Documents HR keeps</h3><ul class="mt-2 space-y-1.5"><li v-for="d in me.documents" :key="d.id" class="flex justify-between gap-3"><span class="min-w-0 break-words">{{ d.name }}</span><span v-if="d.expiresOn" class="shrink-0 text-quiet">until {{ formatDate(d.expiresOn) }}</span></li></ul></template>
      </section>
      <section v-if="benefits?.length" class="panel p-5 text-sm" aria-label="My benefits">
        <h2 class="font-semibold">My benefits</h2>
        <ul class="mt-3 divide-y divide-line">
          <li v-for="b in benefits" :key="b.id" class="py-2.5 last:pb-0">
            <p class="font-medium break-words">{{ b.name }}</p>
            <p class="text-quiet">{{ [b.provider, b.memberNo && `Member number ${b.memberNo}`, b.until && `Until ${formatDate(b.until)}`, b.family.length && `Also covers ${b.family.join(', ')}`].filter(Boolean).join('. ') }}</p>
            <p v-if="b.about" class="mt-1 whitespace-pre-line break-words">{{ b.about }}</p>
          </li>
        </ul>
      </section>
      <DetailsPanel base="/api/hr/me" own :kinds="[{ kind: 'PERSONAL', edit: true }, { kind: 'IDENTITY', edit: false }, { kind: 'BANK', edit: false }]" looks="/api/hr/me/looks" />
    </div>
    <LeaveDialog v-if="asking" :balances="me.balances" @close="asking = false" />
  </div>
</template>
