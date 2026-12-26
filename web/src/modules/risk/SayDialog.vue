<script setup lang="ts">
import { ref } from 'vue'
import { post } from '../../core/api'
import { today } from '../../core/format'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'
import { orNull, useRefresh } from './kit'

/** Asks for a few words before something is closed. */
const props = defineProps<{ title: string; about?: string; label: string; field: string; path: string; button: string; done: string; more?: Record<string, unknown>; day?: string; optional?: boolean; start?: string }>()
const emit = defineEmits<{ close: [] }>()
const refresh = useRefresh()
const form = useForm()
const text = ref(props.start ?? '')
const date = ref('')
async function save() {
  if (!(await form.submit(() => post(props.path, { ...props.more, [props.field]: orNull(text.value), ...(props.day && { on: orNull(date.value) }) })))) return
  toast(props.done)
  await refresh()
  emit('close')
}
</script>

<template>
  <ModalDialog :title @close="emit('close')">
    <form class="space-y-4" novalidate @submit.prevent="save">
      <p v-if="about" class="text-sm text-quiet">{{ about }}</p>
      <FormField v-slot="x" :label :required="!optional" :error="form.fields.value[field] ?? form.fields.value.result ?? form.fields.value.reason ?? form.fields.value.conclusion"><textarea :id="x.id" v-model="text" rows="4" class="input" :aria-invalid="x.invalid" :aria-describedby="x.describedby" autofocus /></FormField>
      <TextField v-if="day" v-model="date" :label="day" type="date" :min="today()" :error="form.fields.value.checkOn" help="Empty: now." />
      <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
      <UButton type="submit" :loading="form.busy.value">{{ button }}</UButton>
    </form>
  </ModalDialog>
</template>
