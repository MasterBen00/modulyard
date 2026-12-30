<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { get, post, put, remove } from '../../../core/api'
import { formatMoment, formatMoney } from '../../../core/format'
import FormField from '../../../core/ui/FormField.vue'
import ModalDialog from '../../../core/ui/ModalDialog.vue'
import PageHeader from '../../../core/ui/PageHeader.vue'
import TextField from '../../../core/ui/TextField.vue'
import { useForm } from '../../../core/ui/form'
import { attempt, toast } from '../../../core/ui/toast'
import ListsOut from './ListsOut.vue'
import { sum, type Sync } from './syncs'

interface Connection {
  id: string; kind: string; title: string; live: boolean; lastSuccessAt: string | null; lastError: string | null; stoppedAt: string | null; signIn: boolean | null; incoming: string | null; lastRejectedAt: string | null
  feeds: { key: string; title: string }[]; backup: boolean; use: { thisMonth: number; lastMonth: number; price: string | null; cost: string | null; warnAt: number | null; most: number | null }
}
interface Available { key: string; title: string; kind: string; about: string | null; signIn: boolean; backup: boolean; settings: { key: string; title: string; secret: boolean; optional: boolean }[] }
interface Call { id: string; kind: string; operation: string; status: string; attempts: number; error: string | null; tookMs: number | null; at: string }
interface Message { id: string; service: string; operation: string; outsideId: string; status: string; error: string | null; at: string }
const client = useQueryClient()
const route = useRoute()
const router = useRouter()
const { data, error } = useQuery({ queryKey: ['connections'], queryFn: () => get<{ connections: Connection[]; available: Available[] }>('/api/connections') })
const calls = useQuery({ queryKey: ['connections', 'calls'], queryFn: () => get<Call[]>('/api/connections/calls') })
const messages = useQuery({ queryKey: ['connections', 'messages'], queryFn: () => get<Message[]>('/api/connections/messages') })
const syncs = useQuery({ queryKey: ['connections', 'syncs'], queryFn: () => get<Sync[]>('/api/connections/syncs') })
const helper = computed(() => !!data.value?.connections.some((c) => c.kind === 'AI'))
const cost = useQuery({ queryKey: ['helper', 'cost'], queryFn: () => get<{ spent: string; limit: string | null }>('/api/helper/cost'), enabled: helper })
const dollars = (amount: string) => `$${Number(amount).toFixed(2)}`
const refresh = () => client.invalidateQueries({ queryKey: ['connections'] })
const { busy, problem, fields, submit } = useForm()
const adding = ref(false)
const form = reactive({ connector: '', live: false, backup: false, settings: {} as Record<string, string> })
const chosen = computed(() => data.value?.available.find((a) => a.key === form.connector))
async function connect() {
  let id = ''
  if (!(await submit(async () => { id = (await post<{ id: string }>('/api/connections', form)).id }))) return
  adding.value = false
  if (chosen.value?.signIn) return signIn(id)
  await refresh()
}
function open() { problem.value = ''; Object.assign(form, { connector: '', live: false, backup: false, settings: {} }); adding.value = true }
// A second service for the same work is always the backup of the first one.
const isBackup = computed(() => !!chosen.value?.backup && !!data.value?.connections.some((c) => c.kind === chosen.value!.kind))
watch(isBackup, (yes) => { form.backup = yes })
const limiting = ref<Connection | null>(null)
const limits = reactive({ price: '', warnAt: '', most: '' })
const limitForm = useForm()
function openLimits(c: Connection) {
  limitForm.problem.value = ''
  limitForm.fields.value = {}
  Object.assign(limits, { price: c.use.price ?? '', warnAt: String(c.use.warnAt ?? ''), most: String(c.use.most ?? '') })
  limiting.value = c
}
async function saveLimits() {
  const number = (text: string) => (String(text).trim() === '' ? null : Number(text))
  if (!(await limitForm.submit(() => put(`/api/connections/${limiting.value!.id}/limits`, { price: number(limits.price), warnAt: number(limits.warnAt), most: number(limits.most) })))) return
  limiting.value = null
  toast('Limits saved')
  await refresh()
}
const test = async (id: string) => { await attempt(() => post(`/api/connections/${id}/test`), 'It works'); await refresh() }
const disconnect = async (id: string) => { await attempt(() => remove(`/api/connections/${id}`), 'Disconnected'); await refresh() }
const signIn = (id: string) => attempt(async () => { location.href = (await post<{ url: string }>(`/api/connections/${id}/sign-in`)).url })
const copy = (text: string) => attempt(() => navigator.clipboard.writeText(text), 'Copied')
const failed = computed(() => [...(calls.data.value ?? []), ...(messages.data.value ?? [])].filter((x) => x.status === 'failed').length)
async function again() {
  await attempt(async () => {
    const { started } = await post<{ started: number }>('/api/connections/again', { all: true })
    toast(started ? `${started} started again` : 'Nothing is waiting for another try')
  })
  await refresh()
}
const stateOf: Record<string, string> = { waiting: 'Waiting', done: 'Done', failed: 'Failed', refused: 'Refused' }

// The service sends the person back here after they signed in there.
onMounted(async () => {
  const { state, code, error: refused } = route.query
  if (!state) return
  await router.replace('/settings/connections')
  if (refused) toast('The service did not let us in.', true)
  else await attempt(() => post('/api/connections/signed-in', { state, code }), 'You are signed in')
  await refresh()
})
</script>

<template>
  <PageHeader title="Connections"><UButton v-if="data?.available.length" icon="i-lucide-plug" @click="open">Connect a service</UButton></PageHeader>
  <p v-if="error" role="alert" class="text-bad">{{ error.message }}</p>
  <UEmpty v-else-if="data?.connections.length === 0" icon="i-lucide-plug" title="Nothing connected yet" description="Connect services for payments, SMS, delivery, the AI helper and more." class="max-w-4xl" />
  <USkeleton v-else-if="!data" class="h-40 max-w-4xl rounded-xl" aria-label="Loading" />
  <ul v-else class="panel max-w-4xl divide-y divide-line text-sm" aria-label="Connected services">
    <li v-for="c in data?.connections" :key="c.id" class="space-y-3 px-4 py-4">
      <div class="flex flex-wrap items-start justify-between gap-3">
        <div class="min-w-0">
          <p class="flex flex-wrap items-center gap-2"><span class="font-medium">{{ c.title }}</span><UBadge v-if="c.backup" color="neutral" variant="outline" class="rounded-full">Backup</UBadge><UBadge :color="c.stoppedAt ? 'error' : c.signIn === false ? 'warning' : 'neutral'" variant="subtle" class="rounded-full">{{ c.stoppedAt ? 'Stopped working' : c.signIn === false ? 'Sign in needed' : c.kind === 'AI' ? 'Connected' : c.live ? 'Live' : 'Test mode' }}</UBadge></p>
          <p class="mt-0.5 text-quiet">{{ c.lastSuccessAt ? `Last worked ${formatMoment(c.lastSuccessAt)}` : 'Not used yet' }}</p>
          <p v-if="c.use.thisMonth || c.use.lastMonth || c.use.most" class="mt-0.5" :class="c.use.most && c.use.thisMonth >= c.use.most ? 'text-bad' : 'text-quiet'">Used {{ c.use.thisMonth }}{{ c.use.most ? ` of ${c.use.most}` : '' }} times this month{{ c.use.cost ? `, about ${formatMoney(c.use.cost)}` : '' }}, {{ c.use.lastMonth }} last month</p>
          <p v-if="c.kind === 'AI' && cost.data.value?.limit" class="mt-0.5 text-quiet">{{ dollars(cost.data.value.spent) }} of {{ dollars(cost.data.value.limit) }} used this month</p>
          <p v-if="c.lastError" class="mt-0.5 break-words text-bad">{{ c.lastError }}</p>
        </div>
        <span class="flex flex-wrap gap-1">
          <RouterLink v-if="c.kind === 'CALENDAR'" to="/settings/account" class="link text-sm">Each person signs in under My account</RouterLink>
          <UButton v-if="c.signIn !== null" :color="c.signIn ? 'neutral' : 'primary'" :variant="c.signIn ? 'outline' : 'solid'" icon="i-lucide-log-in" @click="signIn(c.id)">{{ c.signIn ? 'Sign in again' : 'Sign in' }}</UButton>
          <UButton v-if="c.feeds.length" color="neutral" variant="outline" icon="i-lucide-refresh-cw" :to="`/settings/connections/${c.id}/new-list`">Keep a list the same</UButton>
 <UButton color="neutral" variant="outline" icon="i-lucide-gauge" @click="openLimits(c)">Limits</UButton>
          <UButton color="neutral" variant="outline" icon="i-lucide-zap" @click="test(c.id)">Test</UButton>
          <UButton color="error" variant="ghost" @click="disconnect(c.id)">Disconnect</UButton>
        </span>
      </div>
      <details v-if="c.incoming"><summary class="cursor-pointer text-quiet hover:text-ink">Messages from this service</summary>
        <p class="mt-2 text-quiet">Give this address to the service. Only messages with the right signature are accepted.</p>
        <div class="mt-2 flex gap-2"><input class="input min-w-0 flex-1" readonly :value="c.incoming" aria-label="Address for messages" @focus="($event.target as HTMLInputElement).select()" /><UButton color="neutral" variant="outline" icon="i-lucide-copy" aria-label="Copy the address" @click="copy(c.incoming)" /></div>
        <p v-if="c.lastRejectedAt" class="mt-2 text-bad">A message with a wrong signature came {{ formatMoment(c.lastRejectedAt) }}. If it was from the service, check the key.</p>
      </details>
    </li>
  </ul>
  <template v-if="syncs.data.value?.length">
    <h2 class="mt-8 mb-3 text-lg font-semibold">Lists kept the same</h2>
    <ul class="panel max-w-4xl divide-y divide-line text-sm">
      <li v-for="s in syncs.data.value" :key="s.id"><RouterLink :to="`/settings/connections/lists/${s.id}`" class="flex flex-wrap items-center justify-between gap-x-4 gap-y-1 px-4 py-3 hover:bg-raised/60">
        <span class="min-w-0"><span class="font-medium">{{ s.feedTitle }}</span><span class="text-quiet">, {{ s.service }}</span></span>
        <span :class="s.last?.status === 'failed' || s.failed ? 'text-bad' : 'text-quiet'">{{ !s.last ? 'Not started yet' : s.last.status === 'running' ? 'Reading now' : s.last.status === 'failed' ? 'The last try failed' : `${sum(s.last)}, ${formatMoment(s.last.startedAt)}` }}</span>
      </RouterLink></li>
    </ul>
  </template>
  <ListsOut />
  <div v-if="calls.data.value?.length || messages.data.value?.length" class="mt-8 flex flex-wrap items-center justify-between gap-3"><h2 class="text-lg font-semibold">Recent work</h2><UButton v-if="failed" color="neutral" variant="outline" icon="i-lucide-rotate-cw" @click="again">Try the failed ones again</UButton></div>
  <div v-if="messages.data.value?.length" class="panel mt-3 overflow-x-auto"><table class="table"><caption class="sr-only">Messages from services</caption><thead><tr><th scope="col">When</th><th scope="col">Message from</th><th scope="col">About</th><th scope="col">Result</th></tr></thead>
    <tbody><tr v-for="m in messages.data.value" :key="m.id"><td class="whitespace-nowrap">{{ formatMoment(m.at) }}</td><td>{{ m.service }}</td><td>{{ m.operation }}</td><td :class="m.error && 'text-bad'">{{ stateOf[m.status] }}{{ m.error ? `: ${m.error}` : '' }}</td></tr></tbody></table></div>
  <div v-if="calls.data.value?.length" class="panel mt-3 overflow-x-auto"><table class="table"><caption class="sr-only">Calls to services</caption><thead><tr><th scope="col">When</th><th scope="col">Service</th><th scope="col">Work</th><th scope="col">Result</th><th scope="col" class="text-right">Time</th></tr></thead>
    <tbody><tr v-for="c in calls.data.value" :key="c.id"><td class="whitespace-nowrap">{{ formatMoment(c.at) }}</td><td>{{ c.kind.toLowerCase() }}</td><td>{{ c.operation }}</td><td :class="c.error && 'text-bad'">{{ stateOf[c.status] }}{{ c.error ? `: ${c.error}` : '' }}</td><td class="text-right tabular-nums">{{ c.tookMs === null ? '' : `${c.tookMs} ms` }}</td></tr></tbody></table></div>
  <ModalDialog v-if="adding" title="Connect a service" @close="adding = false">
    <form class="space-y-4" novalidate @submit.prevent="connect">
      <p v-if="problem && !Object.keys(fields).length" role="alert" class="text-sm text-bad">{{ problem }}</p>
      <FormField v-slot="f" label="Service"><select :id="f.id" v-model="form.connector" class="input" @change="form.settings = {}"><option value="" disabled>Choose…</option><option v-for="a in data?.available" :key="a.key" :value="a.key">{{ a.title }}</option></select></FormField>
      <p v-if="chosen?.about" class="text-sm text-quiet">{{ chosen.about }}</p>
      <p v-if="isBackup" class="text-sm">This becomes the backup. It takes over when the first service refuses our key, cannot be reached or is at its limit.</p>
      <TextField v-for="s in chosen?.settings" :key="`${form.connector} ${s.key}`" :model-value="form.settings[s.key] ?? ''" :label="s.title" :type="s.secret ? 'password' : 'text'" autocomplete="off" :error="fields[s.key]" @update:model-value="form.settings[s.key] = $event" />
      <div v-if="chosen?.kind !== 'AI'"><label class="flex items-center gap-3 text-sm"><input v-model="form.live" type="checkbox" class="size-4 accent-brand" />These are live keys, not test keys</label><p v-if="fields.live" class="mt-1 text-sm text-bad">{{ fields.live }}</p></div>
      <UButton type="submit" :disabled="busy || !chosen">{{ chosen?.signIn ? 'Go on to sign in' : 'Connect' }}</UButton>
    </form>
  </ModalDialog>
  <ModalDialog v-if="limiting" :title="`Limits of ${limiting.title}`" @close="limiting = null">
    <form class="space-y-4" novalidate @submit.prevent="saveLimits">
      <p v-if="limitForm.problem.value && !Object.keys(limitForm.fields.value).length" role="alert" class="text-sm text-bad">{{ limitForm.problem.value }}</p>
      <TextField v-model="limits.price" label="What one use costs" inputmode="decimal" :error="limitForm.fields.value.price" />
      <TextField v-model="limits.warnAt" label="Tell us after so many uses in a month" inputmode="numeric" :error="limitForm.fields.value.warnAt" />
      <TextField v-model="limits.most" label="Stop after so many uses in a month" inputmode="numeric" :error="limitForm.fields.value.most" />
      <p class="text-sm text-quiet">Leave a field empty for no limit. When it stops, the backup goes on, if there is one.</p>
      <UButton type="submit" :loading="limitForm.busy.value">Save</UButton>
    </form>
  </ModalDialog>
</template>
