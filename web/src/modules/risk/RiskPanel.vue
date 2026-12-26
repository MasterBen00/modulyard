<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get, post } from '../../core/api'
import { formatDate, formatMoment } from '../../core/format'
import type { Rec, RecordType } from '../../core/records/types'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'
import ActionsBox from './ActionsBox.vue'
import ProofPanel from './ProofPanel.vue'
import { levelLook, levels, orNull, useRefresh, works, type Control, type Rating } from './kit'

const props = defineProps<{ type: RecordType; record: Rec }>()
interface View { before: number; beforeLevel: string; now: number; level: string; controls: Control[]; ratings: Rating[]; canReview: boolean }
const { data } = useQuery({ queryKey: computed(() => ['side', props.type.key, props.record.id, 'score', props.record.version]), queryFn: () => get<View>(`/api/risk/risks/${props.record.id}`) })
const refresh = useRefresh()
const form = useForm()
const open = ref(false)
const chance = ref(1), effect = ref(1), note = ref('')
function start() {
  chance.value = Number(props.record.values.chanceNow)
  effect.value = Number(props.record.values.effectNow)
  note.value = ''
  open.value = true
}
async function save() {
  if (!(await form.submit(() => post(`/api/risk/risks/${props.record.id}/review`, { chanceNow: chance.value, effectNow: effect.value, note: orNull(note.value) })))) return
  toast('Saved')
  open.value = false
  await refresh()
}
</script>

<template>
  <section v-if="data" class="panel space-y-3 p-4 text-sm" aria-label="Score">
    <h2 class="font-semibold">Score</h2>
    <dl class="space-y-2">
      <div class="flex items-center justify-between gap-3"><dt class="text-quiet">Before controls</dt><dd class="tabular-nums">{{ record.values.chance }} × {{ record.values.effect }} = <b class="rounded px-1.5 py-0.5" :class="levelLook[data.beforeLevel]">{{ data.before }} {{ levels[data.beforeLevel] }}</b></dd></div>
      <div class="flex items-center justify-between gap-3"><dt class="text-quiet">With controls</dt><dd class="tabular-nums">{{ record.values.chanceNow }} × {{ record.values.effectNow }} = <b class="rounded px-1.5 py-0.5" :class="levelLook[data.level]">{{ data.now }} {{ levels[data.level] }}</b></dd></div>
    </dl>
    <UButton v-if="data.canReview" color="neutral" variant="outline" icon="i-lucide-refresh-cw" @click="start">Look again</UButton>
    <div v-if="data.controls.length" class="border-t border-line pt-3">
      <h3 class="font-medium">Why it is lower</h3>
      <ul class="mt-2 space-y-2.5"><li v-for="c in data.controls" :key="c.id"><RouterLink :to="`/r/risk.control/${c.id}`" class="link break-words">{{ c.name }}</RouterLink>, {{ works[c.works] }}
        <span class="block text-xs text-quiet"><template v-if="c.proofId">Newest proof: <a class="link" :href="`/api/risk/proof/${c.proofId}?preview=true`" target="_blank" rel="noopener">{{ c.proof }}</a>, {{ formatDate(c.proofAt!.slice(0, 10)) }}, {{ c.proofBy }}</template><template v-else>No proof yet</template><template v-if="c.lastDone">. Last done {{ formatDate(c.lastDone) }}</template></span>
        <span v-if="c.late" class="block text-xs text-bad">{{ c.late }} overdue</span></li></ul>
    </div>
    <div v-if="data.ratings.length > 1 || data.ratings[0]?.note" class="border-t border-line pt-3">
      <h3 class="font-medium">Scores over time</h3>
      <ul class="mt-2 max-h-56 space-y-2 overflow-y-auto"><li v-for="(r, i) in data.ratings" :key="i"><span class="tabular-nums">{{ r.chanceNow }} × {{ r.effectNow }} = {{ r.chanceNow * r.effectNow }} {{ levels[r.level] }}</span><span class="block text-xs text-quiet">{{ formatMoment(r.at) }}{{ r.person ? `, ${r.person}` : '' }}</span><span v-if="r.note" class="block break-words">{{ r.note }}</span></li></ul>
    </div>
  </section>
  <ActionsBox :type :record :name="String(record.values.name)" />
  <ProofPanel :type :record />
  <ModalDialog v-if="open" title="Look again" @close="open = false">
    <form class="space-y-4" novalidate @submit.prevent="save">
      <div class="grid grid-cols-2 gap-4">
        <FormField v-slot="x" label="Chance now" :error="form.fields.value.chanceNow"><select :id="x.id" v-model="chance" class="input"><option v-for="n in 5" :key="n" :value="n">{{ n }}{{ n === 1 ? ', rare' : n === 5 ? ', almost sure' : '' }}</option></select></FormField>
        <FormField v-slot="x" label="Effect now" :error="form.fields.value.effectNow"><select :id="x.id" v-model="effect" class="input"><option v-for="n in 5" :key="n" :value="n">{{ n }}{{ n === 1 ? ', small' : n === 5 ? ', disaster' : '' }}</option></select></FormField>
      </div>
      <FormField v-slot="x" label="What you looked at" required :error="form.fields.value.note"><textarea :id="x.id" v-model="note" rows="3" class="input" /></FormField>
      <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
      <UButton type="submit" :loading="form.busy.value">Save {{ chance * effect }}</UButton>
    </form>
  </ModalDialog>
</template>
