<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get, post } from '../../core/api'
import { formatMoney } from '../../core/format'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'
import { newKey } from '../../core/offline'
import { typed, useRefresh } from './stops'
import type { Route, Stop } from './types'

/** The office writes down what a driver did, for example after a phone call. */
const props = defineProps<{ route: Route; stop: Stop | null; kind: 'START' | 'DONE' | 'FAILED' | 'END' }>()
const emit = defineEmits<{ close: [] }>()
const form = useForm()
const refresh = useRefresh()
// The same key for a second click, so it counts once.
const key = newKey()
const due = Number(props.stop?.cashDue ?? 0) > 0
const v = ref({ reasonId: '', note: '', receivedBy: '', cash: due ? props.stop!.cashDue : '' })
const { data: reasons } = useQuery({ queryKey: ['delivery', 'reasons'], queryFn: () => get<{ id: string; label: string }[]>('/api/records/delivery.reason/options?search='), enabled: props.kind === 'FAILED' })
const name = props.route.driverName
const title = computed(() => ({ START: `${name} has left?`, END: `${name} is back?`, DONE: `${props.stop?.recipient}: done`, FAILED: `${props.stop?.recipient}: did not work` })[props.kind])
const about = computed(() => ({
  START: 'All parcels of this route are with the driver from now on, and customers hear that it is on the way.', END: 'Stops that are still open go back to the list. All parcels that are left are at the depot again.',
  DONE: 'This is saved without a proof, and the job says that the office did it.', FAILED: 'The driver keeps the parcel until the route is finished.',
})[props.kind])
async function save() {
  const ok = await form.submit(async () => {
    const answer = await post<{ note: string | null }>(`/api/delivery/routes/${props.route.id}/act`, { key, kind: props.kind, stopId: props.stop?.id, at: new Date().toISOString(), reasonId: v.value.reasonId || null, note: v.value.note || null, receivedBy: v.value.receivedBy || null, cash: props.kind === 'DONE' && due ? typed(v.value.cash) : null })
    toast(answer.note ?? 'Saved')
  })
  if (!ok) return
  await refresh()
  emit('close')
}
</script>

<template>
  <ModalDialog :title @close="emit('close')">
    <form class="space-y-4" novalidate @submit.prevent="save">
      <p class="text-sm text-quiet">{{ about }}</p>
      <template v-if="kind === 'DONE'">
        <TextField v-model="v.receivedBy" label="Received by" maxlength="200" :error="form.fields.value.receivedBy" />
        <TextField v-if="due" v-model="v.cash" label="Cash collected" inputmode="decimal" :help="`${formatMoney(stop!.cashDue)} is due.`" :error="form.fields.value.cash" />
      </template>
      <FormField v-if="kind === 'FAILED'" v-slot="x" label="Why" required :error="form.fields.value.reasonId"><select :id="x.id" v-model="v.reasonId" class="input" :aria-invalid="x.invalid" :aria-describedby="x.describedby"><option value="" disabled>Choose</option><option v-for="r in reasons" :key="r.id" :value="r.id">{{ r.label }}</option></select></FormField>
      <TextField v-if="stop" v-model="v.note" label="Note" maxlength="1000" :error="form.fields.value.note" />
      <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
      <div class="flex flex-wrap gap-2"><UButton type="submit" :loading="form.busy.value">{{ { START: 'Start the route', END: 'Finish the route', DONE: 'Save as done', FAILED: 'Save' }[kind] }}</UButton><UButton color="neutral" variant="outline" @click="emit('close')">Close</UButton></div>
    </form>
  </ModalDialog>
</template>
