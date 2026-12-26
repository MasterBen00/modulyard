<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, reactive, ref } from 'vue'
import { get, post, put, remove } from '../../core/api'
import { formatDate, today } from '../../core/format'
import { can, me } from '../../core/session'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { attempt } from '../../core/ui/toast'
import { type Figure, showFigure } from './reports'

interface Goal {
  id: string; name: string; figure: string; title: string; kind: Figure['kind']; way: 'AT_LEAST' | 'AT_MOST'; amount: string; from: string; to: string; ownerId: string; owner: string; mine: boolean
  note: string | null; notedAt: string | null; value: string | null; expected: string | null; percent: number | null; state: keyof typeof STATES; problem: string | null
}
const STATES = {
  LATER: ['Not started', 'neutral'], ON_TRACK: ['On track', 'primary'], BEHIND: ['Behind', 'warning'], REACHED: ['Reached', 'success'], MISSED: ['Missed', 'error'], UNKNOWN: ['Not known', 'neutral'],
} as const

const props = defineProps<{ figures: Figure[] }>()
const client = useQueryClient()
const { data } = useQuery({ queryKey: ['goals'], queryFn: () => get<Goal[]>('/api/goals') })
const old = ref(false)
const shown = computed(() => (data.value ?? []).filter((g) => old.value || g.to >= today()))
const mayEdit = computed(() => can('reports.targets.edit'))
const people = useQuery({ queryKey: ['report-people'], queryFn: () => get<{ id: string; name: string }[]>('/api/report-emails/people'), enabled: mayEdit })
const again = () => client.invalidateQueries({ queryKey: ['goals'] })
const open = ref(false)
const form = reactive({ id: '', name: '', figure: '', way: 'AT_LEAST', amount: '', from: '', to: '', ownerId: '' })
const chosen = computed(() => props.figures.find((f) => f.key === form.figure))
const { busy, problem, fields, submit } = useForm()
function start(g?: Goal) {
  Object.assign(form, g ? { id: g.id, name: g.name, figure: g.figure, way: g.way, amount: String(g.amount), from: g.from, to: g.to, ownerId: g.ownerId }
    : { id: '', name: '', figure: '', way: 'AT_LEAST', amount: '', from: today(), to: `${today().slice(0, 4)}-12-31`, ownerId: me.value!.userId })
  fields.value = {}; problem.value = ''
  open.value = true
}
async function save() {
  const { id, ...rest } = form
  const body = { ...rest, figure: form.figure || null, amount: String(form.amount).replaceAll(',', '').trim() || null, from: form.from || null, to: form.to || null, ownerId: form.ownerId || null }
  if (await submit(() => (id ? put(`/api/goals/${id}`, body) : post('/api/goals', body)))) { open.value = false; await again() }
}
async function drop() { if (await attempt(() => remove(`/api/goals/${form.id}`), 'Goal removed')) { open.value = false; await again() } }
const noting = ref<Goal | null>(null)
const note = ref('')
async function saveNote() { if (await submit(() => put(`/api/goals/${noting.value!.id}/note`, { note: note.value }))) { noting.value = null; await again() } }
</script>

<template>
  <section v-if="mayEdit || data?.length" class="mb-8 max-w-4xl" aria-label="Goals">
    <div class="mb-3 flex flex-wrap items-center justify-between gap-2">
      <h2 class="flex items-center gap-2 font-semibold"><UIcon name="i-lucide-flag" class="size-4 text-quiet" />Goals</h2>
      <div class="flex items-center gap-4">
        <label v-if="data?.some((g) => g.to < today())" class="flex items-center gap-2 text-sm"><input v-model="old" type="checkbox" class="size-4 accent-brand" />Show ended goals</label>
        <UButton v-if="mayEdit" color="neutral" variant="outline" icon="i-lucide-plus" @click="start()">Add a goal</UButton>
      </div>
    </div>
    <p v-if="data && !shown.length" class="text-sm text-quiet">A goal says what a figure should become, by when, and who looks after it. That person hears when it falls behind.</p>
    <ul v-else class="panel divide-y divide-line text-sm">
      <li v-for="g in shown" :key="g.id" class="px-4 py-4">
        <div class="flex flex-wrap items-start gap-x-4 gap-y-2">
          <div class="min-w-0 flex-1 basis-64">
            <p class="font-medium break-words">{{ g.name }} <UBadge :color="STATES[g.state][1]" variant="outline" class="ml-1 rounded-full bg-panel">{{ STATES[g.state][0] }}</UBadge></p>
            <p class="text-quiet">{{ g.title }}: {{ g.way === 'AT_LEAST' ? 'at least' : 'at most' }} {{ showFigure(g, g.amount) }}, from {{ formatDate(g.from) }} to {{ formatDate(g.to) }}. {{ g.owner }}</p>
          </div>
          <div class="flex gap-1">
            <UButton v-if="g.mine || mayEdit" size="sm" color="neutral" variant="ghost" :aria-label="`Write a note about ${g.name}`" @click="noting = g; note = g.note ?? ''">Note</UButton>
            <UButton v-if="mayEdit" size="sm" color="neutral" variant="ghost" :aria-label="`Change ${g.name}`" @click="start(g)">Change</UButton>
          </div>
        </div>
        <template v-if="g.value !== null">
          <div v-if="g.percent !== null" class="mt-2 h-1.5 overflow-hidden rounded-full bg-line" role="progressbar" :aria-label="`${g.name}: from the start to the goal`" :aria-valuenow="Math.min(100, g.percent)" aria-valuemin="0" aria-valuemax="100">
            <div class="h-full rounded-full" :class="g.state === 'BEHIND' ? 'bg-warning' : g.state === 'MISSED' ? 'bg-bad' : 'bg-brand'" :style="{ width: `${Math.min(100, g.percent)}%` }" />
          </div>
          <p class="mt-1.5 tabular-nums">Now {{ showFigure(g, g.value) }}<span v-if="g.expected !== null && g.to >= today()" class="text-quiet">. At an even speed it would be {{ showFigure(g, g.expected) }} today.</span></p>
        </template>
        <p v-if="g.note" class="mt-1.5 whitespace-pre-line break-words"><span class="text-quiet">Note:</span> {{ g.note }}</p>
        <p v-if="g.problem" class="mt-1 text-bad">{{ g.problem }}</p>
      </li>
    </ul>
    <ModalDialog v-if="open" :title="form.id ? 'Change the goal' : 'Add a goal'" @close="open = false">
      <form class="space-y-4" novalidate @submit.prevent="save">
        <TextField v-model="form.name" label="Goal" required maxlength="200" placeholder="Sell more in the new shop" :error="fields.name" />
        <FormField v-slot="f" label="Figure" required :error="fields.figure"><select :id="f.id" v-model="form.figure" class="input" :aria-invalid="f.invalid" :aria-describedby="f.describedby"><option value="" disabled>Choose…</option><option v-for="x in figures" :key="x.key" :value="x.key">{{ x.title }}</option></select></FormField>
        <p v-if="chosen" class="text-sm text-quiet">{{ chosen.about }}</p>
        <div class="grid grid-cols-2 gap-4">
          <FormField v-slot="f" label="It should be" :error="fields.way"><select :id="f.id" v-model="form.way" class="input"><option value="AT_LEAST">At least</option><option value="AT_MOST">At most</option></select></FormField>
          <FormField v-slot="f" label="Amount" required :error="fields.amount"><input :id="f.id" v-model="form.amount" class="input" inputmode="decimal" :aria-invalid="f.invalid" :aria-describedby="f.describedby" /></FormField>
          <TextField v-model="form.from" type="date" label="From" required :error="fields.from" />
          <TextField v-model="form.to" type="date" label="To" required :error="fields.to" />
        </div>
        <FormField v-slot="f" label="Who looks after it" required :error="fields.ownerId"><select :id="f.id" v-model="form.ownerId" class="input" :aria-invalid="f.invalid" :aria-describedby="f.describedby"><option value="" disabled>Choose…</option><option v-for="p in people.data.value" :key="p.id" :value="p.id">{{ p.name }}</option></select></FormField>
        <p v-if="problem && !Object.keys(fields).length" role="alert" class="text-sm text-bad">{{ problem }}</p>
        <div class="flex justify-between gap-3"><UButton type="submit" :loading="busy">Save</UButton><UButton v-if="form.id" color="error" variant="outline" @click="drop">Remove goal</UButton></div>
      </form>
    </ModalDialog>
    <ModalDialog v-if="noting" title="How is it going?" @close="noting = null">
      <form class="space-y-4" novalidate @submit.prevent="saveNote">
        <FormField v-slot="f" label="Note" :error="fields.note" help="Everybody who sees the goal can read it."><textarea :id="f.id" v-model="note" class="input min-h-24" rows="4" :aria-describedby="f.describedby" /></FormField>
        <UButton type="submit" :loading="busy">Save</UButton>
      </form>
    </ModalDialog>
  </section>
</template>
