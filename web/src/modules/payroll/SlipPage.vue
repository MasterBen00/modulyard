<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { useRoute } from 'vue-router'
import { download, get, post, Problem } from '../../core/api'
import RecordSide from '../../core/records/RecordSide.vue'
import { typesQuery } from '../../core/records/types'
import { can } from '../../core/session'
import PageHeader from '../../core/ui/PageHeader.vue'
import { attempt } from '../../core/ui/toast'
import { SALARY, type Paper } from './payroll'
import SlipView from './SlipView.vue'
import StateBadge from './StateBadge.vue'

const route = useRoute()
const id = computed(() => route.params.id as string)
const others = can(SALARY) && can('payroll.payslip.view')
// People come from the run on purpose. From anywhere else they are told first that a look is written down.
const opened = ref(route.query.open === '1')
const busy = ref(false)
const { data: types } = useQuery(typesQuery)
const type = computed(() => types.value?.find((t) => t.key === 'payroll.payslip'))
const { data: mine, isPending } = useQuery({
  queryKey: computed(() => ['payroll', 'mine', id.value]), retry: false,
  queryFn: async () => { try { return await get<Paper>(`/api/payroll/me/slips/${id.value}`) } catch (e) { if (e instanceof Problem && [403, 404].includes(e.status)) return null; throw e } },
})
// Never asked again by itself, as each time is one more look in the log.
const { data: theirs, error } = useQuery({ queryKey: computed(() => ['payroll-slip', id.value]), queryFn: () => post<Paper>(`/api/payroll/slips/${id.value}`), enabled: computed(() => !isPending.value && !mine.value && others && opened.value), staleTime: 60_000, retry: false, refetchOnWindowFocus: false, refetchOnReconnect: false })
const paper = computed(() => mine.value ?? theirs.value)
async function pdf() {
  busy.value = true
  await attempt(() => (mine.value ? download('GET', `/api/payroll/me/slips/${id.value}/pdf`, undefined, `${paper.value!.name}.pdf`) : download('POST', `/api/payroll/slips/${id.value}/pdf`, {}, `${paper.value!.name}.pdf`)))
  busy.value = false
}
</script>

<template>
  <PageHeader :title="paper?.name ?? 'Payslip'" :note="paper && paper.number !== 'Draft' ? paper.number : undefined" :back="mine ? { to: '/payroll/me', title: 'My payslips' } : paper ? { to: `/r/payroll.run/${paper.runId}`, title: 'Pay run' } : others ? { to: '/r/payroll.payslip', title: 'Payslips' } : undefined">
    <template v-if="paper" #beside><StateBadge :state="paper.state" /></template>
    <UButton v-if="paper" color="neutral" variant="outline" icon="i-lucide-download" :loading="busy" @click="pdf">PDF</UButton>
  </PageHeader>
  <p v-if="error" role="alert" class="text-bad">{{ error.message }}</p>
  <div v-else-if="isPending || (opened && others && !paper)" class="space-y-6" aria-label="Loading"><USkeleton class="h-24 rounded-xl" /><USkeleton class="h-72 rounded-xl" /></div>
  <div v-else class="grid grid-cols-1 items-start gap-6" :class="others && 'xl:grid-cols-[minmax(0,1fr)_23rem]'">
    <SlipView v-if="paper" class="min-w-0" :slip="paper.slip" />
    <UEmpty v-else-if="others" icon="i-lucide-lock" title="This is somebody's pay" description="Each look is written down, and the person can see who looked." :actions="[{ label: 'Open the payslip', onClick: () => { opened = true } }]" />
    <UEmpty v-else icon="i-lucide-lock" title="This payslip is not yours" description="Under My payslips you find your own." :actions="[{ label: 'My payslips', to: '/payroll/me' }]" />
    <div v-if="others && type" class="min-w-0"><RecordSide :key="id" :type :id /></div>
  </div>
</template>
