<script setup lang="ts">
import { ref } from 'vue'
import { put } from '../../core/api'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'
import { api, useRefresh, type Quiet } from './chat'

const props = defineProps<{ quiet: Quiet }>()
const emit = defineEmits<{ close: [] }>()
const refresh = useRefresh()
const form = useForm()
const on = ref(!!props.quiet.from)
const from = ref(props.quiet.from ?? '22:00')
const to = ref(props.quiet.to ?? '07:00')
const zones = Intl.supportedValuesOf('timeZone')
const here = Intl.DateTimeFormat().resolvedOptions().timeZone
if (!zones.includes(here)) zones.unshift(here)
const zone = ref(props.quiet.timeZone ?? here)
async function save() {
  if (!(await form.submit(() => put(`${api}/quiet`, { from: on.value ? from.value : null, to: on.value ? to.value : null, timeZone: zone.value })))) return
  toast('Quiet hours saved')
  await refresh()
  emit('close')
}
</script>

<template>
  <ModalDialog title="Quiet hours" @close="emit('close')">
    <form class="space-y-4" novalidate @submit.prevent="save">
      <p class="text-sm text-quiet">Alerts from chats wait until your quiet hours are over. None is lost, and messages still show as unread.</p>
      <label class="flex items-center gap-2 text-sm"><input v-model="on" type="checkbox" />Have quiet hours every day</label>
      <div v-if="on" class="grid grid-cols-2 gap-3">
        <TextField v-model="from" label="From" type="time" required :error="form.fields.value.from" />
        <TextField v-model="to" label="Until" type="time" required :error="form.fields.value.to" />
      </div>
      <FormField v-slot="x" label="Your time zone" :error="form.fields.value.timeZone"><select :id="x.id" v-model="zone" class="input" :aria-invalid="x.invalid" :aria-describedby="x.describedby"><option v-for="z in zones" :key="z" :value="z">{{ z.replaceAll('_', ' ') }}</option></select></FormField>
      <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
      <UButton type="submit" :loading="form.busy.value">Save</UButton>
    </form>
  </ModalDialog>
</template>
