<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, reactive, ref } from 'vue'
import { get, post, put } from '../../core/api'
import { formatNumber } from '../../core/format'
import type { Rec, RecordType } from '../../core/records/types'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'

/** Who votes at a meeting of the owners, what they voted, and what passed. */
const props = defineProps<{ type: RecordType; record: Rec }>()
interface Topic { id: string; name: string; needs: string; yes: string; no: string; neither: string; winning: boolean; passed: boolean | null }
interface Voter { unitId: string; unit: string; contactId: string; name: string; share: string; byName: string | null; votes: Record<string, string> }
interface View { state: string; meetsAt: string; units: number; present: string; quorum: number; enough: boolean; minutes: string | null; topics: Topic[]; voters: Voter[]; mayEdit: boolean }
const base = computed(() => `/api/property/meetings/${props.record.id}`)
const client = useQueryClient()
const { data } = useQuery({ queryKey: computed(() => ['meeting', props.record.id, props.record.version]), queryFn: () => get<View>(base.value) })
const NEEDS: Record<string, string> = { HALF: 'more yes than no', TWO_THIRDS: 'two thirds of the votes', ALL: 'yes from every unit' }
const CHOICES = [['YES', 'Yes'], ['NO', 'No'], ['NEITHER', 'Neither'], ['', 'No vote']] as const
const form = useForm()

const voter = ref<Voter | null>(null)
const typed = reactive({ byName: '', votes: {} as Record<string, string> })
function start(v: Voter) {
  Object.assign(typed, { byName: v.byName ?? '', votes: Object.fromEntries(data.value!.topics.map((t) => [t.id, v.votes[t.id] ?? ''])) })
  form.fields.value = {}; form.problem.value = ''; voter.value = v
}
async function vote() {
  const v = voter.value!
  const votes = Object.fromEntries(Object.entries(typed.votes).filter(([, choice]) => choice))
  if (!(await form.submit(() => put(`${base.value}/votes`, { unitId: v.unitId, contactId: v.contactId, byName: typed.byName || null, votes })))) return
  voter.value = null
  await client.invalidateQueries({ queryKey: ['meeting'] })
}

const closing = ref(false)
const minutes = ref('')
function startClosing() { form.fields.value = {}; form.problem.value = ''; closing.value = true }
async function close() {
  if (!(await form.submit(() => post(`${base.value}/close`, { minutes: minutes.value })))) return
  closing.value = false
  toast('The meeting is closed')
  await client.invalidateQueries()
}
const said = (v: Voter) => data.value!.topics.map((t) => CHOICES.find((c) => c[0] === (v.votes[t.id] ?? ''))![1]).join(', ')
</script>

<template>
  <section v-if="data && data.state !== 'DRAFT'" class="panel p-4 text-sm" aria-label="Votes">
    <div class="mb-2 flex flex-wrap items-center justify-between gap-2">
      <h2 class="font-semibold">Votes</h2>
      <UButton v-if="data.state === 'CALLED' && data.mayEdit" size="sm" color="neutral" variant="outline" @click="startClosing">Close the meeting</UButton>
    </div>
    <p class="mb-3" :class="data.enough ? 'text-quiet' : 'text-warning'">{{ formatNumber(data.present) }}% of {{ data.units === 1 ? '1 unit' : `${data.units} units` }} voted. {{ data.enough ? 'That is enough.' : `It needs ${data.quorum}%.` }}</p>
    <ul class="mb-4 space-y-3">
      <li v-for="t in data.topics" :key="t.id">
        <p class="flex flex-wrap items-center gap-2 font-medium break-words">{{ t.name }} <UBadge v-if="t.passed !== null" :color="t.passed ? 'success' : 'error'" variant="outline" class="rounded-full bg-panel">{{ t.passed ? 'Passed' : 'Not passed' }}</UBadge></p>
        <p class="tabular-nums text-quiet">{{ formatNumber(t.yes) }} yes, {{ formatNumber(t.no) }} no, {{ formatNumber(t.neither) }} neither. Needs {{ NEEDS[t.needs] }}.</p>
      </li>
    </ul>
    <p v-if="data.minutes" class="mb-4 border-t border-line pt-3 whitespace-pre-line break-words">{{ data.minutes }}</p>
    <ul class="divide-y divide-line border-t border-line">
      <li v-for="v in data.voters" :key="v.unitId + v.contactId" class="flex items-start justify-between gap-3 py-2">
        <div class="min-w-0">
          <p class="break-words"><span class="font-medium">{{ v.unit }}</span> {{ v.name }}<template v-if="Number(v.share) < 100">, {{ formatNumber(v.share) }}%</template></p>
          <p class="break-words text-quiet">{{ Object.keys(v.votes).length ? said(v) : 'Has not voted' }}<template v-if="v.byName">, by {{ v.byName }}</template></p>
        </div>
        <UButton v-if="data.state === 'CALLED' && data.mayEdit" size="sm" color="neutral" variant="outline" class="shrink-0" :aria-label="`Votes of ${v.name} for ${v.unit}`" @click="start(v)">Vote</UButton>
      </li>
    </ul>
    <ModalDialog v-if="voter" :title="`${voter.name}, ${voter.unit}`" @close="voter = null">
      <form class="space-y-4" novalidate @submit.prevent="vote">
        <fieldset v-for="t in data.topics" :key="t.id">
          <legend class="mb-1 font-medium break-words">{{ t.name }}</legend>
          <div class="flex flex-wrap gap-x-4 gap-y-1"><label v-for="c in CHOICES" :key="c[0]" class="flex min-h-9 items-center gap-1.5"><input v-model="typed.votes[t.id]" type="radio" :name="t.id" :value="c[0]" />{{ c[1] }}</label></div>
        </fieldset>
        <TextField v-model="typed.byName" label="Voted for them, if they did not come" :error="form.fields.value.byName" />
        <p v-if="form.problem.value && !form.fields.value.byName" role="alert" class="text-bad">{{ form.problem.value }}</p>
        <UButton type="submit" :loading="form.busy.value">Save votes</UButton>
      </form>
    </ModalDialog>
    <ModalDialog v-if="closing" title="Close the meeting" @close="closing = false">
      <form class="space-y-4" novalidate @submit.prevent="close">
        <p>The votes cannot be changed after this.</p>
        <FormField v-slot="f" label="Minutes" required :error="form.fields.value.minutes" help="What was said and decided."><textarea :id="f.id" v-model="minutes" class="input min-h-32" rows="6" :aria-invalid="f.invalid" :aria-describedby="f.describedby" /></FormField>
        <p v-if="form.problem.value && !form.fields.value.minutes" role="alert" class="text-bad">{{ form.problem.value }}</p>
        <UButton type="submit" :loading="form.busy.value">Close the meeting</UButton>
      </form>
    </ModalDialog>
  </section>
</template>
