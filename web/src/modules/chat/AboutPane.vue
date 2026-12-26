<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { useRouter } from 'vue-router'
import { get, post, put, remove } from '../../core/api'
import { formatMoment } from '../../core/format'
import { me } from '../../core/session'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { attempt } from '../../core/ui/toast'
import { api, isOpen, useRefresh, type About, type Access, type Alerts, type Card, type Person } from './chat'
import BotsAndGuests from './BotsAndGuests.vue'
import PaneHead from './PaneHead.vue'
import PeoplePicker from './PeoplePicker.vue'
import RecordCard from './RecordCard.vue'

/** Who can read a chat and why, with its settings. */
const props = defineProps<{ about: About; title: string }>()
const emit = defineEmits<{ close: [] }>()
const router = useRouter()
const refresh = useRefresh()
const path = `${api}/channels/${props.about.id}`
const access = useQuery({ queryKey: ['chat', 'about', props.about.id, 'access'], queryFn: () => get<Access>(`${path}/access`) })
const card = useQuery({ queryKey: ['chat', 'cards', 'of', props.about.id], queryFn: () => get<Card>(`${path}/card`), enabled: props.about.aboutRecord })
const channel = computed(() => props.about.kind !== 'DIRECT' && props.about.kind !== 'GROUP')
const mayAdd = computed(() => !props.about.archived && props.about.kind !== 'DIRECT' && (props.about.mayManage || (isOpen(props.about.kind) && props.about.member)))
const mayRemove = computed(() => props.about.mayManage && props.about.kind !== 'GROUP')

const alerts = ref<Alerts>(props.about.alerts ?? 'MENTIONS')
const keepAlerts = (mutedUntil: string | null) => attempt(async () => { await put(`${path}/alerts`, { alerts: alerts.value, mutedUntil }); await refresh() }, 'Saved')
/** Hours from now, or until eight on the next morning. */
const mute = (hours: number) => {
  const until = new Date()
  if (hours) until.setHours(until.getHours() + hours)
  else { until.setDate(until.getDate() + 1); until.setHours(8, 0, 0, 0) }
  return keepAlerts(until.toISOString())
}

const dialog = ref<'edit' | 'people' | 'leave' | 'archive' | null>(null)
const removing = ref<Person | null>(null)
const form = useForm()
const name = ref(props.about.name ?? '')
const topic = ref(props.about.topic ?? '')
const people = ref<Person[]>([])
async function act(work: () => Promise<unknown>) {
  if (!(await form.submit(work))) return false
  dialog.value = null
  removing.value = null
  people.value = []
  await refresh()
  return true
}
const leave = async () => { if (await act(() => post(`${path}/leave`))) { emit('close'); await router.push('/chat') } }
const manager = (p: Person, on: boolean) => attempt(async () => { await put(`${path}/people/${p.id}`, { on }); await refresh() })
</script>

<template>
  <PaneHead :title="channel ? 'About this channel' : 'About this chat'" @close="emit('close')" />
  <div class="min-h-0 flex-1 space-y-6 overflow-y-auto p-4 text-sm">
    <section v-if="about.topic || about.mayManage || about.aboutRecord" class="space-y-2">
      <div class="flex items-start gap-2"><p class="min-w-0 flex-1 break-words"><span class="font-semibold">{{ title }}</span><span v-if="about.topic" class="block text-quiet">{{ about.topic }}</span></p><UButton v-if="about.mayManage" size="sm" color="neutral" variant="outline" @click="dialog = 'edit'">Change</UButton></div>
      <RecordCard v-if="card.data.value" :card="card.data.value" />
    </section>

    <section aria-label="Who can read this">
      <h3 class="mb-1 font-semibold">Who can read this</h3>
      <USkeleton v-if="!access.data.value" class="h-24" aria-label="Loading" />
      <template v-else>
        <p>{{ access.data.value.summary }}</p>
        <ul class="mt-2 list-disc space-y-1 pl-5 text-quiet"><li v-for="r in access.data.value.rules" :key="r">{{ r }}</li></ul>
        <div class="mt-4 flex items-center justify-between gap-2"><h4 class="font-medium">{{ access.data.value.people.length + access.data.value.more }} {{ access.data.value.people.length + access.data.value.more === 1 ? 'person' : 'people' }}</h4><UButton v-if="mayAdd" size="sm" color="neutral" variant="outline" icon="i-lucide-user-plus" @click="dialog = 'people'">Add people</UButton></div>
        <ul class="mt-2 space-y-3">
          <li v-for="p in access.data.value.people" :key="p.id" class="flex gap-2.5">
            <UAvatar :alt="p.name" size="xs" class="mt-0.5" :class="!p.now && 'opacity-40'" />
            <div class="min-w-0 flex-1"><p class="font-medium break-words">{{ p.name }}<span v-if="p.id === me?.userId" class="font-normal text-quiet"> (you)</span><span v-if="p.manager" class="font-normal text-quiet"> · Manager</span></p><p class="text-xs text-quiet">{{ p.why }}</p></div>
            <UDropdownMenu v-if="mayRemove && about.people.some((x) => x.id === p.id) && p.id !== me?.userId" :content="{ align: 'end' }" :items="[{ label: p.manager ? 'No longer a manager' : 'Make manager', onSelect: () => void manager(p, !p.manager) }, { label: 'Remove', color: 'error', onSelect: () => void (removing = p) }]"><UButton size="xs" color="neutral" variant="ghost" icon="i-lucide-ellipsis" :aria-label="`More for ${p.name}`" /></UDropdownMenu>
          </li>
        </ul>
        <p v-if="access.data.value.more" class="mt-2 text-quiet">And {{ access.data.value.more }} more.</p>
      </template>
    </section>

    <BotsAndGuests v-if="about.kind !== 'DIRECT'" :about />

    <section v-if="about.member" class="space-y-3" aria-label="Your alerts">
      <h3 class="font-semibold">Your alerts</h3>
      <FormField v-slot="x" label="Tell me about"><select :id="x.id" v-model="alerts" class="input" @change="keepAlerts(about.mutedUntil)"><option value="ALL">All messages</option><option value="MENTIONS">Only mentions of me</option><option value="NOTHING">Nothing</option></select></FormField>
      <p v-if="about.mutedUntil" class="flex items-center justify-between gap-2"><span>Muted until {{ formatMoment(about.mutedUntil) }}</span><UButton size="sm" color="neutral" variant="outline" @click="keepAlerts(null)">Unmute</UButton></p>
      <div v-else class="flex flex-wrap items-center gap-2"><span class="text-quiet">Mute for</span><UButton size="sm" color="neutral" variant="outline" @click="mute(1)">1 hour</UButton><UButton size="sm" color="neutral" variant="outline" @click="mute(8)">8 hours</UButton><UButton size="sm" color="neutral" variant="outline" @click="mute(0)">Until tomorrow</UButton></div>
      <p class="text-xs text-quiet">Muted messages still show as unread.</p>
    </section>

    <section v-if="about.kind !== 'DIRECT'" class="flex flex-wrap gap-2">
      <UButton v-if="about.member" size="sm" color="neutral" variant="outline" icon="i-lucide-log-out" @click="dialog = 'leave'">Leave</UButton>
      <UButton v-if="about.mayManage" size="sm" color="neutral" variant="outline" icon="i-lucide-archive" @click="about.archived ? act(() => post(`${path}/archive`, { on: false })) : (dialog = 'archive')">{{ about.archived ? 'Open it again' : 'Archive' }}</UButton>
    </section>
  </div>

  <ModalDialog v-if="dialog === 'edit'" :title="channel ? 'Change channel' : 'Change group'" @close="dialog = null">
    <form class="space-y-4" novalidate @submit.prevent="act(() => put(path, { name, topic }))">
      <TextField v-model="name" label="Name" maxlength="80" :required="channel" :error="form.fields.value.name" /><TextField v-model="topic" label="What it is for" maxlength="500" :error="form.fields.value.topic" />
      <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p><UButton type="submit" :loading="form.busy.value">Save</UButton>
    </form>
  </ModalDialog>
  <ModalDialog v-if="dialog === 'people'" title="Add people" @close="dialog = null">
    <form class="space-y-4" novalidate @submit.prevent="act(() => post(`${path}/people`, { people: people.map((p) => p.id) }))">
      <FormField v-slot="x" label="People" required :error="form.problem.value" help="They can also read all earlier messages."><PeoplePicker :id="x.id" v-model="people" :describedby="x.describedby" :invalid="x.invalid" :without="about.people.map((p) => p.id)" /></FormField>
      <UButton type="submit" :loading="form.busy.value" :disabled="!people.length">Add</UButton>
    </form>
  </ModalDialog>
  <ModalDialog v-if="removing" :title="`Remove ${removing.name}?`" @close="removing = null"><p class="mb-4 text-sm text-quiet">{{ isOpen(about.kind) ? 'They can still find and read this channel, as it is public.' : 'They lose access to all its messages at once.' }}</p><p v-if="form.problem.value" role="alert" class="mb-3 text-sm text-bad">{{ form.problem.value }}</p><UButton color="error" :loading="form.busy.value" @click="act(() => remove(`${path}/people/${removing!.id}`))">Remove</UButton></ModalDialog>
  <ModalDialog v-if="dialog === 'leave'" title="Leave this chat?" @close="dialog = null"><p class="mb-4 text-sm text-quiet">{{ isOpen(about.kind) ? 'You can come back whenever you like.' : 'You can read it again only when somebody in it adds you.' }}</p><p v-if="form.problem.value" role="alert" class="mb-3 text-sm text-bad">{{ form.problem.value }}</p><UButton :loading="form.busy.value" @click="leave">Leave</UButton></ModalDialog>
  <ModalDialog v-if="dialog === 'archive'" title="Archive this chat?" @close="dialog = null"><p class="mb-4 text-sm text-quiet">It stays readable for the same people, but nobody can write in it.</p><p v-if="form.problem.value" role="alert" class="mb-3 text-sm text-bad">{{ form.problem.value }}</p><UButton :loading="form.busy.value" @click="act(() => post(`${path}/archive`, { on: true }))">Archive</UButton></ModalDialog>
</template>
