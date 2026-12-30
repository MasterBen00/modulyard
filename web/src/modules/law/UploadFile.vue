<script setup lang="ts">
import { ref } from 'vue'
import { post } from '../../core/api'
import FormField from '../../core/ui/FormField.vue'
import { useForm } from '../../core/ui/form'

const props = defineProps<{ path: string; label: string }>()
const emit = defineEmits<{ saved: [id: string] }>()
const input = ref<HTMLInputElement>()
const form = useForm()
const done = ref(false)
async function upload() {
  const selected = input.value?.files?.[0]
  done.value = false
  if (!selected) { form.fields.value = { file: 'Choose a file.' }; return }
  if (await form.submit(async () => {
    const body = new FormData()
    body.set('file', selected)
    const result = await post<{ id: string }>(props.path, body)
    emit('saved', result.id)
  })) {
    if (input.value) input.value.value = ''
    done.value = true
  }
}
</script>
<template>
  <form class="min-w-0 space-y-3" :aria-label="label" @submit.prevent="upload">
    <FormField v-slot="x" label="File" :error="form.fields.value.file" help="PDF, PNG, JPEG or text. Up to 8 MB.">
      <input :id="x.id" ref="input" class="block w-full min-w-0 max-w-full text-sm" type="file" accept=".pdf,.png,.jpg,.jpeg,.txt" :aria-describedby="x.describedby" :aria-invalid="x.invalid">
    </FormField>
    <UButton type="submit" :loading="form.busy.value">{{ label }}</UButton>
    <p v-if="done" class="text-success" role="status">File received</p>
    <p v-if="form.problem.value && !form.fields.value.file" role="alert" class="text-bad">{{ form.problem.value }}</p>
  </form>
</template>
