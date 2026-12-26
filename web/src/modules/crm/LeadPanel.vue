<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { useRouter } from 'vue-router'
import { get, post } from '../../core/api'
import LinkInput from '../../core/records/LinkInput.vue'
import type { Rec, RecordType } from '../../core/records/types'
import { can } from '../../core/session'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'
import ReasonDialog from './ReasonDialog.vue'
import { useRefresh } from './refresh'
import FollowUps from './FollowUps.vue'
import TimelinePanel from './TimelinePanel.vue'

const props = defineProps<{ type: RecordType; record: Rec }>()
interface Match { type: string; id: string; name: string; email: string | null; phone: string | null; why: string }
const router = useRouter()
const refresh = useRefresh()
const values = computed(() => props.record.values as Record<string, string | null>)
const open = computed(() => ['NEW', 'WORKING'].includes(values.value.state!) && !props.record.archived)
const { data: matches } = useQuery({ queryKey: computed(() => ['crm', 'duplicates', props.record.id, props.record.version]), queryFn: () => get<Match[]>(`/api/m/crm/leads/${props.record.id}/duplicates`), enabled: open })
const { data: score } = useQuery({ queryKey: computed(() => ['crm', 'score', props.record.id, props.record.version]), queryFn: () => get<{ text: string; points: number }[]>(`/api/m/crm/leads/${props.record.id}/score`), enabled: open })
const total = computed(() => (score.value ?? []).reduce((sum, s) => sum + s.points, 0))
const dialog = ref<'convert' | 'close' | null>(null)
const form = useForm()
const contact = ref<string | null>(null)
const contactLabel = ref('')
const deal = ref({ make: true, name: '', value: '', expectedOn: '', pipelineId: null as string | null })
function convert() {
  const known = matches.value?.find((m) => m.type === 'contacts.contact' && m.why.startsWith('Same'))
  contact.value = known?.id ?? null
  contactLabel.value = known?.name ?? ''
  deal.value = { make: can('crm.deal.create'), name: values.value.organisation ?? values.value.name ?? '', value: values.value.value ?? '', expectedOn: '', pipelineId: null }
  form.problem.value = ''
  dialog.value = 'convert'
}
async function send() {
  let made: { contactId: string; dealId: string | null } | undefined
  const d = deal.value
  if (!(await form.submit(async () => { made = await post(`/api/m/crm/leads/${props.record.id}/convert`, { contactId: contact.value, makeDeal: d.make, dealName: d.name, value: d.value || null, expectedOn: d.expectedOn || null, pipelineId: d.pipelineId }) }))) return
  toast('Converted')
  dialog.value = null
  await refresh()
  await router.push(made!.dealId ? `/r/crm.deal/${made!.dealId}` : `/r/contacts.contact/${made!.contactId}`)
}
const shown = ['name', 'value', 'expectedOn', 'contactId']
const other = computed(() => Object.entries(form.fields.value).filter(([key]) => !shown.includes(key)).map(([, text]) => text))
</script>

<template>
  <section v-if="open && type.canEdit" class="panel flex gap-2 p-4" aria-label="Next">
    <UButton icon="i-lucide-user-round-check" class="flex-1 justify-center" @click="convert">Convert</UButton>
    <UButton color="neutral" variant="outline" icon="i-lucide-circle-x" class="flex-1 justify-center" @click="dialog = 'close'">Close</UButton>
  </section>
  <section v-if="open && score?.length" class="panel p-4 text-sm" aria-label="Score">
    <h2 class="flex justify-between gap-3 font-semibold"><span>Score</span><span class="tabular-nums">{{ total }}</span></h2>
    <ul class="mt-2 space-y-1">
      <li v-for="s in score" :key="s.text" class="flex justify-between gap-3"><span class="min-w-0 break-words">{{ s.text }}</span><span class="shrink-0 tabular-nums" :class="s.points < 0 ? 'text-bad' : 'text-quiet'">{{ s.points > 0 ? '+' : '' }}{{ s.points }}</span></li>
    </ul>
  </section>
  <section v-if="open && matches?.length" class="panel p-4 text-sm" aria-label="Possible duplicates">
    <h2 class="flex items-center gap-2 font-semibold"><UIcon name="i-lucide-copy" class="size-4 text-warning" />Possible duplicates</h2>
    <ul class="mt-2 divide-y divide-line">
      <li v-for="m in matches" :key="m.id" class="py-2 last:pb-0"><RouterLink :to="`/r/${m.type}/${m.id}`" class="link block truncate">{{ m.name }}</RouterLink><span class="block truncate text-quiet">{{ m.type === 'crm.lead' ? 'Lead' : 'Contact' }}. {{ m.why }}</span></li>
    </ul>
  </section>
  <FollowUps :type :record />
  <TimelinePanel :type :record />
  <ReasonDialog v-if="dialog === 'close'" title="Close this lead" :path="`/api/m/crm/leads/${record.id}/close`" :won="false" done="Closed" @close="dialog = null" />
  <ModalDialog v-if="dialog === 'convert'" title="Convert this lead" @close="dialog = null">
    <form class="space-y-4" novalidate @submit.prevent="send">
      <FormField v-slot="x" label="Contact" :error="form.fields.value.contactId" help="Leave this empty to make a new contact from the lead. A contact with the same email is used again."><LinkInput :id="x.id" v-model="contact" link-to="contacts.contact" :label="contactLabel" placeholder="New contact" :invalid="x.invalid" :describedby="x.describedby" @picked="contactLabel = $event?.label ?? ''" /></FormField>
      <label v-if="can('crm.deal.create')" class="flex items-center gap-2.5 text-sm font-medium"><input v-model="deal.make" type="checkbox" />Start a deal too</label>
      <template v-if="deal.make">
        <TextField v-model="deal.name" label="Name of the deal" :error="form.fields.value.name" />
        <div class="grid grid-cols-1 gap-4 sm:grid-cols-2">
          <TextField v-model="deal.value" label="Value" inputmode="decimal" :error="form.fields.value.value" />
          <TextField v-model="deal.expectedOn" label="Expected on" type="date" :error="form.fields.value.expectedOn" />
        </div>
        <FormField v-slot="x" label="Pipeline"><LinkInput :id="x.id" v-model="deal.pipelineId" link-to="crm.pipeline" placeholder="The first one" /></FormField>
      </template>
      <div v-if="form.problem.value" role="alert" class="text-sm text-bad"><p>{{ form.problem.value }}</p><p v-for="text in other" :key="text">{{ text }}</p></div>
      <UButton type="submit" :loading="form.busy.value">Convert</UButton>
    </form>
  </ModalDialog>
</template>
