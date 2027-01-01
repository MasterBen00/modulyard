<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { get, post } from '../../core/api'
import { formatDate, today } from '../../core/format'
import LinkInput from '../../core/records/LinkInput.vue'
import { newWith } from '../../core/records/types'
import { can, me } from '../../core/session'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import PageHeader from '../../core/ui/PageHeader.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { attempt, toast } from '../../core/ui/toast'
import { CLEAN, many, plus } from './kit'

/** One list for whoever cleans: which rooms, in which order, and one button for the next step. Made for a phone. */
interface Task { room: string; name: string; type: string; floor: string | null; clean: string; why: string; state: string; member: string | null; person: string | null; note: string | null; minutes: number; arriving: boolean; comesAt: string | null; doNotDisturb: boolean; people: number; leaves: string | null; startedAt: string | null; doneAt: string | null }
const route = useRoute()
const router = useRouter()
const client = useQueryClient()
const date = computed(() => (/^\d{4}-\d{2}-\d{2}$/.test(String(route.query.date ?? '')) ? String(route.query.date) : today()))
const { data, error } = useQuery({ queryKey: computed(() => ['hotel', 'cleaning', date.value]), queryFn: () => get<Task[]>(`/api/hotel/cleaning?date=${date.value}`), refetchInterval: 30_000, placeholderData: (d) => d })
const refresh = () => client.invalidateQueries({ queryKey: ['hotel'] })
function go(day: string) { void router.replace({ query: { ...route.query, date: day === today() ? undefined : day } }) }
const whose = computed({ get: () => String(route.query.who ?? ''), set: (who) => void router.replace({ query: { ...route.query, who: who || undefined } }) })
const people = computed(() => [...new Map((data.value ?? []).filter((t) => t.member).map((t) => [t.member!, t.person ?? '?']))])
const mine = computed(() => (data.value ?? []).filter((t) => !whose.value || (whose.value === 'nobody' ? !t.member : t.member === whose.value)))
const open = (t: Task) => ['OPEN', 'STARTED', 'NOT_NOW'].includes(t.state)
const shown = computed(() => [...mine.value.filter(open), ...mine.value.filter((t) => !open(t))])
const left = computed(() => mine.value.filter(open))
const time = computed(() => { const n = left.value.reduce((sum, t) => sum + t.minutes, 0); return n < 60 ? `${n} minutes` : `${Math.floor(n / 60)} h ${n % 60 ? `${n % 60} min` : ''}`.trim() })
const WHY: Record<string, string> = { ARRIVAL: 'A guest arrives', DEPARTURE: 'The guest left or leaves', DIRTY: 'Not clean', STAY: 'The guest stays' }
const STATE: Record<string, string> = { OPEN: 'Waiting', STARTED: 'Being cleaned', DONE: 'Clean', CHECKED: 'Checked', NOT_NOW: 'Not possible now' }
async function step(t: Task, state: string) { if (await attempt(() => post(`/api/hotel/cleaning/${t.room}`, { date: date.value, state }))) await refresh() }

const editing = ref<Task | null>(null)
const member = ref<string | null>(null)
const note = ref('')
const form = useForm()
function edit(t: Task) { editing.value = t; member.value = t.member; note.value = t.note ?? ''; form.problem.value = '' }
async function save() { if (await form.submit(() => post(`/api/hotel/cleaning/${editing.value!.room}/person`, { date: date.value, member: member.value, note: note.value.trim() || null }))) { editing.value = null; await refresh() } }

const sharing = ref(false)
const team = ref<{ id: string; label: string }[]>([])
const adding = ref<string | null>(null)
const again = ref(0)
function add(o: { id: string; label: string } | null) { if (o && !team.value.some((t) => t.id === o.id)) team.value.push(o); if (o) { adding.value = null; again.value++ } }
async function share() {
  const ok = await form.submit(async () => { const n = await post<{ count: number }>('/api/hotel/cleaning/share', { date: date.value, members: team.value.map((t) => t.id) }); toast(`${many(n.count, 'room')} shared out`) })
  if (ok) { sharing.value = false; await refresh() }
}
</script>

<template>
  <PageHeader :title="date === today() ? 'Cleaning' : `Cleaning on ${formatDate(date)}`" :note="data ? (left.length ? `${many(left.length, 'room')} to go, about ${time}` : 'Every room is done') : undefined">
    <div class="flex items-center gap-1" role="group" aria-label="Day">
      <UButton color="neutral" variant="outline" icon="i-lucide-chevron-left" aria-label="The day before" @click="go(plus(date, -1))" />
      <input :value="date" type="date" class="input w-auto" aria-label="Day" @change="go(($event.target as HTMLInputElement).value || today())">
      <UButton color="neutral" variant="outline" icon="i-lucide-chevron-right" aria-label="The next day" @click="go(plus(date, 1))" />
    </div>
    <select v-model="whose" class="input w-auto" aria-label="Whose rooms"><option value="">All rooms</option><option :value="me?.userId">My rooms</option><option value="nobody">Nobody's</option><option v-for="[id, name] in people.filter(([id]) => id !== me?.userId)" :key="id" :value="id">{{ name }}</option></select>
    <UButton v-if="can('platform.member.view') || can('hotel.room.edit')" color="neutral" variant="outline" icon="i-lucide-users" @click="sharing = true; form.problem.value = ''">Share out</UButton>
  </PageHeader>
  <p v-if="error && !data" role="alert" class="text-bad">{{ error.message }}</p>
  <USkeleton v-else-if="!data" class="h-96 w-full rounded-xl" aria-label="Loading" />
  <p v-else-if="!shown.length" class="panel p-6 text-sm">{{ whose ? 'No rooms here. Choose all rooms to see the others.' : 'There is nothing to clean on this day.' }}</p>
  <ul v-else class="grid grid-cols-1 gap-3 sm:grid-cols-2 xl:grid-cols-3" aria-label="Rooms to clean">
    <li v-for="t in shown" :key="t.room" class="panel flex flex-col gap-2 border-l-4 p-4 text-sm" :class="!open(t) ? 'border-l-success' : t.state === 'STARTED' ? 'border-l-brand' : t.arriving ? 'border-l-warning' : 'border-l-line'" :aria-label="`Room ${t.name}`">
      <div class="flex items-start justify-between gap-2"><div class="min-w-0"><p class="text-lg font-semibold">{{ t.name }}</p><p class="truncate text-xs text-quiet">{{ t.type }}{{ t.floor ? `, ${t.floor}` : '' }}, {{ t.minutes }} min</p></div><span class="shrink-0 rounded-full px-2 py-0.5 text-xs" :class="!open(t) ? 'bg-success/15 text-success' : t.state === 'STARTED' ? 'bg-brand/15 text-brand' : t.state === 'NOT_NOW' ? 'bg-warning/15 text-warning' : 'bg-quiet/10 text-quiet'">{{ STATE[t.state] }}</span></div>
      <p>{{ WHY[t.why] }}<template v-if="t.why === 'STAY' && t.leaves">, {{ many(t.people, 'person', 'people') }} until {{ formatDate(t.leaves) }}</template><span v-if="t.arriving && t.why !== 'ARRIVAL'" class="font-medium">, and a new guest arrives</span><span v-if="t.arriving && t.comesAt" class="font-medium"> at {{ t.comesAt }}</span></p>
      <p v-if="t.doNotDisturb" class="flex items-center gap-1.5 text-warning"><UIcon name="i-lucide-bell-off" class="size-4 shrink-0" />Do not disturb</p>
      <p v-if="t.note" class="break-words">{{ t.note }}</p>
      <button type="button" class="link self-start text-xs" :aria-label="`${t.person ?? 'Nobody yet'}, person and note for room ${t.name}`" @click="edit(t)">{{ t.person ?? 'Nobody yet' }}</button>
      <div class="mt-auto flex flex-wrap gap-2 pt-1">
        <UButton v-if="t.state === 'OPEN' || t.state === 'NOT_NOW'" size="lg" class="flex-1 justify-center" :aria-label="`Start room ${t.name}`" @click="step(t, 'STARTED')">Start</UButton>
        <UButton v-if="t.state === 'STARTED'" size="lg" class="flex-1 justify-center" :aria-label="`Room ${t.name} is clean`" @click="step(t, 'DONE')">Clean</UButton>
        <UButton v-if="t.state === 'DONE'" size="lg" color="neutral" variant="outline" class="flex-1 justify-center" :aria-label="`Room ${t.name} is checked`" @click="step(t, 'CHECKED')">Checked</UButton>
        <UButton v-if="t.state === 'OPEN'" size="lg" color="neutral" variant="outline" :aria-label="`Not now, room ${t.name}`" @click="step(t, 'NOT_NOW')">Not now</UButton>
        <UButton v-if="!open(t)" size="lg" color="neutral" variant="ghost" :aria-label="`Clean room ${t.name} again`" @click="step(t, 'OPEN')">Again</UButton>
        <UButton v-if="can('hotel.found.create')" size="lg" color="neutral" variant="ghost" icon="i-lucide-umbrella" :aria-label="`Something was left in room ${t.name}`" :to="newWith('hotel.found', { roomId: t.room }, { roomId: t.name })" />
        <UButton v-if="can('hotel.request.create')" size="lg" color="neutral" variant="ghost" icon="i-lucide-wrench" :aria-label="`Something is broken in room ${t.name}`" :to="newWith('hotel.request', { roomId: t.room, kind: 'REPAIR' }, { roomId: t.name })" />
      </div>
    </li>
  </ul>
  <ModalDialog v-if="editing" :title="`Room ${editing.name}, ${CLEAN[editing.clean]?.toLowerCase()}`" @close="editing = null">
    <form class="space-y-4" novalidate @submit.prevent="save">
      <FormField v-slot="x" label="Who cleans it"><LinkInput :id="x.id" v-model="member" link-to="platform.member" :label="editing.person ?? ''" /></FormField>
      <TextField v-model="note" label="Note" maxlength="500" placeholder="Such as: baby bed, more towels" />
      <p v-if="form.problem.value" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
      <div class="flex justify-end gap-2"><UButton type="button" color="neutral" variant="outline" @click="editing = null">Cancel</UButton><UButton type="submit" :loading="form.busy.value">Save</UButton></div>
    </form>
  </ModalDialog>
  <ModalDialog v-if="sharing" title="Share out the rooms" @close="sharing = false">
    <form class="space-y-4 text-sm" novalidate @submit.prevent="share">
      <p class="text-quiet">Rooms that nobody has yet are given out, so everybody works about as long, and floors stay together.</p>
      <ul v-if="team.length" class="space-y-1"><li v-for="t in team" :key="t.id" class="flex items-center justify-between rounded-md border border-line px-3 py-1.5">{{ t.label }}<UButton type="button" size="sm" color="neutral" variant="ghost" icon="i-lucide-x" :aria-label="`Leave out ${t.label}`" @click="team = team.filter((o) => o.id !== t.id)" /></li></ul>
      <FormField v-slot="x" label="Who cleans on this day"><LinkInput :id="x.id" :key="again" v-model="adding" link-to="platform.member" placeholder="Type a name" @picked="add" /></FormField>
      <p v-if="form.problem.value" role="alert" class="text-bad">{{ form.problem.value }}</p>
      <div class="flex justify-end gap-2"><UButton type="button" color="neutral" variant="outline" @click="sharing = false">Cancel</UButton><UButton type="submit" :disabled="!team.length" :loading="form.busy.value">Share out</UButton></div>
    </form>
  </ModalDialog>
</template>
