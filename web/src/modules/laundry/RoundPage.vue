<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, reactive, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { get, post } from '../../core/api'
import { formatDate, today } from '../../core/format'
import LinkInput from '../../core/records/LinkInput.vue'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import PageHeader from '../../core/ui/PageHeader.vue'
import SignaturePad from '../../core/ui/SignaturePad.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'
import SelectField from './SelectField.vue'
import { API, decimal, plural, type Named, type Window } from './kit'
import { photo } from './photo'

interface Stop extends Named { roundId: string | null; address: string; phone: string; kind: string; state: string; windowName: string; weekly: boolean; orderNumber: string | null; bags: number | null; photo: string | null }
interface Board { day: string; rounds: { id: string; number: string; driver: string }[]; stops: Stop[] }
const route = useRoute()
const client = useQueryClient()
const planning = computed(() => route.path === '/laundry/rounds')
const day = ref(typeof route.query.day === 'string' ? route.query.day : today())
const { data, error } = useQuery({ queryKey: computed(() => ['laundry', 'rounds', day.value, planning.value]), queryFn: () => get<Board>(API + `/rounds?day=${day.value}&planned=${planning.value}`), enabled: () => !!day.value })
const active = ref<Stop | null>(null)
const kind = ref<'ROUND' | 'STOP' | 'FINISH' | 'ASSIGN' | 'CANCEL' | null>(null)
const visit = reactive({ requestId: '', windowId: '', day: '', ticketId: null as string | null, name: '', address: '', phone: '', email: '', kind: 'COLLECT', weekly: false })
const round = reactive({ requestId: '', day: '', driver: '' })
const finish = reactive({ state: 'DONE', bags: '1', signature: '', note: '' })
const signed = ref<string | null>(null)
const file = ref<File | null>(null)
const roundId = ref('')
const { data: windows } = useQuery({ queryKey: computed(() => ['laundry', 'windows', visit.day]), queryFn: () => get<Window[]>(API + '/windows?from=' + visit.day), enabled: () => kind.value === 'STOP' && !!visit.day })
watch(() => visit.day, () => { visit.windowId = '' })
const form = useForm()
const e = computed(() => form.fields.value)
const titles = { ROUND: 'Add a round', STOP: 'Add a stop', FINISH: 'Finish a stop', ASSIGN: 'Put stop on a round', CANCEL: 'Cancel this stop' }

function begin(what: NonNullable<typeof kind.value>, stop: Stop | null = null) {
  form.problem.value = ''
  form.fields.value = {}
  active.value = stop
  if (what === 'ROUND') Object.assign(round, { requestId: crypto.randomUUID(), day: day.value, driver: '' })
  if (what === 'STOP') Object.assign(visit, { requestId: crypto.randomUUID(), day: day.value, kind: 'COLLECT', ticketId: null, name: '', address: '', phone: '', email: '', windowId: '', weekly: false })
  if (what === 'FINISH') { Object.assign(finish, { state: 'DONE', bags: '1', signature: '', note: '' }); signed.value = null; file.value = null }
  roundId.value = stop?.roundId ?? ''
  kind.value = what
}
async function save() {
  const path = API + '/stops/' + active.value?.id
  if (!(await form.submit(async () => {
    switch (kind.value) {
      case 'ROUND': await post(API + '/rounds', round); break
      case 'STOP': await post(API + '/stops', { ...visit, windowId: visit.windowId || null, weekly: visit.kind === 'COLLECT' && visit.weekly }); break
      case 'ASSIGN': await post(path + '/assign', { roundId: roundId.value || null }); break
      case 'CANCEL': await post(path + '/cancel'); break
      case 'FINISH': {
        if (finish.state === 'DONE' && active.value?.kind === 'DELIVER') {
          if (file.value) await photo(path + '/photo', file.value)
          else if (signed.value) {
            const encoded = signed.value.split(',').at(-1)!
            const png = Uint8Array.from(atob(encoded), (ch) => ch.charCodeAt(0))
            await photo(path + '/photo', new File([png], 'signature.png', { type: 'image/png' }))
          }
        }
        await post(path + '/finish', { ...finish, bags: decimal(finish.bags) })
        break
      }
    }
  }))) return
  if (kind.value === 'ROUND') day.value = round.day
  if (kind.value === 'STOP') day.value = visit.day
  kind.value = null
  await client.invalidateQueries({ queryKey: ['laundry'] })
  toast('Saved')
}
const nameOfRound = (id: string | null) => data.value?.rounds.find((r) => r.id === id)
const setPhoto = (event: Event) => { file.value = (event.target as HTMLInputElement).files?.[0] ?? null }
</script>

<template>
  <PageHeader :title="planning ? 'Plan laundry rounds' : 'Driver stops'">
    <template v-if="planning"><UButton color="neutral" variant="outline" @click="begin('ROUND')">Add a round</UButton><UButton @click="begin('STOP')">Add a stop</UButton></template>
  </PageHeader>
  <section class="max-w-3xl space-y-4">
    <div class="max-w-xs"><TextField v-model="day" label="Round date" type="date" /></div>
    <p v-if="error" class="text-bad" role="alert">{{ error.message }}</p>
    <template v-if="data">
      <ul v-if="data.rounds.length" class="flex flex-wrap gap-2"><li v-for="r in data.rounds" :key="r.id" class="panel px-3 py-2 text-sm">{{ r.number }} · {{ r.driver }}</li></ul>
      <p v-if="!data.stops.length" class="text-quiet">There are no stops on this day.</p>
      <ul class="space-y-3">
        <li v-for="s in data.stops" :key="s.id" class="panel space-y-2 p-4 text-sm">
          <div class="flex flex-wrap items-baseline justify-between gap-2"><h2 class="min-w-0 break-words font-semibold">{{ s.name }}</h2><span :class="s.state === 'DONE' ? 'text-success' : s.state === 'MISSED' ? 'text-warning' : 'text-quiet'">{{ s.state === 'WAITING' ? s.kind === 'COLLECT' ? 'Collection' : 'Delivery' : s.state === 'DONE' ? 'Done' : 'Missed' }}</span></div>
          <p class="break-words">{{ s.address }}</p>
          <p class="text-quiet">{{ s.windowName || 'Any time' }}<template v-if="s.orderNumber"> · {{ s.orderNumber }}</template><template v-if="s.weekly"> · Weekly</template></p>
          <p v-if="planning" class="text-quiet">{{ nameOfRound(s.roundId)?.driver || 'Needs a round' }}</p>
          <a v-if="s.phone" class="link" :href="`tel:${s.phone}`">{{ s.phone }}</a>
          <p v-if="s.bags" class="text-success">{{ plural(s.bags, 'bag') }}</p>
          <div class="flex flex-wrap gap-2">
            <UButton v-if="planning && s.state === 'WAITING'" size="sm" color="neutral" variant="outline" @click="begin('ASSIGN', s)">Choose round</UButton>
            <UButton v-if="planning && (s.state === 'WAITING' || s.weekly)" size="sm" color="neutral" variant="ghost" @click="begin('CANCEL', s)">{{ s.state === 'WAITING' ? 'Cancel stop' : 'End weekly visits' }}</UButton>
            <UButton v-if="!planning && s.state === 'WAITING'" size="sm" @click="begin('FINISH', s)">Finish stop</UButton>
          </div>
        </li>
      </ul>
    </template>
  </section>
  <ModalDialog v-if="kind" :title="titles[kind]" @close="kind = null">
    <form class="space-y-3" novalidate @submit.prevent="save">
      <template v-if="kind === 'ROUND'">
        <TextField v-model="round.day" label="Date" type="date" :error="e.day" />
        <TextField v-model="round.driver" label="Driver name" :error="e.driver" />
      </template>
      <template v-if="kind === 'STOP'">
        <SelectField v-model="visit.kind" label="Kind of stop" :options="[{ value: 'COLLECT', label: 'Collection' }, { value: 'DELIVER', label: 'Delivery' }]" :error="e.kind" />
        <TextField v-model="visit.day" label="Date" type="date" :error="e.day" />
        <SelectField v-model="visit.windowId" label="Window" :placeholder="visit.kind === 'COLLECT' ? 'Choose a window' : 'Any time'" :error="e.windowId" :options="(windows ?? []).filter(w => w.day === visit.day).map(w => ({ value: w.id, label: w.name + ' · ' + w.starts + '–' + w.ends }))" />
        <FormField v-if="visit.kind === 'DELIVER'" v-slot="f" label="Laundry order" required :error="e.ticketId"><LinkInput :id="f.id" v-model="visit.ticketId" link-to="laundry.ticket" :invalid="f.invalid" :describedby="f.describedby" /></FormField>
        <TextField v-model="visit.name" label="Name" :error="e.name" />
        <TextField v-model="visit.address" label="Address" :error="e.address" />
        <TextField v-model="visit.phone" label="Phone" type="tel" :error="e.phone" />
        <TextField v-model="visit.email" label="Email" type="email" :error="e.email" />
        <label v-if="visit.kind === 'COLLECT'" class="flex items-center gap-2 text-sm"><input v-model="visit.weekly" type="checkbox"> Repeat every week</label>
      </template>
      <template v-if="kind === 'ASSIGN'">
        <p class="text-sm">{{ active?.name }} · {{ formatDate(day) }}</p>
        <SelectField v-model="roundId" label="Round" placeholder="No round" :error="e.roundId" :options="(data?.rounds ?? []).map(r => ({ value: r.id, label: r.number + ' · ' + r.driver }))" />
      </template>
      <p v-if="kind === 'CANCEL'" class="text-sm">Cancel the stop for {{ active?.name }}<template v-if="active?.weekly"> and end its weekly visits</template>?</p>
      <template v-if="kind === 'FINISH'">
        <SelectField v-model="finish.state" label="What happened" :error="e.state" :options="[{ value: 'DONE', label: 'Done' }, { value: 'MISSED', label: 'Missed' }]" />
        <TextField v-if="finish.state === 'DONE'" v-model="finish.bags" label="Bags counted" inputmode="numeric" :error="e.bags" />
        <TextField v-model="finish.note" :label="finish.state === 'MISSED' ? 'Reason' : 'Stop note'" :error="e.note" />
        <template v-if="active?.kind === 'DELIVER' && finish.state === 'DONE'">
          <SignaturePad v-model="signed" />
          <TextField v-model="finish.signature" label="Signed name" :error="e.signature" />
          <FormField v-slot="f" label="Delivery photo" :error="e.photo"><input :id="f.id" class="input min-w-0 w-full" type="file" accept="image/jpeg,image/png,image/webp" @change="setPhoto" /></FormField>
        </template>
      </template>
      <p v-if="form.problem.value && !Object.keys(e).length" role="alert" class="text-bad">{{ form.problem.value }}</p>
      <UButton type="submit" :loading="form.busy.value">{{ kind === 'CANCEL' ? 'Confirm cancellation' : 'Save' }}</UButton>
    </form>
  </ModalDialog>
</template>
