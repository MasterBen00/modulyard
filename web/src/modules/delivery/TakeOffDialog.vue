<script setup lang="ts">
import { post } from '../../core/api'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'
import { useRefresh } from './stops'
import type { Stop } from './types'

const props = defineProps<{ stop: Stop; out: boolean }>()
const emit = defineEmits<{ close: [] }>()
const form = useForm()
const refresh = useRefresh()
async function off() {
  if (!(await form.submit(() => post(`/api/delivery/jobs/${props.stop.job}/off`, { back: props.out && props.stop.kind !== 'COLLECT' })))) return
  toast('Taken off the route')
  await refresh()
  emit('close')
}
</script>

<template>
  <ModalDialog :title="`Take ${stop.number} off the route?`" @close="emit('close')">
    <p class="text-sm">{{ out && stop.kind !== 'COLLECT' ? 'The driver has started and has this parcel. Do this only when the parcel is back at the depot.' : 'It goes back to the list of jobs to plan.' }}</p>
    <p v-if="form.problem.value" role="alert" class="mt-3 text-sm text-bad">{{ form.problem.value }}</p>
    <div class="mt-5 flex flex-wrap gap-2"><UButton :loading="form.busy.value" @click="off">{{ out && stop.kind !== 'COLLECT' ? 'It is back, take it off' : 'Take it off' }}</UButton><UButton color="neutral" variant="outline" @click="emit('close')">Keep it</UButton></div>
  </ModalDialog>
</template>
