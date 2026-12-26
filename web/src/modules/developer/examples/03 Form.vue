<!-- useForm sends once, shows what is wrong beside each field, and keeps what somebody typed. -->
<script setup lang="ts">
import { ref } from 'vue'
import { Problem } from '../../../core/api'
import { useForm } from '../../../core/ui/form'
import TextField from '../../../core/ui/TextField.vue'
import { toast } from '../../../core/ui/toast'

const title = ref('')
const form = useForm()
async function save() {
  const ok = await form.submit(async () => {
    // Usually: await post('/api/workshop/jobs', { title: title.value })
    if (!title.value.trim()) throw new Problem('Look at the marked fields.', 422, { title: 'Give it a title.' })
  })
  if (ok) toast('Saved')
}
</script>

<template>
  <form class="max-w-sm space-y-4" @submit.prevent="save">
    <TextField v-model="title" label="Title" :error="form.fields.value.title" />
    <UButton type="submit" :loading="form.busy.value">Save</UButton>
  </form>
</template>
