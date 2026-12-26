<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get, post, remove } from '../../core/api'
import { formatMoment, formatNumber } from '../../core/format'
import type { Rec, RecordType } from '../../core/records/types'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import { useForm } from '../../core/ui/form'
import { attempt } from '../../core/ui/toast'
import ProgressBar from './ProgressBar.vue'
import type { Part, State, Try, Work } from './types'

const props = defineProps<{ type: RecordType; record: Rec }>()
interface View { id: string; course: string; state: State; version: number; newest: number; outside: boolean; canEdit: boolean; parts: Part[]; missing: string[]; attempts: { lesson: string; attempt: Try }[]; works: { lesson: string; work: Work }[]; practice: { lesson: string; passed: boolean; note: string | null; signedBy: string; signedAt: string }[]; certificate: string | null; feedback: { stars: number; text: string | null } | null }
const at = `/api/m/learning/enrolments/${props.record.id}`
const client = useQueryClient()
const { data, error } = useQuery({ queryKey: ['learning-enrolment', props.record.id, computed(() => props.record.version)], queryFn: () => get<View>(at) })
const refresh = () => Promise.all([client.invalidateQueries({ queryKey: ['learning-enrolment', props.record.id] }), client.invalidateQueries({ queryKey: ['record', 'learning.enrolment', props.record.id] })])
const lessons = computed(() => data.value?.parts.flatMap((p) => p.lessons) ?? [])
const tries = (lesson: string) => data.value!.attempts.filter((a) => a.lesson === lesson).map((a) => a.attempt)
const works = (lesson: string) => data.value!.works.filter((a) => a.lesson === lesson).map((a) => a.work)
const icon = { DONE: 'i-lucide-circle-check', OPEN: 'i-lucide-circle', LOCKED: 'i-lucide-lock' }
async function move() {
  if (!window.confirm(`Move to version ${data.value!.newest}? Lessons that are in both versions stay done. New lessons have to be done, too.`)) return
  if (await attempt(() => post(`${at}/move`), 'Moved')) await refresh()
}
const extra = async (lesson: string) => { if (await attempt(() => post(`${at}/extra/${lesson}`), 'One more attempt given')) await refresh() }
const form = useForm()
const signing = ref<{ key: string; title: string } | null>(null)
const note = ref('')
function startSigning(l: { key: string; title: string }) { note.value = ''; form.fields.value = {}; form.problem.value = ''; signing.value = l }
async function sign(passed: boolean) {
  if (!(await form.submit(() => post(`${at}/sign/${signing.value!.key}`, { passed, note: note.value || null })))) return
  signing.value = null
  await refresh()
}
const link = ref('')
const make = () => attempt(async () => { link.value = (await post<{ url: string }>(`${at}/link`)).url })
const copy = () => attempt(() => navigator.clipboard.writeText(link.value), 'Copied')
async function stop() {
  if (!window.confirm('Stop all private links of this person? Links in emails they already have stop working, too.')) return
  if (await attempt(() => remove(`${at}/link`), 'The links do not work any more')) link.value = ''
}
</script>

<template>
  <section class="panel space-y-4 p-4 text-sm" aria-label="Progress">
    <h2 class="font-semibold">Progress</h2>
    <p v-if="error" role="alert" class="text-bad">{{ error.message }}</p>
    <USkeleton v-else-if="!data" class="h-32 w-full" aria-label="Loading" />
    <template v-else>
      <ProgressBar :value="Number(record.values.progress ?? 0)" />
      <div v-if="data.state === 'ACTIVE' && data.missing.length"><h3 class="mb-1.5 font-medium">Still needed</h3><ul class="space-y-1.5"><li v-for="(m, i) in data.missing" :key="i" class="flex gap-2"><UIcon name="i-lucide-circle-dashed" class="mt-0.5 size-4 shrink-0 text-quiet" /><span class="min-w-0 break-words">{{ m }}</span></li></ul></div>
      <div><h3 class="mb-1.5 font-medium">Lessons, version {{ data.version }}</h3>
        <ul class="space-y-2">
          <li v-for="l in lessons" :key="l.key" class="flex gap-2"><UIcon :name="icon[l.state]" class="mt-0.5 size-4 shrink-0" :class="l.state === 'DONE' ? 'text-success' : 'text-quiet'" :title="l.state === 'DONE' ? 'Done' : 'Not done'" />
            <div class="min-w-0 break-words">{{ l.title }}<span v-if="!l.required" class="text-quiet">, not required</span>
              <p v-for="t in tries(l.key)" :key="t.id"><RouterLink v-if="t.state !== 'OPEN'" :to="`/learning/marking/attempt/${t.id}`" class="link">Attempt {{ t.number }}: {{ t.state === 'WAITING' ? 'waits for marking' : `${formatNumber(t.score)}%` }}</RouterLink><span v-else class="text-quiet">Attempt {{ t.number }} is open</span></p>
              <p v-for="w in works(l.key)" :key="w.id"><RouterLink :to="`/learning/marking/assignment/${w.id}`" class="link"><template v-if="works(l.key).length > 1">{{ w.number }}. </template>Handed in: {{ w.points ? `${formatNumber(w.points)} points` : 'waits for marking' }}</RouterLink></p>
              <p v-for="(p, i) in data.practice.filter((x) => x.lesson === l.key)" :key="i" class="text-quiet">{{ p.passed ? 'Signed' : 'Not right yet' }} by {{ p.signedBy }}, {{ formatMoment(p.signedAt) }}<template v-if="p.note">: {{ p.note }}</template></p>
              <button v-if="data.canEdit && data.state === 'ACTIVE' && l.kind === 'PRACTICE' && l.state === 'OPEN'" type="button" class="link" @click="startSigning(l)">Sign<span class="sr-only"> {{ l.title }}</span></button>
              <button v-if="data.canEdit && data.state === 'ACTIVE' && l.kind === 'QUIZ' && l.note?.includes('No attempts are left')" type="button" class="link" @click="extra(l.key)">Give one more attempt</button>
            </div>
          </li>
        </ul>
      </div>
      <p v-if="data.feedback"><span class="font-medium">{{ data.feedback.stars }} of 5 stars.</span><span v-if="data.feedback.text" class="block whitespace-pre-wrap break-words">{{ data.feedback.text }}</span></p>
      <UButton v-if="data.certificate" :to="`/r/learning.certificate/${data.certificate}`" color="neutral" variant="outline" icon="i-lucide-award">Certificate</UButton>
      <UButton v-if="data.canEdit && data.state === 'ACTIVE' && data.version < data.newest" color="neutral" variant="outline" @click="move">Move to version {{ data.newest }}</UButton>
    </template>
  </section>
  <ModalDialog v-if="signing" :title="signing.title" @close="signing = null">
    <form class="space-y-4 text-sm" novalidate @submit.prevent>
      <p>Did you see {{ record.values.learner }} do this, and was it right? Your name and the time are kept.</p>
      <FormField v-slot="x" label="Note" help="Needed when it was not right yet." :error="form.fields.value.note"><textarea :id="x.id" v-model="note" class="input min-h-20" rows="3" maxlength="2000" :aria-invalid="x.invalid" :aria-describedby="x.describedby" /></FormField>
      <p v-if="form.problem.value && !form.fields.value.note" role="alert" class="text-bad">{{ form.problem.value }}</p>
      <div class="flex flex-wrap gap-2"><UButton :loading="form.busy.value" @click="sign(true)">It was right, sign</UButton><UButton color="neutral" variant="outline" :disabled="form.busy.value" @click="sign(false)">Not right yet</UButton></div>
    </form>
  </ModalDialog>
  <section v-if="data?.outside && data.canEdit" class="panel space-y-3 p-4 text-sm" aria-label="Private link">
    <h2 class="font-semibold">Private link</h2>
    <p class="text-quiet">This person has no login. Every email brings a link that opens all their courses.</p>
    <div v-if="link" class="flex gap-2"><input class="input min-w-0" readonly :value="link" aria-label="Private link" @focus="($event.target as HTMLInputElement).select()" /><UButton color="neutral" variant="outline" icon="i-lucide-copy" @click="copy">Copy</UButton></div>
    <div class="flex flex-wrap gap-2"><UButton v-if="!link" color="neutral" variant="outline" icon="i-lucide-link" @click="make">Make a link</UButton><UButton color="neutral" variant="ghost" icon="i-lucide-unlink" @click="stop">Stop all links</UButton></div>
  </section>
</template>
