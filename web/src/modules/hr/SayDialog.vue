<script setup lang="ts">
import { ref } from 'vue'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'
import { useRefresh } from './hr'

/** One text to write, such as the own part of a review. */
const props = defineProps<{ title: string; label: string; help?: string; start?: string | null; button: string; send: (text: string) => Promise<unknown> }>()
const emit = defineEmits<{ close: [] }>()
const refresh = useRefresh()
const form = useForm()
const text = ref(props.start ?? '')
async function save() {
  if (!(await form.submit(() => props.send(text.value)))) return
  toast('Saved')
  await refresh()
  emit('close')
}
</script>

<template>
  <ModalDialog :title @close="emit('close')">
    <form class="space-y-4" novalidate @submit.prevent="save">
      <FormField v-slot="x" :label :help :error="form.fields.value.text ?? form.problem.value"><textarea :id="x.id" v-model="text" class="input min-h-40" rows="7" :aria-invalid="x.invalid" :aria-describedby="x.describedby" /></FormField>
      <UButton type="submit" :loading="form.busy.value">{{ button }}</UButton>
    </form>
  </ModalDialog>
</template>
