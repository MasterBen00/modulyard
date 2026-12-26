<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get, put } from '../../core/api'
import { formatDate, formatMoment } from '../../core/format'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { attempt } from '../../core/ui/toast'
import { api } from './documents'

/** How long a document has to be kept, and whether a hold stops deleting it. */
interface Keeping { until: string | null; after: string | null; heldBecause: string | null; heldBy: string | null; heldAt: string | null; mayHold: boolean }
const props = defineProps<{ id: string }>()
const client = useQueryClient()
const { data } = useQuery({ queryKey: computed(() => ['documents', 'keeping', props.id]), queryFn: () => get<Keeping>(`${api}/${props.id}/keeping`) })
const refresh = () => client.invalidateQueries({ queryKey: ['documents', 'keeping', props.id] })
const AFTER: Record<string, string> = { STAY: 'It stays after that.', ASK: 'Its owner is asked after that.', BIN: 'It moves to the recycle bin after that.' }
const form = useForm()
const holding = ref(false)
const reason = ref('')
function start() { reason.value = ''; form.fields.value = {}; form.problem.value = ''; holding.value = true }
async function hold() {
  if (!reason.value.trim()) { form.fields.value = { reason: 'Say why nobody may delete it.' }; return }
  if (!(await form.submit(() => put(`${api}/${props.id}/hold`, { reason: reason.value })))) return
  holding.value = false
  await refresh()
}
async function release() { if (await attempt(() => put(`${api}/${props.id}/hold`, { reason: null }), 'The hold has ended')) await refresh() }
</script>

<template>
  <section v-if="data && (data.until || data.heldBecause || data.mayHold)" class="panel p-4 text-sm" aria-label="Keeping">
    <div class="mb-1 flex items-center justify-between gap-2"><h2 class="font-semibold">Keeping</h2><UButton v-if="data.mayHold" size="sm" color="neutral" variant="outline" @click="data.heldBecause ? release() : start()">{{ data.heldBecause ? 'End the hold' : 'Put on hold' }}</UButton></div>
    <p v-if="data.heldBecause" class="mb-1 flex gap-2"><UIcon name="i-lucide-lock" class="mt-0.5 size-4 shrink-0" /><span class="min-w-0 break-words">On hold: {{ data.heldBecause }} <span class="text-quiet">By {{ data.heldBy }}, {{ formatMoment(data.heldAt!) }}.</span></span></p>
    <p v-if="data.until" class="text-quiet">It has to be kept until {{ formatDate(data.until) }}. {{ AFTER[data.after ?? 'STAY'] }}</p>
    <p v-else-if="!data.heldBecause" class="text-quiet">Its type has no time to keep it.</p>
    <ModalDialog v-if="holding" title="Put on hold" @close="holding = false">
      <form class="space-y-4" novalidate @submit.prevent="hold">
        <p>Nobody can delete this document or move it to the recycle bin until the hold ends.</p>
        <TextField v-model="reason" label="Why" required maxlength="500" :error="form.fields.value.reason ?? form.problem.value" />
        <UButton type="submit" :loading="form.busy.value">Put on hold</UButton>
      </form>
    </ModalDialog>
  </section>
</template>
