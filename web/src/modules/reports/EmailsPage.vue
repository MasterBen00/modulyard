<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { reactive, ref } from 'vue'
import { useRoute } from 'vue-router'
import { get, post, put, remove } from '../../core/api'
import { formatDate } from '../../core/format'
import { can, me } from '../../core/session'
import { useForm } from '../../core/ui/form'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import PageHeader from '../../core/ui/PageHeader.vue'
import { attempt } from '../../core/ui/toast'
import { PRESETS, presetTitle, reportsQuery, savedQuery } from './reports'

interface Mail { id: string; mine: boolean; owner: string; title: string; report: string | null; savedId: string | null; answers: Record<string, string>; preset: string; format: string; every: string; onDay: number | null; receivers: string[]; names: string[]; place: string; paused: boolean; lastOn: string | null; problem: string | null }
const client = useQueryClient()
const route = useRoute()
const { data, error } = useQuery({ queryKey: ['report-emails'], queryFn: () => get<Mail[]>('/api/report-emails') })
const reports = useQuery(reportsQuery)
const saved = useQuery(savedQuery)
const people = useQuery({ queryKey: ['report-people'], queryFn: () => get<{ id: string; name: string }[]>('/api/report-emails/people') })
const days = ['Monday', 'Tuesday', 'Wednesday', 'Thursday', 'Friday', 'Saturday', 'Sunday']
const when = (m: Pick<Mail, 'every' | 'onDay'>) => (m.every === 'DAILY' ? 'Every morning' : m.every === 'WEEKLY' ? `Every ${days[m.onDay! - 1]}` : `Every month on day ${m.onDay}`)

const { from: _f, to: _t, on: _o, report: asked, saved: askedSaved, ...given } = route.query as Record<string, string>
const blank = () => ({ id: '', subject: askedSaved ?? asked ?? '', answers: asked ? given : {}, preset: 'LAST_MONTH', format: 'PDF', every: 'MONTHLY', onDay: 1 as number | null, receivers: [me.value!.userId] as string[], paused: false, place: 'EMAIL' })
const form = reactive(blank())
const open = ref(!!(asked || askedSaved))
const { busy, problem, fields, submit } = useForm()
const start = (m?: Mail) => { Object.assign(form, m ? { ...m, subject: m.savedId ?? m.report } : { ...blank(), subject: '', answers: {} }); open.value = true }
async function save() {
  const own = !form.subject.includes('.')
  const body = { report: own ? null : form.subject || null, savedId: own ? form.subject || null : null, answers: form.answers, preset: form.preset, format: form.format, every: form.every, onDay: form.every === 'DAILY' ? null : form.onDay, place: form.place, receivers: form.place === 'SERVER' ? [me.value!.userId] : form.receivers, paused: form.paused }
  if (await submit(() => (form.id ? put(`/api/report-emails/${form.id}`, body) : post('/api/report-emails', body)))) {
    open.value = false
    await client.invalidateQueries({ queryKey: ['report-emails'] })
  }
}
const stop = (m: Mail) => attempt(async () => { await remove(`/api/report-emails/${m.id}`); await client.invalidateQueries({ queryKey: ['report-emails'] }) }, m.mine ? 'It is not sent any more' : 'You do not get it any more')
</script>

<template>
  <PageHeader title="Reports by email" note="Sent early in the morning. Each person gets only what they may see on that day."><UButton icon="i-lucide-plus" @click="start()">Send a report</UButton></PageHeader>
  <p v-if="error" role="alert" class="text-bad">{{ error.message }}</p>
  <USkeleton v-else-if="!data" class="h-40 w-full max-w-4xl rounded-xl" />
  <UEmpty v-else-if="!data.length" icon="i-lucide-mail-check" title="No reports by email" description="Choose a report and get it every morning, week or month." class="max-w-3xl" />
  <ul v-else class="panel max-w-4xl divide-y divide-line text-sm">
    <li v-for="m in data" :key="m.id" class="flex flex-wrap items-center gap-x-4 gap-y-2 px-4 py-3">
      <div class="min-w-0 flex-1 basis-64"><p class="font-medium">{{ m.title }} <UBadge v-if="m.paused" color="neutral" variant="outline" class="ml-1 rounded-full bg-panel">Paused</UBadge></p>
        <p class="text-quiet">{{ when(m) }}, {{ presetTitle(m.preset).toLowerCase() }}, as {{ m.format === 'XLSX' ? 'Excel' : m.format }}. {{ m.place === 'SERVER' ? 'To the file server, with the rights of' : 'To' }} {{ m.names.join(', ') }}{{ m.mine ? '' : `, from ${m.owner}` }}.{{ m.lastOn ? ` Last sent ${formatDate(m.lastOn)}.` : '' }}</p>
        <p v-if="m.problem && m.mine" class="mt-1 text-bad">{{ m.problem }}</p></div>
      <UButton v-if="m.mine" color="neutral" variant="outline" @click="start(m)">Change</UButton>
      <UButton color="neutral" variant="ghost" @click="stop(m)">{{ m.mine ? 'Stop' : 'Stop for me' }}</UButton>
    </li>
  </ul>
  <ModalDialog v-if="open" :title="form.id ? 'Change this email' : 'Send a report'" @close="open = false">
    <form class="space-y-4" novalidate @submit.prevent="save">
      <FormField v-slot="f" label="Report" required :error="fields.report"><select :id="f.id" v-model="form.subject" class="input" :aria-invalid="f.invalid" :aria-describedby="f.describedby"><option value="" disabled>Choose…</option><optgroup v-if="saved.data.value?.length" label="Built here"><option v-for="r in saved.data.value" :key="r.id" :value="r.id">{{ r.name }}</option></optgroup><optgroup label="Ready-made"><option v-for="r in (reports.data.value ?? []).filter((x) => !x.questions.some((q) => q.required && !['from', 'to', 'on'].includes(q.name)) || x.key === form.subject)" :key="r.key" :value="r.key">{{ r.title }}</option></optgroup></select></FormField>
      <div class="grid grid-cols-2 gap-4">
        <FormField v-slot="f" label="How often"><select :id="f.id" v-model="form.every" class="input" @change="form.onDay = form.every === 'DAILY' ? null : 1"><option value="DAILY">Every day</option><option value="WEEKLY">Every week</option><option value="MONTHLY">Every month</option></select></FormField>
        <FormField v-if="form.every !== 'DAILY'" v-slot="f" label="On" :error="fields.onDay"><select :id="f.id" v-model="form.onDay" class="input"><template v-if="form.every === 'WEEKLY'"><option v-for="(d, i) in days" :key="d" :value="i + 1">{{ d }}</option></template><template v-else><option v-for="i in 28" :key="i" :value="i">Day {{ i }}</option></template></select></FormField>
        <FormField v-slot="f" label="About"><select :id="f.id" v-model="form.preset" class="input"><option v-for="[key, title] in PRESETS" :key="key" :value="key">{{ title }}</option></select></FormField>
        <FormField v-slot="f" label="As"><select :id="f.id" v-model="form.format" class="input"><option value="PDF">PDF</option><option value="XLSX">Excel</option><option value="CSV">CSV</option></select></FormField>
      </div>
      <FormField v-if="can('reports.share') || form.place === 'SERVER'" v-slot="f" label="Where to" :error="fields.place" :help="form.place === 'SERVER' ? 'The folder for files we put on the connected SFTP server. It holds what you may see.' : undefined"><select :id="f.id" v-model="form.place" class="input" :aria-describedby="f.describedby"><option value="EMAIL">By email</option><option value="SERVER">On our file server</option></select></FormField>
      <fieldset v-if="form.place === 'EMAIL'"><legend class="mb-1.5 text-sm font-medium">To</legend><div class="max-h-40 space-y-1 overflow-y-auto"><label v-for="p in people.data.value" :key="p.id" class="flex items-center gap-2 py-0.5 text-sm"><input v-model="form.receivers" type="checkbox" :value="p.id" />{{ p.name }}</label></div><p v-if="fields.receivers" class="mt-1 text-sm text-bad">{{ fields.receivers }}</p></fieldset>
      <label v-if="form.id" class="flex items-center gap-2 text-sm"><input v-model="form.paused" type="checkbox" />Pause it</label>
      <p v-if="problem && !Object.keys(fields).length" role="alert" class="text-sm text-bad">{{ problem }}</p>
      <UButton type="submit" :loading="busy">{{ form.id ? 'Save' : 'Send it regularly' }}</UButton>
    </form>
  </ModalDialog>
</template>
