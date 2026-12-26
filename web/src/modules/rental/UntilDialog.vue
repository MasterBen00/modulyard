<script setup lang="ts">
import { ref } from 'vue'
import { post } from '../../core/api'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'
import { useRefresh } from './kit'

const props = defineProps<{ id: string; date: string; time: string }>()
const emit = defineEmits<{ close: [] }>()
const refresh = useRefresh()
const form = useForm()
const date = ref(props.date)
const time = ref(props.time)
async function save() {
  if (!(await form.submit(() => post(`/api/rental/contracts/${props.id}/until`, { endDate: date.value || null, endTime: time.value })))) return
  toast('The end is changed')
  await refresh()
  emit('close')
}
</script>

<template>
  <ModalDialog title="Change the end" @close="emit('close')">
    <form class="space-y-4" novalidate @submit.prevent="save">
      <p class="text-sm text-quiet">The rent is calculated again for the whole time, with the prices that were agreed.</p>
      <div class="grid grid-cols-2 gap-4"><TextField v-model="date" label="Until" type="date" required :error="form.fields.value.endDate" /><TextField v-model="time" label="Time" type="time" required :error="form.fields.value.endTime" /></div>
      <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
      <UButton type="submit" :loading="form.busy.value">Change</UButton>
    </form>
  </ModalDialog>
</template>
