<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { post } from '../../core/api'
import { formatNumber } from '../../core/format'
import type { Rec } from '../../core/records/types'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'
import LotsField from './LotsField.vue'
import { readLots } from './lots'

const props = defineProps<{ url: string; left: string; unit: string; tracking: string; lot?: string; last?: boolean; reasons?: { id: string; name: string }[] }>()
const emit = defineEmits<{ close: []; done: [] }>()
const client = useQueryClient()
const form = useForm()
const good = ref(String(Number(props.left)))
const scrap = ref('')
const reason = ref('')
const note = ref('')
const lots = ref(props.lot ?? '')
const wrong = computed(() => Number(scrap.value) > 0)
const found = useQuery({ queryKey: ['list', 'scrap-reasons'], enabled: !props.reasons, queryFn: () => post<{ rows: Rec[] }>('/api/records/manufacturing.scrap_reason/find', { size: 200 }) })
const all = computed(() => props.reasons ?? found.data.value?.rows.map((r) => ({ id: r.id, name: r.values.name as string })) ?? [])
const track = computed(() => props.last && props.tracking !== 'NONE' && Number(good.value) > 0)
function wentWrong() { good.value = String(Math.max(0, Number(props.left) - Number(scrap.value || 0))) }
async function save() {
  if (!(await form.submit(() => post(props.url, { good: good.value || 0, scrap: scrap.value || 0, reason: reason.value || null, note: note.value || null, lots: track.value ? readLots(lots.value) : [] })))) return
  toast(wrong.value && !Number(good.value) ? 'Reported' : `${formatNumber(good.value)} reported`)
  emit('done')
  emit('close')
  await client.invalidateQueries()
}
</script>

<template>
  <ModalDialog title="Report what was made" @close="emit('close')">
    <form class="space-y-4" novalidate @submit.prevent="save">
      <div class="grid grid-cols-2 gap-4">
        <FormField v-slot="x" :label="`Good, in ${unit}`" :error="form.fields.value.good"><input :id="x.id" v-model="good" class="input min-h-12 text-right text-xl tabular-nums" inputmode="decimal" :aria-invalid="x.invalid" :aria-describedby="x.describedby" /></FormField>
        <FormField v-slot="x" label="Went wrong" :error="form.fields.value.scrap"><input :id="x.id" v-model="scrap" class="input min-h-12 text-right text-xl tabular-nums" inputmode="decimal" placeholder="0" :aria-invalid="x.invalid" :aria-describedby="x.describedby" @change="wentWrong" /></FormField>
      </div>
      <p class="text-sm text-quiet">{{ formatNumber(left) }} {{ unit }} are waiting. Report a part if not all are done.</p>
      <template v-if="wrong">
        <FormField v-slot="x" label="What went wrong" :error="form.fields.value.reason"><select :id="x.id" v-model="reason" class="input" :aria-invalid="x.invalid" :aria-describedby="x.describedby"><option value="">{{ all.length ? 'Choose' : 'Write it below' }}</option><option v-for="r in all" :key="r.id" :value="r.id">{{ r.name }}</option></select></FormField>
        <FormField v-slot="x" label="Note"><textarea :id="x.id" v-model="note" class="input min-h-16" /></FormField>
      </template>
      <LotsField v-if="track" v-model="lots" :tracking :count="Number(good) || 0" :error="form.fields.value.lots" optional />
      <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
      <UButton type="submit" size="lg" block :loading="form.busy.value">Report</UButton>
    </form>
  </ModalDialog>
</template>
