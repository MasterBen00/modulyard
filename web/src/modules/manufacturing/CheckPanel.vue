<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, reactive, ref } from 'vue'
import { post } from '../../core/api'
import { formatNumber } from '../../core/format'
import type { Rec, RecordType } from '../../core/records/types'
import { can } from '../../core/session'
import FormField from '../../core/ui/FormField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'

const props = defineProps<{ type: RecordType; record: Rec }>()
interface Question { id: string; question: string; least: string | null; most: string | null }
const client = useQueryClient()
const form = useForm()
const waits = computed(() => props.record.values.state === 'WAITING')
const questions = computed(() => (props.record.values.answers as Question[] | undefined) ?? [])
const answers = reactive<Record<string, { measured: string; ok: boolean | null; note: string }>>({})
for (const q of questions.value) answers[q.id] = { measured: '', ok: null, note: '' }
const numbered = (q: Question) => q.least !== null || q.most !== null
const limits = (q: Question) => (q.least !== null && q.most !== null ? `between ${formatNumber(q.least)} and ${formatNumber(q.most)}` : q.least !== null ? `at least ${formatNumber(q.least)}` : `at most ${formatNumber(q.most)}`)
function isGood(q: Question): boolean | null {
  const a = answers[q.id]!
  if (!numbered(q)) return a.ok
  if (!a.measured.trim() || Number.isNaN(Number(a.measured))) return null
  return (q.least === null || Number(a.measured) >= Number(q.least)) && (q.most === null || Number(a.measured) <= Number(q.most))
}
const bad = computed(() => questions.value.some((q) => isGood(q) === false))
const all = computed(() => Number(props.record.values.quantity))
const lots = computed(() => (props.record.values.lots as string[] | null) ?? [])
// With serial numbers, every piece goes its own way. Otherwise only the amounts count.
const each = computed(() => lots.value.length > 1 && lots.value.length === all.value)
const ways = reactive<Record<string, 'accept' | 'rework' | 'scrap' | 'back'>>({})
for (const l of lots.value) ways[l] = 'accept'
const sample = computed(() => props.record.values.sampleSize as number | null)
const found = ref('')
const tooMany = computed(() => sample.value !== null && Number(found.value || 0) > Number(props.record.values.mostBad))
const rework = ref('')
const scrap = ref('')
const back = ref('')
const mayGoBack = computed(() => !!props.record.values.receiptId)
const reason = ref('')
const note = ref('')
const reasons = useQuery({ queryKey: ['list', 'scrap-reasons'], enabled: waits, queryFn: () => post<{ rows: Rec[] }>('/api/records/manufacturing.scrap_reason/find', { size: 200 }) })
const going = (way: string) => lots.value.filter((l) => ways[l] === way)
const amounts = computed(() => {
  const again = each.value ? going('rework').length : Number(rework.value || 0)
  const away = each.value ? going('scrap').length : Number(scrap.value || 0)
  const home = each.value ? going('back').length : Number(back.value || 0)
  return { rework: again, scrap: away, back: home, accept: Math.round((all.value - again - away - home) * 1e6) / 1e6 }
})
const everything = (way: 'accept' | 'rework' | 'scrap' | 'back') => {
  for (const l of lots.value) ways[l] = way
  rework.value = way === 'rework' ? String(all.value) : ''
  scrap.value = way === 'scrap' ? String(all.value) : ''
  back.value = way === 'back' ? String(all.value) : ''
}
async function decide() {
  let order: string | null = null
  if (!(await form.submit(async () => {
    order = (await post<{ id: string | null }>(`/api/manufacturing/checks/${props.record.id}/decide`, {
      answers: questions.value.map((q) => ({ id: q.id, measured: answers[q.id]!.measured.trim() || null, ok: answers[q.id]!.ok, note: answers[q.id]!.note || null })), ...amounts.value,
      reworkLots: each.value ? going('rework') : null, scrapLots: each.value ? going('scrap') : null, backLots: each.value ? going('back') : null, reason: reason.value || null, note: note.value || null, bad: sample.value === null || found.value === '' ? null : Number(found.value),
    })).id
  }))) return
  toast(order ? 'Decided. A rework order is ready on the floor.' : 'Decided')
  await client.invalidateQueries()
}
</script>

<template>
  <section v-if="waits" class="panel p-4 text-sm" aria-label="Decide">
    <h2 class="font-semibold">Check {{ sample === null ? formatNumber(all) : `${formatNumber(sample)} of ${formatNumber(all)}` }} pieces</h2>
    <p v-if="sample !== null" class="mt-1">Take them from different places. All are good enough when at most {{ record.values.mostBad }} of them {{ record.values.mostBad === 1 ? 'is' : 'are' }} bad.</p>
    <p class="mt-1 text-quiet">{{ record.values.moment === 'STEP' ? 'The next step cannot use them before you decide.' : 'Nobody can sell or use them before you decide.' }}</p>
    <form v-if="can('manufacturing.quality_check.decide')" class="mt-4 space-y-4" novalidate @submit.prevent="decide">
      <fieldset v-for="(q, i) in questions" :key="q.id" class="border-t border-line pt-3">
        <legend class="sr-only">{{ q.question }}</legend>
        <p class="font-medium break-words" aria-hidden="true">{{ q.question }}</p>
        <div v-if="numbered(q)" class="mt-1.5 flex items-center gap-3"><input v-model="answers[q.id]!.measured" class="input w-28 text-right tabular-nums" inputmode="decimal" :aria-label="q.question" :aria-invalid="!!form.fields.value[`answers.${i}`]" /><span :class="isGood(q) === false ? 'text-bad' : 'text-quiet'">{{ limits(q) }}</span></div>
        <div v-else class="mt-1.5 flex gap-5"><label class="flex items-center gap-2"><input v-model="answers[q.id]!.ok" type="radio" :name="q.id" :value="true" class="size-4 accent-brand" />Yes</label><label class="flex items-center gap-2"><input v-model="answers[q.id]!.ok" type="radio" :name="q.id" :value="false" class="size-4 accent-brand" />No</label></div>
        <p v-if="form.fields.value[`answers.${i}`]" role="alert" class="mt-1 text-bad">{{ form.fields.value[`answers.${i}`] }}</p>
      </fieldset>
      <FormField v-if="sample !== null" v-slot="x" :label="`How many of the ${formatNumber(sample)} were bad?`" required :error="form.fields.value.bad"><input :id="x.id" v-model="found" class="input w-28 text-right tabular-nums" inputmode="numeric" :aria-invalid="x.invalid" :aria-describedby="x.describedby" /></FormField>
      <div class="border-t border-line pt-3">
        <p v-if="tooMany" class="mb-3 text-bad">Too many are bad, so do not accept the others unseen. Send them back, or look at every piece and write that down.</p>
        <p v-if="bad" class="mb-3 text-bad">Something is not as it should be. Decide what happens to the goods.</p>
        <div class="flex flex-wrap gap-2" role="group" aria-label="All of them"><UButton type="button" size="sm" color="neutral" variant="outline" @click="everything('accept')">Accept all</UButton><UButton type="button" size="sm" color="neutral" variant="outline" @click="everything('rework')">Rework all</UButton><UButton type="button" size="sm" color="neutral" variant="outline" @click="everything('scrap')">Throw all away</UButton><UButton v-if="mayGoBack" type="button" size="sm" color="neutral" variant="outline" @click="everything('back')">Send all back</UButton></div>
        <ul v-if="each" class="mt-3 max-h-72 divide-y divide-line overflow-y-auto">
          <li v-for="l in lots" :key="l" class="flex items-center justify-between gap-3 py-1.5"><span class="min-w-0 font-mono break-words">{{ l }}</span><select v-model="ways[l]" class="input w-36" :aria-label="l"><option value="accept">Accept</option><option value="rework">Rework</option><option value="scrap">Throw away</option><option v-if="mayGoBack" value="back">Send back</option></select></li>
        </ul>
        <div v-else class="mt-3 grid grid-cols-2 gap-3">
          <FormField v-slot="x" label="Rework"><input :id="x.id" v-model="rework" class="input text-right tabular-nums" inputmode="decimal" placeholder="0" /></FormField>
          <FormField v-slot="x" label="Throw away"><input :id="x.id" v-model="scrap" class="input text-right tabular-nums" inputmode="decimal" placeholder="0" /></FormField>
          <FormField v-if="mayGoBack" v-slot="x" label="Back to the supplier"><input :id="x.id" v-model="back" class="input text-right tabular-nums" inputmode="decimal" placeholder="0" /></FormField>
        </div>
        <p class="mt-2" :class="amounts.accept < 0 ? 'text-bad' : 'text-quiet'">{{ amounts.accept < 0 ? 'That is more than there is.' : `${formatNumber(amounts.accept)} will be accepted.` }}</p>
      </div>
      <template v-if="amounts.rework + amounts.scrap + amounts.back > 0 || tooMany">
        <FormField v-slot="x" label="What is wrong" :error="form.fields.value.reason"><select :id="x.id" v-model="reason" class="input" :aria-invalid="x.invalid" :aria-describedby="x.describedby"><option value="">{{ reasons.data.value?.rows.length ? 'Choose' : 'Write it below' }}</option><option v-for="r in reasons.data.value?.rows" :key="r.id" :value="r.id">{{ r.values.name }}</option></select></FormField>
        <FormField v-slot="x" label="Note" help="People who rework the goods see this." :error="form.fields.value.note"><textarea :id="x.id" v-model="note" class="input min-h-16" /></FormField>
      </template>
      <p v-if="form.problem.value && !Object.keys(form.fields.value).some((f) => f === 'reason' || f.startsWith('answers'))" role="alert" class="text-bad">{{ Object.values(form.fields.value)[0] ?? form.problem.value }}</p>
      <UButton type="submit" :loading="form.busy.value" :disabled="amounts.accept < 0">Decide</UButton>
    </form>
  </section>
  <section v-else-if="record.values.reworkId" class="panel p-4 text-sm" aria-label="Rework"><RouterLink :to="`/r/manufacturing.order/${record.values.reworkId}`" class="link">Rework order {{ record.labels.reworkId }}</RouterLink></section>
</template>
