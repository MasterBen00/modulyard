<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { get, post } from '../../core/api'
import { formatMoment } from '../../core/format'
import LinkInput from '../../core/records/LinkInput.vue'
import RecordSide from '../../core/records/RecordSide.vue'
import { show, type One, type RecordType } from '../../core/records/types'
import { can } from '../../core/session'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import PageHeader from '../../core/ui/PageHeader.vue'
import PageProblem from '../../core/ui/PageProblem.vue'
import { useForm } from '../../core/ui/form'
import { attempt, toast } from '../../core/ui/toast'
import AnswerBox from './AnswerBox.vue'
import CustomerPanel, { type Cover } from './CustomerPanel.vue'
import DetailsPanel from './DetailsPanel.vue'
import FollowUpPanel from './FollowUpPanel.vue'
import TargetPanel from './TargetPanel.vue'
import type { Clock } from './clock'

interface Message { id: string; kind: 'CUSTOMER' | 'REPLY' | 'NOTE'; automatic: boolean; name: string | null; email: string | null; text: string; sentTo: string | null; from: string | null; hidden: boolean; at: string }
interface Conversation { messages: Message[]; links: { id: string; number: string; subject: string; state: string }[]; clocks: Clock[]; customerPage: string | null; plan: Cover | null }

const props = defineProps<{ type: RecordType; id: string }>()
const client = useQueryClient()
const router = useRouter()
const path = `/api/records/helpdesk.ticket/${props.id}`
const desk = `/api/m/helpdesk/tickets/${props.id}`
const { data, error } = useQuery({ queryKey: ['record', 'helpdesk.ticket', props.id], queryFn: () => get<One>(path), retry: false, refetchInterval: 15_000 })
const talk = useQuery({ queryKey: ['ticket', props.id], queryFn: () => get<Conversation>(desk), retry: false, refetchInterval: 15_000 })
const record = computed(() => data.value?.record)
const values = computed(() => record.value?.values ?? {})
const text = (name: string) => show(props.type.fields.find((f) => f.name === name)!, values.value[name], record.value?.labels[name])
const live = computed(() => !!record.value && !record.value.archived && values.value.state !== 'MERGED')
const colors: Record<string, 'primary' | 'warning' | 'success' | 'neutral'> = { NEW: 'primary', OPEN: 'primary', WAITING: 'warning', SOLVED: 'success' }
const refresh = () => Promise.all([['record', 'helpdesk.ticket', props.id], ['ticket', props.id], ['list'], ['side', 'helpdesk.ticket', props.id]].map((queryKey) => client.invalidateQueries({ queryKey })))

// Actions
type Action = One['actions'][number]
const confirming = ref<Action | null>(null)
async function act(action: Action) {
  confirming.value = null
  if (await attempt(() => post(`${path}/actions/${action.key}`), `${action.title}: done`)) await refresh()
}
const first = computed(() => (data.value?.actions ?? []).filter((a) => ['take', 'solve', 'reopen'].includes(a.key)))
const start = (action: Action) => (action.confirm ? (confirming.value = action) : void act(action))
async function archive() {
  const back = record.value!.archived
  if (await attempt(() => post(`${path}/${back ? 'restore' : 'archive'}`), back ? 'Restored' : 'Archived')) await refresh()
}
const more = computed(() => [
  ...(data.value?.actions ?? []).filter((a) => !first.value.includes(a)).map((a) => ({ label: a.title, onSelect: () => start(a) })),
  ...(live.value && can('helpdesk.ticket.merge') ? [{ label: 'Merge into another ticket', onSelect: () => ask('merge') }, { label: 'Split', onSelect: () => ask('split') }, { label: 'Link to another ticket', onSelect: () => ask('link') }] : []),
  ...(talk.data.value?.customerPage ? [{ label: "Copy the customer's address", onSelect: () => void attempt(() => navigator.clipboard.writeText(talk.data.value!.customerPage!), 'Copied. Anyone with this address can read and answer this ticket.') }] : []),
  { label: 'Print', onSelect: () => void window.open(`${path}/print`, '_blank') },
  ...(props.type.canArchive ? [{ label: record.value?.archived ? 'Restore' : 'Archive', onSelect: archive }] : []),
])

// Merge, split and link
const doing = ref<'merge' | 'split' | 'link' | null>(null)
const other = ref<string | null>(null)
const subject = ref('')
const chosen = ref<string[]>([])
const form = useForm()
function ask(what: 'merge' | 'split' | 'link') {
  other.value = null
  subject.value = ''
  chosen.value = []
  form.problem.value = ''
  form.fields.value = {}
  doing.value = what
}
async function finish() {
  let to = ''
  const worked = await form.submit(async () => {
    if (doing.value === 'merge') { await post(`${desk}/merge`, { into: other.value }); to = other.value! }
    else if (doing.value === 'link') await post(`${desk}/link`, { other: other.value, on: true })
    else to = (await post<{ id: string }>(`${desk}/split`, { messages: chosen.value, subject: subject.value })).id
  })
  if (!worked) return
  toast(doing.value === 'merge' ? 'Merged. This is the ticket that is left.' : doing.value === 'link' ? 'Linked' : 'This is the new ticket')
  doing.value = null
  await refresh()
  if (to) await router.push(`/r/helpdesk.ticket/${to}`)
}
const unlink = async (id: string) => { if (await attempt(() => post(`${desk}/link`, { other: id, on: false }), 'No longer linked')) await refresh() }
const titles = { merge: 'Merge into another ticket', split: 'Split this ticket', link: 'Link to another ticket' }
watch(record, (r) => { if (r) document.title = `${r.values.number} ${r.values.subject}` })
</script>

<template>
  <PageProblem v-if="error" :text="error.message" :back="{ to: '/r/helpdesk.ticket', title: 'Tickets' }" />
  <div v-else-if="!record" class="space-y-6" aria-label="Loading"><USkeleton class="h-8 w-64" /><USkeleton class="h-72 w-full rounded-xl" /></div>
  <template v-else>
    <PageHeader :title="String(values.subject)" :back="{ to: '/r/helpdesk.ticket', title: 'Tickets' }" :note="`${values.number}. ${text('source')}, ${formatMoment(values.createdAt as string)}`">
      <template #beside>
        <UBadge :color="colors[values.state as string] ?? 'neutral'" variant="subtle" class="rounded-full">{{ text('state') }}</UBadge>
        <UBadge v-if="values.escalated" color="error" variant="subtle" class="rounded-full" icon="i-lucide-flame">Needs help now</UBadge>
        <UBadge v-if="record.archived" color="neutral" variant="outline" class="rounded-full bg-panel">Archived</UBadge>
      </template>
      <UButton v-for="a in first" :key="a.key" color="neutral" variant="outline" @click="start(a)">{{ a.title }}</UButton>
      <UDropdownMenu :items="more"><UButton color="neutral" variant="outline" trailing-icon="i-lucide-chevron-down">More</UButton></UDropdownMenu>
    </PageHeader>
    <p v-if="data?.lockReason" class="panel mb-4 flex flex-wrap items-center gap-2 px-4 py-3 text-sm"><UIcon name="i-lucide-merge" class="size-4 text-quiet" />{{ data.lockReason }} <RouterLink v-if="values.mergedIntoId" :to="`/r/helpdesk.ticket/${values.mergedIntoId}`" class="link">{{ text('mergedIntoId') }}</RouterLink></p>

    <div class="grid grid-cols-1 items-start gap-6 xl:grid-cols-[minmax(0,1fr)_23rem]">
      <div class="min-w-0 space-y-6">
        <section aria-label="Conversation" class="space-y-3">
          <p v-if="talk.error.value" role="alert" class="text-bad">{{ talk.error.value.message }}</p>
          <p v-else-if="talk.data.value && !talk.data.value.messages.length" class="panel p-5 text-sm text-quiet">No messages here.</p>
          <article v-for="m in talk.data.value?.messages" :key="m.id" class="rounded-xl border p-4 text-sm shadow-xs" :class="m.kind === 'NOTE' ? 'border-warning/40 bg-warning/10' : m.kind === 'REPLY' ? 'border-line bg-panel sm:ml-8' : 'border-line bg-panel sm:mr-8'">
            <header class="mb-2 flex flex-wrap items-center gap-x-2 gap-y-1">
              <UIcon :name="m.kind === 'NOTE' ? 'i-lucide-lock' : m.kind === 'REPLY' ? 'i-lucide-reply' : 'i-lucide-user-round'" class="size-4 text-quiet" />
              <span class="font-medium break-all">{{ m.name ?? m.email ?? (m.kind === 'CUSTOMER' ? 'Customer' : 'The system') }}</span>
              <span class="text-quiet">{{ m.kind === 'NOTE' ? 'private note' : m.automatic ? 'automatic' : m.kind === 'REPLY' ? 'answered' : 'wrote' }}, {{ formatMoment(m.at) }}</span>
            </header>
            <p class="whitespace-pre-wrap break-words">{{ m.text }}</p>
            <p v-if="m.sentTo || m.from || m.hidden || (m.kind === 'REPLY' && !m.sentTo)" class="mt-2 text-xs break-words text-quiet">
              <template v-if="m.sentTo">Sent to {{ m.sentTo }}. </template><template v-else-if="m.kind === 'REPLY'">Not sent by email. </template><template v-if="m.from">From {{ m.from }}. </template><template v-if="m.hidden">The customer of this ticket now cannot see it.</template>
            </p>
          </article>
        </section>
        <AnswerBox v-if="live && can('helpdesk.message.create') && talk.data.value" :id :email="(values.requesterEmail as string | null)" :last="talk.data.value.messages.at(-1)?.id ?? null" :refresh />
      </div>
      <div class="min-w-0 space-y-6">
        <TargetPanel v-if="talk.data.value?.clocks.length" :clocks="talk.data.value.clocks" />
        <CustomerPanel :id :plan="talk.data.value?.plan ?? null" :contact="(values.contactId as string | null)" :email="(values.requesterEmail as string | null)" :name="(values.requesterName as string | null)" />
        <FollowUpPanel :id :subject="String(values.subject ?? '')" />
        <DetailsPanel :type :one="data!" @saved="refresh" />
        <section v-if="talk.data.value?.links.length || values.splitFromId" class="panel p-5 text-sm" aria-label="Linked tickets">
          <h2 class="mb-3 font-semibold">Linked tickets</h2>
          <p v-if="values.splitFromId" class="mb-2">Split from <RouterLink :to="`/r/helpdesk.ticket/${values.splitFromId}`" class="link">{{ text('splitFromId') }}</RouterLink></p>
          <ul class="space-y-2">
            <li v-for="l in talk.data.value?.links" :key="l.id" class="flex items-start gap-2">
              <RouterLink :to="`/r/helpdesk.ticket/${l.id}`" class="link min-w-0 flex-1 break-words">{{ l.number }}: {{ l.subject }}</RouterLink>
              <UButton v-if="live && can('helpdesk.ticket.merge')" size="xs" color="neutral" variant="ghost" icon="i-lucide-x" :aria-label="`Remove the link to ${l.number}`" @click="unlink(l.id)" />
            </li>
          </ul>
        </section>
        <RecordSide :id :type />
      </div>
    </div>

    <ModalDialog v-if="confirming" :title="`${confirming.title}?`" @close="confirming = null">
      <p class="mb-4 text-sm">The customer gets no message about this. You can open the ticket again later.</p>
      <UButton @click="act(confirming)">{{ confirming.title }}</UButton>
    </ModalDialog>
    <ModalDialog v-if="doing" :title="titles[doing]" :wide="doing === 'split'" @close="doing = null">
      <form class="space-y-4 text-sm" novalidate @submit.prevent="finish">
        <template v-if="doing === 'split'">
          <FormField v-slot="x" label="Subject of the new ticket" required :error="form.fields.value.subject"><input :id="x.id" v-model="subject" class="input" maxlength="300" :aria-invalid="x.invalid" :aria-describedby="x.describedby" /></FormField>
          <fieldset>
            <legend class="mb-2 font-medium">Messages that move there</legend>
            <div class="max-h-72 space-y-2 overflow-y-auto">
              <label v-for="m in talk.data.value?.messages" :key="m.id" class="flex cursor-pointer items-start gap-2.5 rounded-lg border border-line p-3"><input v-model="chosen" type="checkbox" :value="m.id" class="mt-0.5" /><span class="min-w-0"><span class="block text-quiet">{{ m.name ?? 'The system' }}, {{ formatMoment(m.at) }}</span><span class="line-clamp-2 break-words">{{ m.text }}</span></span></label>
            </div>
          </fieldset>
        </template>
        <template v-else>
          <p v-if="doing === 'merge'">All messages move to the ticket you choose, and this one closes. This cannot be undone. Both must be from the same customer or organisation.</p>
          <p v-else>For tickets that belong together, such as two reports of the same fault.</p>
          <FormField v-slot="x" label="Ticket" required help="Type a subject or a number." :error="form.fields.value.into ?? form.fields.value.other"><LinkInput :id="x.id" v-model="other" link-to="helpdesk.ticket" :invalid="x.invalid" :describedby="x.describedby" /></FormField>
        </template>
        <p v-if="form.problem.value" role="alert" class="text-bad">{{ form.fields.value.messages ?? form.problem.value }}</p>
        <UButton type="submit" :disabled="form.busy.value || (doing === 'split' ? !chosen.length : !other)">{{ doing === 'merge' ? 'Merge' : doing === 'link' ? 'Link' : 'Split' }}</UButton>
      </form>
    </ModalDialog>
  </template>
</template>
