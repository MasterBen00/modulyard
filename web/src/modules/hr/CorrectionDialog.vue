<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { post } from '../../core/api'
import { formatDate } from '../../core/format'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'
import { useRefresh, type Session } from './hr'

const props = defineProps<{ day: string; sessions: Session[] }>()
const emit = defineEmits<{ close: [] }>()
const refresh = useRefresh()
const form = useForm()
const which = ref(props.sessions[0]?.id ?? '')
const line = computed(() => props.sessions.find((s) => s.id === which.value))
const values = ref({ from: '', to: '', remove: false, reason: '' })
watch(line, (l) => { values.value = { ...values.value, from: l?.from ?? '', to: l?.to ?? '', remove: false } }, { immediate: true })
async function send() {
  const v = values.value
  if (!(await form.submit(() => post('/api/hr/me/corrections', { attendanceId: which.value || null, day: props.day, fromTime: v.remove ? null : v.from || null, toTime: v.remove ? null : v.to || null, remove: v.remove, reason: v.reason || null })))) return
  toast('Sent. It counts once it is approved.')
  await refresh()
  emit('close')
}
</script>

<template>
  <ModalDialog :title="`Correct ${formatDate(day)}`" @close="emit('close')">
    <form class="space-y-4" novalidate @submit.prevent="send">
      <FormField v-if="sessions.length" v-slot="x" label="What to correct">
        <select :id="x.id" v-model="which" class="input"><option v-for="s in sessions" :key="s.id" :value="s.id">{{ s.from ?? '?' }} to {{ s.to ?? '?' }}</option><option value="">Add another time</option></select>
      </FormField>
      <div v-if="!values.remove" class="grid grid-cols-2 gap-4">
        <TextField v-model="values.from" label="Arrived" type="time" :error="form.fields.value.fromTime" />
        <TextField v-model="values.to" label="Left" type="time" :error="form.fields.value.toTime" />
      </div>
      <label v-if="which" class="flex items-center gap-2.5 text-sm font-medium"><input v-model="values.remove" type="checkbox" />I was not here, take it away</label>
      <FormField v-slot="x" label="Reason" required :error="form.fields.value.reason"><textarea :id="x.id" v-model="values.reason" class="input min-h-20" :aria-invalid="x.invalid" :aria-describedby="x.describedby" /></FormField>
      <p v-if="form.problem.value && !form.fields.value.reason && !form.fields.value.fromTime && !form.fields.value.toTime" role="alert" class="text-sm text-bad">{{ form.fields.value.day ?? form.problem.value }}</p>
      <UButton type="submit" :loading="form.busy.value">Send for approval</UButton>
    </form>
  </ModalDialog>
</template>
