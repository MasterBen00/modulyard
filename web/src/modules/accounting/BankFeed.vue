<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref, watch } from 'vue'
import { get, post, put, remove } from '../../core/api'
import { can } from '../../core/session'
import { formatDate, formatMoment, today } from '../../core/format'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { attempt, toast } from '../../core/ui/toast'

/** Says where the lines of this account come from, and lets them come in by themselves. */
interface Feed { ready: boolean; name: string | null; since: string | null; heardAt: string | null; added: number; error: string | null; asking: boolean }
interface Outside { id: string; name: string; number: string; currency: string; fits: boolean }
const props = defineProps<{ account: string }>()
const client = useQueryClient()
const path = computed(() => `/api/accounting/bank/${props.account}/feed`)
const { data: feed, refetch } = useQuery({
  queryKey: computed(() => ['bank-feed', props.account]),
  queryFn: () => get<Feed>(path.value),
  refetchInterval: (q) => (q.state.data?.asking ? 3000 : false),
})
// New lines are on the page as soon as the bank has answered.
watch(() => [props.account, feed.value?.heardAt] as const, ([account, heard], [before, last]) => { if (account === before && heard && heard !== last) void client.invalidateQueries({ queryKey: ['list'] }) })

const choosing = ref(false)
const outside = useQuery({ queryKey: computed(() => ['bank-feed', props.account, 'accounts']), queryFn: () => get<Outside[]>(`${path.value}/accounts`), enabled: choosing, gcTime: 0, retry: false })
const form = useForm()
const id = ref('')
const since = ref('')
function open() { id.value = ''; since.value = feed.value?.since ?? today(); form.fields.value = {}; form.problem.value = ''; choosing.value = true }
watch(() => outside.data.value, (all) => { if (choosing.value && !id.value) id.value = all?.find((a) => a.fits)?.id ?? '' })
async function save() {
  const one = outside.data.value?.find((a) => a.id === id.value)
  if (!one || !(await form.submit(() => put(path.value, { id: one.id, name: [one.name, one.number].filter(Boolean).join(', '), since: since.value || null })))) return
  choosing.value = false
  toast('The bank is being asked')
  await refetch()
}
const busy = ref(false)
async function doing(work: () => Promise<unknown>, done: string) {
  busy.value = true
  await attempt(work, done)
  await refetch()
  busy.value = false
}
</script>

<template>
  <section v-if="feed && (feed.name || feed.ready || can('platform.connections.manage'))" class="panel mb-6 flex flex-wrap items-center justify-between gap-3 p-4 text-sm" aria-label="Bank connection">
    <div v-if="feed.name" class="min-w-0">
      <p class="font-medium break-words">{{ feed.name }}</p>
      <p v-if="feed.error" role="alert" class="text-bad">{{ feed.error }}</p>
      <p v-else class="text-quiet" aria-live="polite">{{ feed.asking ? 'Asking the bank…' : feed.heardAt ? `Last read ${formatMoment(feed.heardAt)}. ${feed.added === 1 ? '1 new line' : `${feed.added} new lines`}. The next lines come by themselves each morning.` : `Lines come in from ${formatDate(feed.since!)}.` }}</p>
    </div>
    <p v-else-if="feed.ready" class="text-quiet">Lines of this account can come in by themselves.</p>
    <p v-else class="text-quiet">Connect your bank, and its lines come in by themselves each morning.</p>
    <div class="flex flex-wrap gap-2">
      <template v-if="feed.name">
        <UButton color="neutral" variant="outline" icon="i-lucide-refresh-cw" :disabled="busy || feed.asking || !feed.ready" @click="doing(() => post(`${path}/now`), 'The bank is being asked')">Read now</UButton>
        <UButton color="neutral" variant="ghost" :disabled="busy || !feed.ready" @click="open">Change</UButton>
        <UButton color="neutral" variant="ghost" :disabled="busy" @click="doing(() => remove(path), 'Lines no longer come by themselves')">Stop</UButton>
      </template>
      <UButton v-else-if="feed.ready" color="neutral" variant="outline" icon="i-lucide-landmark" @click="open">Choose the bank account</UButton>
      <UButton v-else to="/settings/connections" color="neutral" variant="outline" icon="i-lucide-plug">Connections</UButton>
    </div>
  </section>
  <ModalDialog v-if="choosing" title="Bring in lines from the bank" @close="choosing = false">
    <form class="space-y-4 text-sm" novalidate @submit.prevent="save">
      <p v-if="outside.isFetching.value" class="text-quiet">Asking the bank…</p>
      <p v-else-if="outside.error.value" role="alert" class="text-bad">{{ outside.error.value.message }}</p>
      <template v-else-if="outside.data.value">
        <p v-if="!outside.data.value.length">The bank shares no account. Sign in again under Connections and tick the accounts there.</p>
        <template v-else>
          <FormField v-slot="x" label="Account at the bank" :error="form.fields.value.id" required>
            <select v-model="id" class="input" v-bind="x">
              <option v-for="a in outside.data.value" :key="a.id" :value="a.id" :disabled="!a.fits">{{ [a.name, a.number].filter(Boolean).join(', ') }}{{ a.fits ? '' : ` (${a.currency}, another currency)` }}</option>
            </select>
          </FormField>
          <TextField v-model="since" type="date" label="First day to bring in" help="Choose the day after your last imported statement, so nothing comes twice." :error="form.fields.value.since" required />
          <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-bad">{{ form.problem.value }}</p>
          <UButton type="submit" :disabled="!id" :loading="form.busy.value">Bring in lines</UButton>
        </template>
      </template>
    </form>
  </ModalDialog>
</template>
