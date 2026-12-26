<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get, post, put, remove } from '../../core/api'
import { formatDate, formatMoment, today } from '../../core/format'
import { can } from '../../core/session'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { attempt, toast } from '../../core/ui/toast'
import { api, type About } from './chat'

/** Programs that write in a channel, and people from outside who take part in it for a while. */
const props = defineProps<{ about: About }>()
interface Bot { id: string; name: string; by: string; at: string; usedAt: string | null }
interface Guest { id: string; email: string; name: string | null; until: string; over: boolean; by: string; chat: string | null }
const client = useQueryClient()
const path = `${api}/channels/${props.about.id}/bots`
const bots = useQuery({ queryKey: ['chat', 'bots', props.about.id], queryFn: () => get<Bot[]>(path) })
const mayInvite = computed(() => props.about.kind === 'PRIVATE' && props.about.mayManage && !props.about.archived && can('chat.guest.invite'))
const guests = useQuery({ queryKey: ['chat', 'guests'], queryFn: () => get<Guest[]>(`${api}/guests`), enabled: mayInvite })
const here = computed(() => (guests.data.value ?? []).filter((g) => !g.over && g.chat === props.about.name))

const dialog = ref<'bot' | 'guest' | null>(null)
const name = ref('')
const address = ref('')
const email = ref('')
const until = ref('')
const ending = ref<Guest | null>(null)
const stopping = ref<Bot | null>(null)
const moving = ref<Guest | null>(null)
const form = useForm()
const refresh = () => client.invalidateQueries({ queryKey: ['chat'] })
function open(what: 'bot' | 'guest') {
  name.value = address.value = email.value = ''
  const day = new Date(`${today()}T12:00:00Z`)
  day.setUTCDate(day.getUTCDate() + 30)
  until.value = day.toISOString().slice(0, 10)
  form.problem.value = ''
  dialog.value = what
}
const add = () => form.submit(async () => { address.value = (await post<{ address: string }>(path, { name: name.value })).address; await refresh() })
const copy = () => attempt(() => navigator.clipboard.writeText(address.value), 'Copied')
async function invite() {
  if (!(await form.submit(() => post(`${api}/guests`, { channel: props.about.id, email: email.value, until: until.value })))) return
  dialog.value = null
  toast('Invitation sent')
  await refresh()
}
async function move() {
  if (!(await form.submit(() => put(`${api}/guests/${moving.value!.id}`, { until: until.value })))) return
  moving.value = null
  await refresh()
}
async function end() {
  if (!(await attempt(() => remove(`${api}/guests/${ending.value!.id}`)))) return
  ending.value = null
  await refresh()
}
async function stop() {
  if (!(await attempt(() => remove(`${path}/${stopping.value!.id}`)))) return
  stopping.value = null
  await refresh()
}
</script>

<template>
  <section v-if="mayInvite" aria-label="Guests">
    <div class="flex items-center justify-between gap-2"><h3 class="font-semibold">Guests</h3><UButton size="sm" color="neutral" variant="outline" icon="i-lucide-user-plus" @click="open('guest')">Invite a guest</UButton></div>
    <p class="mt-1 text-quiet">People from outside the company. They see this channel and nothing else, until the day you choose.</p>
    <ul class="mt-2 space-y-2">
      <li v-for="g in here" :key="g.id" class="flex items-center gap-2">
        <div class="min-w-0 flex-1"><p class="truncate font-medium">{{ g.name ?? g.email }}</p><p class="text-xs text-quiet">{{ g.name ? 'Until' : 'Not joined yet. Until' }} {{ formatDate(g.until) }}</p></div>
        <UDropdownMenu :content="{ align: 'end' }" :items="[{ label: 'Change the last day', onSelect: () => { until = g.until; form.problem.value = ''; moving = g } }, { label: g.name ? 'End now' : 'Take back', color: 'error', onSelect: () => void (ending = g) }]"><UButton size="xs" color="neutral" variant="ghost" icon="i-lucide-ellipsis" :aria-label="`Change ${g.name ?? g.email}`" /></UDropdownMenu>
      </li>
    </ul>
  </section>

  <section v-if="bots.data.value?.length || about.mayManage" aria-label="Bots">
    <div class="flex items-center justify-between gap-2"><h3 class="font-semibold">Bots</h3><UButton v-if="about.mayManage && !about.archived" size="sm" color="neutral" variant="outline" icon="i-lucide-bot" @click="open('bot')">Add a bot</UButton></div>
    <p class="mt-1 text-quiet">Other programs that write here. They can read nothing.</p>
    <ul class="mt-2 space-y-2">
      <li v-for="b in bots.data.value" :key="b.id" class="flex items-center gap-2">
        <UIcon name="i-lucide-bot" class="size-5 shrink-0 text-quiet" />
        <div class="min-w-0 flex-1"><p class="truncate font-medium">{{ b.name }}</p><p class="text-xs text-quiet">{{ b.usedAt ? `Last wrote ${formatMoment(b.usedAt)}` : 'Wrote nothing yet' }}. Added by {{ b.by }}</p></div>
        <UButton v-if="about.mayManage" size="xs" color="neutral" variant="ghost" icon="i-lucide-trash-2" :aria-label="`Remove ${b.name}`" @click="stopping = b" />
      </li>
    </ul>
  </section>

  <ModalDialog v-if="dialog === 'bot'" title="Add a bot" @close="dialog = null">
    <form v-if="!address" class="space-y-4" novalidate @submit.prevent="add">
      <TextField v-model="name" label="Name" maxlength="60" required help="It stands above its messages, such as Build server or Alarm." :error="form.fields.value.name" />
      <p v-if="form.problem.value && !form.fields.value.name" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p><UButton type="submit" :loading="form.busy.value">Add</UButton>
    </form>
    <div v-else class="space-y-4 text-sm">
      <p>Give this address to the other program. Whoever has it can write here, so keep it secret. <strong>It is shown only now.</strong></p>
      <div class="flex gap-2"><input :value="address" readonly class="input font-mono text-xs" aria-label="Secret address" @focus="($event.target as HTMLInputElement).select()"><UButton color="neutral" variant="outline" icon="i-lucide-copy" @click="copy">Copy</UButton></div>
      <p class="text-quiet">The program sends a POST request with JSON such as</p>
      <pre class="overflow-x-auto rounded-lg border border-line bg-raised p-3 text-xs">{"text": "Build 12 is done"}</pre>
      <UButton @click="dialog = null">Done</UButton>
    </div>
  </ModalDialog>
  <ModalDialog v-if="dialog === 'guest'" title="Invite a guest" @close="dialog = null">
    <form class="space-y-4" novalidate @submit.prevent="invite">
      <TextField v-model="email" type="email" label="Email" required :error="form.fields.value.email" />
      <TextField v-model="until" type="date" label="Last day" required :error="form.fields.value.until" />
      <p class="text-sm text-quiet">They can also read all earlier messages and files of this channel.</p>
      <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p><UButton type="submit" :loading="form.busy.value">Send invitation</UButton>
    </form>
  </ModalDialog>
  <ModalDialog v-if="moving" title="Change the last day" @close="moving = null">
    <form class="space-y-4" novalidate @submit.prevent="move">
      <TextField v-model="until" type="date" label="Last day" required :error="form.fields.value.until" />
      <p v-if="form.problem.value && !form.fields.value.until" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p><UButton type="submit" :loading="form.busy.value">Save</UButton>
    </form>
  </ModalDialog>
  <ModalDialog v-if="ending" :title="ending.name ? `End the visit of ${ending.name}?` : `Take back the invitation of ${ending.email}?`" @close="ending = null"><p class="mb-4 text-sm text-quiet">{{ ending.name ? 'They cannot open the app any more. What they wrote stays.' : 'The link in their email stops working.' }}</p><UButton color="error" @click="end">{{ ending.name ? 'End now' : 'Take back' }}</UButton></ModalDialog>
  <ModalDialog v-if="stopping" :title="`Remove ${stopping.name}?`" @close="stopping = null"><p class="mb-4 text-sm text-quiet">Its address stops working. What it wrote stays.</p><UButton color="error" @click="stop">Remove</UButton></ModalDialog>
</template>
