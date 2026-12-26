<script setup lang="ts">
import { ref } from 'vue'
import { post } from '../../core/api'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'
import { api, useRefresh } from './documents'

const props = defineProps<{ id: string }>()
const emit = defineEmits<{ close: [] }>()
const refresh = useRefresh()
const form = useForm()
const file = ref<File | null>(null)
const note = ref('')
async function save() {
  const worked = await form.submit(async () => {
    const body = new FormData()
    if (file.value) body.append('file', file.value)
    body.append('note', note.value)
    await post(`${api}/${props.id}/versions`, body)
  })
  if (!worked) return
  toast('New version added')
  emit('close')
  await refresh()
}
</script>

<template>
  <ModalDialog title="New version" @close="emit('close')">
    <form class="space-y-4" novalidate @submit.prevent="save">
      <FormField v-slot="x" label="File" required :error="form.fields.value.file"><input :id="x.id" type="file" class="input" :aria-invalid="x.invalid" :aria-describedby="x.describedby" @change="file = ($event.target as HTMLInputElement).files?.[0] ?? null" /></FormField>
      <FormField v-slot="x" label="What changed?" help="Shown beside the version and when you compare." :error="form.fields.value.note"><textarea :id="x.id" v-model="note" class="input min-h-20" maxlength="2000" :aria-describedby="x.describedby" /></FormField>
      <p v-if="form.problem.value && !form.fields.value.file" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
      <UButton type="submit" :loading="form.busy.value" :disabled="!file">Add version</UButton>
    </form>
  </ModalDialog>
</template>
