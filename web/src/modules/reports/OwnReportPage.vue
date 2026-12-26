<script setup lang="ts">
import { keepPreviousData, useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { get, remove } from '../../core/api'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import PageHeader from '../../core/ui/PageHeader.vue'
import { can } from '../../core/session'
import { attempt, toast } from '../../core/ui/toast'
import ReportChart from './charts/ReportChart.vue'
import OutsideDialog from './OutsideDialog.vue'
import PeriodPicker, { type Days } from './PeriodPicker.vue'
import { type OwnMade, type Saved } from './reports'
import ReportTable from './ReportTable.vue'

const route = useRoute()
const router = useRouter()
const client = useQueryClient()
const id = computed(() => route.params.id as string)
const saved = useQuery({ queryKey: computed(() => ['saved-reports', id.value]), queryFn: () => get<Saved>(`/api/saved-reports/${id.value}`), retry: false })
const days = computed<Days>({
  get: () => { const p = saved.data.value?.definition.period; return { preset: (route.query.preset as string) || p?.preset || 'THIS_MONTH', from: (route.query.from as string) || p?.from || null, to: (route.query.to as string) || p?.to || null } },
  set: (d) => router.replace({ query: { preset: d.preset, ...(d.preset === 'CUSTOM' ? { from: d.from ?? undefined, to: d.to ?? undefined } : {}) } }),
})
const asked = computed(() => new URLSearchParams(saved.data.value?.definition.period ? Object.entries(days.value).filter((e): e is [string, string] => !!e[1]) : []).toString())
const made = useQuery({ queryKey: computed(() => ['list', 'own', id.value, saved.data.value?.version, asked.value]), queryFn: () => get<OwnMade>(`/api/saved-reports/${id.value}/made?${asked.value}`), enabled: computed(() => !!saved.data.value && (days.value.preset !== 'CUSTOM' || (!!days.value.from && !!days.value.to))), placeholderData: keepPreviousData, retry: false })
const file = (format: string) => `/api/saved-reports/${id.value}/file?format=${format}&${asked.value}`
const asking = ref(false)
const feeding = ref(false)
const outside = ref(false)
const feed = computed(() => location.origin + file('csv').replace(/&$/, ''))
async function copy() { await navigator.clipboard.writeText(feed.value).then(() => toast('Address copied'), () => toast('Copying did not work. Select the address and copy it.', true)) }
const drop = () => attempt(async () => {
  await remove(`/api/saved-reports/${id.value}`)
  await router.push('/reports')
  await client.invalidateQueries({ queryKey: ['saved-reports'] })
}, 'Report removed')
</script>

<template>
  <PageHeader :title="saved.data.value?.name ?? 'Report'" :note="saved.data.value?.about ?? undefined" :back="{ to: '/reports', title: 'Reports' }">
    <template v-if="saved.data.value">
      <UButton color="neutral" variant="outline" icon="i-lucide-file-spreadsheet" external :to="file('xlsx')">Excel</UButton>
      <UButton color="neutral" variant="outline" icon="i-lucide-printer" external :to="file('pdf')" target="_blank">PDF</UButton>
      <UButton color="neutral" variant="outline" icon="i-lucide-pencil" :to="`/reports/build/${id}`">{{ saved.data.value.mine ? 'Change' : 'Copy and change' }}</UButton>
      <UDropdownMenu :items="[[{ label: 'Send by email', icon: 'i-lucide-mail', to: { path: '/report-emails', query: { saved: id } } }, { label: 'Download as CSV', icon: 'i-lucide-file-down', external: true, to: file('csv') }, ...(can('reports.share') ? [{ label: 'Show on other pages', icon: 'i-lucide-code-xml', onSelect: () => { outside = true } }] : []), { label: 'For other programs', icon: 'i-lucide-plug', onSelect: () => { feeding = true } }], saved.data.value.mine ? [{ label: 'Remove', icon: 'i-lucide-trash-2', onSelect: () => { asking = true } }] : []]" :content="{ align: 'end' }"><UButton color="neutral" variant="outline" icon="i-lucide-ellipsis" aria-label="More" /></UDropdownMenu>
    </template>
  </PageHeader>
  <p v-if="saved.error.value ?? made.error.value" role="alert" class="panel p-5 text-sm">{{ (saved.error.value ?? made.error.value)!.message }}</p>
  <template v-else-if="saved.data.value">
    <PeriodPicker v-if="saved.data.value.definition.period" v-model="days" class="mb-4" />
    <USkeleton v-if="!made.data.value" class="h-72 w-full rounded-xl" />
    <div v-else :class="made.isPlaceholderData.value && 'opacity-50'">
      <div v-if="saved.data.value.definition.look !== 'TABLE'" class="panel mb-6 p-5" :class="['BAR', 'FUNNEL'].includes(saved.data.value.definition.look) && 'max-w-3xl'"><ReportChart :result="made.data.value.result" :look="saved.data.value.definition.look" :most="12" /></div>
      <ReportTable :result="made.data.value.result" :made-at="made.data.value.madeAt" />
    </div>
  </template>
  <OutsideDialog v-if="outside" :report="id" :name="saved.data.value?.name ?? ''" @close="outside = false" />
  <ModalDialog v-if="feeding" title="For other programs" @close="feeding = false">
    <div class="space-y-3 text-sm">
      <p>A reporting tool such as Power BI can read this report from here whenever it wants fresh numbers:</p>
      <p class="rounded-lg bg-raised p-3 font-mono text-xs break-all select-all">{{ feed }}</p>
      <p>It must send the header <code>Authorization: Bearer</code> with an API key. <RouterLink v-if="can('platform.api_keys.manage')" class="link" to="/settings/api-keys">Make a key</RouterLink><template v-else>Ask your administrator for a key</template>, and give it a role that may only look. The key sees only what its role and its owner may see.</p>
      <UButton color="neutral" variant="outline" icon="i-lucide-copy" @click="copy">Copy address</UButton>
    </div>
  </ModalDialog>
  <ModalDialog v-if="asking" title="Remove this report?" @close="asking = false">
    <p class="mb-4 text-sm">Only the report is removed. The records in it stay.</p>
    <div class="flex gap-2"><UButton color="error" @click="drop">Remove report</UButton><UButton color="neutral" variant="ghost" @click="asking = false">Keep it</UButton></div>
  </ModalDialog>
</template>
