<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref, watch } from 'vue'
import { get, post, put } from '../../core/api'
import { formatMoment, formatNumber } from '../../core/format'
import { can } from '../../core/session'
import type { Rec, RecordType } from '../../core/records/types'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import { useForm } from '../../core/ui/form'
import { attempt, toast } from '../../core/ui/toast'
import { useRouter } from 'vue-router'
import type { Issue } from './blocks'
import PeopleCounts from './PeopleCounts.vue'
import { campaignQuery, percent } from './results'

const props = defineProps<{ type: RecordType; record: Rec }>()
const id = props.record.id
const router = useRouter()
const client = useQueryClient()
const { data } = useQuery(campaignQuery(id))
const draft = computed(() => props.record.values.state === 'DRAFT')
const { data: check, error: checkError } = useQuery({ queryKey: computed(() => ['marketing-check', id, props.record.version]), queryFn: () => get<{ ready: boolean; issues: Issue[]; people: Record<string, number> | null }>(`/api/m/marketing/campaigns/${id}/check`), enabled: draft })
const refresh = () => Promise.all([client.invalidateQueries({ queryKey: ['marketing-campaign', id] }), client.invalidateQueries({ queryKey: ['record', 'marketing.campaign', id] }), client.invalidateQueries({ queryKey: ['list'] })])
// The sending goes on in the background, so the page follows when the state changes.
watch(() => data.value?.state, (state) => { if (state && state !== props.record.values.state) void refresh() })

const planning = ref(false)
const later = ref(false)
const at = ref('')
const form = useForm()
async function start() {
  if (!(await form.submit(() => post(`/api/m/marketing/campaigns/${id}/schedule`, { sendAt: later.value ? at.value || null : null })))) return
  planning.value = false
  toast(later.value ? 'Planned' : 'Started')
  await refresh()
}
const choose = async (letter: string) => { if (await attempt(() => post(`/api/m/marketing/campaigns/${id}/winner`, { letter }), `The others get version ${letter}`)) await refresh() }
async function copy() {
  await attempt(async () => { const made = await post<{ id: string }>(`/api/m/marketing/campaigns/${id}/copy`); await client.invalidateQueries({ queryKey: ['list'] }); await router.push(`/r/marketing.campaign/${made.id}`) }, 'This is the copy')
}
const costing = ref(false)
const cost = ref('')
const note = ref('')
const costForm = useForm()
function openCost() { cost.value = data.value?.cost ?? ''; note.value = data.value?.note ?? ''; costing.value = true }
async function saveCost() {
  if (!(await costForm.submit(() => put(`/api/m/marketing/campaigns/${id}/cost`, { cost: String(cost.value).trim() || null, note: note.value })))) return
  costing.value = false
  toast('Saved')
  await refresh()
}
const numbers = computed(() => { const a = data.value!.all; return [['Sent', a.sent, ''], ['Clicked', a.clicked, percent(a.clicked, a.delivered)], ['Replied', a.replied, percent(a.replied, a.delivered)], ['Left', a.left, percent(a.left, a.delivered)], ['Came back', a.bounced, percent(a.bounced, a.sent)]] as const })
</script>

<template>
  <section class="panel space-y-3 p-4 text-sm" aria-label="Email">
    <h2 class="font-semibold">Email</h2>
    <template v-if="data">
      <p v-for="(subject, letter) in data.subjects" v-show="data.test || letter === 'A'" :key="letter" class="break-words"><span v-if="data.test" class="text-quiet">{{ letter }}: </span>{{ subject || 'No subject yet' }}</p>
      <p v-if="!Object.keys(data.subjects).length" class="text-quiet">Write what people will read.</p>
    </template>
    <div class="flex flex-wrap gap-2">
      <UButton :to="`/marketing/design/campaign/${id}`" :color="draft ? 'primary' : 'neutral'" :variant="draft ? 'solid' : 'outline'" icon="i-lucide-pencil-ruler">{{ draft ? 'Design the email' : 'Look at the email' }}</UButton>
      <UButton v-if="type.canCreate" color="neutral" variant="outline" icon="i-lucide-copy" @click="copy">Copy campaign</UButton>
    </div>
  </section>

  <section v-if="draft && !record.archived" class="panel space-y-3 p-4 text-sm" aria-label="Before sending">
    <h2 class="font-semibold">Before sending</h2>
    <p v-if="data?.stopReason" class="text-bad">{{ data.stopReason }}</p>
    <p v-if="checkError" role="alert" class="text-bad">{{ checkError.message }}</p>
    <USkeleton v-else-if="!check" class="h-20 w-full" aria-label="Loading" />
    <template v-else>
      <PeopleCounts v-if="check.people && record.values.audienceId" :counts="check.people" />
      <ul v-if="check.issues.length" class="space-y-2"><li v-for="(x, i) in check.issues" :key="i" class="flex gap-2"><UIcon :name="x.stop ? 'i-lucide-circle-x' : 'i-lucide-triangle-alert'" class="mt-0.5 size-4 shrink-0" :class="x.stop ? 'text-bad' : 'text-warning'" /><span class="min-w-0 break-words"><template v-if="x.letter && data?.test">Version {{ x.letter }}. </template>{{ x.text }}</span></li></ul>
      <p v-else class="flex gap-2"><UIcon name="i-lucide-circle-check" class="mt-0.5 size-4 shrink-0 text-success" />Everything is filled in.</p>
      <RouterLink v-if="can('marketing.settings.manage') && check.issues.some((x) => x.text.includes('settings'))" to="/marketing/settings" class="link block">Open the marketing settings</RouterLink>
      <UButton v-if="can('marketing.campaign.send')" icon="i-lucide-send" :disabled="!check.ready" @click="planning = true">{{ record.values.forJourneys ? 'Make it ready' : 'Send or plan' }}</UButton>
      <p v-else class="text-quiet">Somebody with the right to send campaigns has to start it.</p>
    </template>
  </section>

  <section v-if="!draft && data" class="panel space-y-3 p-4 text-sm" aria-label="Results">
    <h2 class="font-semibold">Results</h2>
    <p v-if="data.state === 'SCHEDULED'">It starts on <b class="font-medium">{{ formatMoment(data.sendAt) }}</b> ({{ data.timeZone }}). Who gets it is worked out then.</p>
    <p v-if="data.stopReason" :class="data.state === 'PAUSED' ? 'text-bad' : 'text-quiet'">{{ data.stopReason }}</p>
    <template v-if="data.startedAt">
      <div v-if="data.state !== 'SENT'"><div class="mb-1 flex justify-between text-quiet"><span>{{ formatNumber(data.all.people - data.all.waiting) }} of {{ formatNumber(data.all.people) }} done</span><span v-if="data.state === 'SENDING'">Sending</span></div><progress class="h-1.5 w-full overflow-hidden rounded-full accent-brand" :value="data.all.people - data.all.waiting" :max="data.all.people || 1" aria-label="Progress" /></div>
      <dl class="space-y-1"><div v-for="[title, value, part] in numbers" :key="title" class="flex justify-between gap-3"><dt class="text-quiet">{{ title }}</dt><dd class="tabular-nums">{{ formatNumber(value) }}<span v-if="part" class="text-quiet"> · {{ part }}</span></dd></div></dl>
      <template v-if="data.state === 'CHOOSING'">
        <p v-if="data.chooseAt">The test is sent. The version with the most clicks goes to the others on {{ formatMoment(data.chooseAt) }}.</p>
        <p v-else>The test is sent. Which version do the others get?</p>
        <div v-if="can('marketing.campaign.send')" class="flex flex-wrap gap-2"><UButton v-for="v in data.versions" :key="v.letter!" color="neutral" variant="outline" @click="choose(v.letter!)">{{ v.letter }}, {{ percent(v.clicked, v.delivered) || '0%' }} clicked</UButton></div>
      </template>
      <UButton :to="`/marketing/results/${id}`" color="neutral" variant="outline" icon="i-lucide-chart-no-axes-column">Results, who and why</UButton>
    </template>
    <UButton v-if="type.canEdit" color="neutral" variant="ghost" icon="i-lucide-coins" @click="openCost">Change cost or note</UButton>
  </section>

  <ModalDialog v-if="planning" title="Send this campaign" @close="planning = false">
    <form class="space-y-4 text-sm" novalidate @submit.prevent="start">
      <fieldset class="space-y-2"><legend class="sr-only">When</legend>
        <label class="flex items-center gap-2.5"><input v-model="later" type="radio" :value="false" class="size-4 accent-brand" />Now</label>
        <label class="flex items-center gap-2.5"><input v-model="later" type="radio" :value="true" class="size-4 accent-brand" />At a later moment</label>
      </fieldset>
      <FormField v-if="later" v-slot="x" label="Day and time" :error="form.fields.value.sendAt" :help="`In your company's time zone, ${data?.timeZone}.`"><input :id="x.id" v-model="at" type="datetime-local" class="input" :aria-invalid="x.invalid" :aria-describedby="x.describedby" /></FormField>
      <p v-if="record.values.forJourneys">It then waits for journeys, which send it to one person at a time. A journey that starts makes its own mails ready too.</p>
      <p v-else-if="check?.people">{{ formatNumber(check.people.INCLUDED ?? 0) }} {{ check.people.INCLUDED === 1 ? 'person gets' : 'people get' }} it as things are now. Mail that left cannot be called back.</p>
      <p v-if="form.problem.value && !form.fields.value.sendAt" role="alert" class="text-bad">{{ form.problem.value }}</p>
      <UButton type="submit" icon="i-lucide-send" :disabled="later && !at" :loading="form.busy.value">{{ later ? 'Plan it' : 'Send now' }}</UButton>
    </form>
  </ModalDialog>
  <ModalDialog v-if="costing" title="Cost and note" @close="costing = false">
    <form class="space-y-4" novalidate @submit.prevent="saveCost">
      <FormField v-slot="x" label="Cost" :error="costForm.fields.value.cost" help="What you paid for it, such as pictures or the mail provider."><input :id="x.id" v-model="cost" inputmode="decimal" class="input" :aria-invalid="x.invalid" :aria-describedby="x.describedby" /></FormField>
      <FormField v-slot="x" label="Note"><textarea :id="x.id" v-model="note" class="input min-h-24" /></FormField>
      <p v-if="costForm.problem.value && !costForm.fields.value.cost" role="alert" class="text-sm text-bad">{{ costForm.problem.value }}</p>
      <UButton type="submit" :loading="costForm.busy.value">Save</UButton>
    </form>
  </ModalDialog>
</template>
