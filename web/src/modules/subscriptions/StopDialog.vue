<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { post } from '../../core/api'
import { formatDate } from '../../core/format'
import type { Rec } from '../../core/records/types'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'
import BillLines from './BillLines.vue'
import { API, REASONS, useRefresh, type Preview } from './shared'

const props = defineProps<{ record: Rec; pause: boolean }>()
const emit = defineEmits<{ close: [] }>()
const refresh = useRefresh()
const form = useForm()
const running = computed(() => ['TRIAL', 'ACTIVE'].includes(props.record.values.state as string))
const now = ref(!running.value)
const resumeOn = ref('')
const reason = ref('')
const why = ref('')
const { data, error } = useQuery({ queryKey: ['subscriptions', 'stop', props.record.id, props.record.version], queryFn: () => post<Preview>(`${API}/${props.record.id}/stop/preview`), enabled: computed(() => running.value && now.value) })
async function save() {
  if (!(await form.submit(() => post(`${API}/${props.record.id}/${props.pause ? 'pause' : 'cancel'}`, { version: props.record.version, now: now.value, resumeOn: props.pause && resumeOn.value ? resumeOn.value : null, reason: reason.value, ...(props.pause ? {} : { why: why.value || null }) })))) return
  toast(now.value ? (props.pause ? 'Paused' : 'Cancelled') : props.pause ? 'It will pause' : 'It will end')
  await refresh()
  emit('close')
}
</script>

<template>
  <ModalDialog :title="`${pause ? 'Pause' : 'Cancel'} ${record.values.number}?`" @close="emit('close')">
    <form class="space-y-4" novalidate @submit.prevent="save">
      <fieldset v-if="running" class="space-y-2 text-sm">
        <legend class="mb-1.5 font-medium">When?</legend>
        <label class="flex items-start gap-2.5"><input v-model="now" type="radio" :value="false" class="mt-0.5" /><span>After {{ formatDate(record.values.periodEnd as string) }}<span class="block text-quiet">It runs until then, and nothing is given back.</span></span></label>
        <label class="flex items-start gap-2.5"><input v-model="now" type="radio" :value="true" class="mt-0.5" /><span>Now<span class="block text-quiet">The time that is not used goes back to the customer.</span></span></label>
      </fieldset>
      <p v-else class="text-sm">Nothing is running, so it ends at once.</p>
      <section v-if="running && now" class="rounded-lg border border-line bg-raised/40 p-4" aria-label="What is billed now" aria-live="polite">
        <p v-if="error" role="alert" class="text-sm text-bad">{{ error.message }}</p>
        <USkeleton v-else-if="!data" class="h-12 w-full" aria-label="Loading" />
        <BillLines v-else-if="data.bill?.lines.length" :bill="data.bill" total="Last invoice" />
        <p v-else class="text-sm">Nothing is billed or given back.</p>
      </section>
      <TextField v-if="pause" v-model="resumeOn" type="date" label="Start again on" help="Leave this empty to start it again by hand." :error="form.fields.value.resumeOn" />
      <template v-if="!pause">
        <FormField v-slot="x" label="Reason"><select :id="x.id" v-model="why" class="input"><option value="">Not known</option><option v-for="r in REASONS" :key="r[0]" :value="r[0]">{{ r[1] }}</option></select></FormField>
      </template>
      <TextField v-model="reason" :label="pause ? 'Why?' : 'More about it'" maxlength="500" :error="form.fields.value.reason" />
      <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
      <UButton type="submit" :color="pause ? 'primary' : 'error'" :loading="form.busy.value">{{ pause ? 'Pause' : 'Cancel subscription' }}</UButton>
    </form>
  </ModalDialog>
</template>
