<script setup lang="ts">
import { useQueryClient } from '@tanstack/vue-query'
import { inject, ref } from 'vue'
import { post } from '../api'
import FileButton from '../ui/FileButton.vue'
import { attempt } from '../ui/toast'
import { hereKey } from './here'

/** A file of the record that is open. It is on the Files tab too. */
defineProps<{ id?: string; modelValue: string | null; disabled?: boolean; name?: string; describedby?: string }>()
const emit = defineEmits<{ 'update:modelValue': [value: string | null] }>()
const here = inject(hereKey, undefined)
const client = useQueryClient()
const name = ref('')
async function upload(event: Event) {
  const input = event.target as HTMLInputElement
  const file = input.files?.[0]
  if (!file || !here?.value.id) return
  const form = new FormData()
  form.append('file', file)
  await attempt(async () => {
    const { id } = await post<{ id: string }>(`/api/files/of/${here.value.type}/${here.value.id}`, form)
    name.value = file.name
    emit('update:modelValue', id)
  })
  input.value = ''
  await client.invalidateQueries({ queryKey: ['side', here.value.type] })
}
</script>

<template>
  <div :id class="flex min-h-9 flex-wrap items-center gap-3 text-sm" :aria-describedby="describedby">
    <a v-if="modelValue" class="link" :href="`/api/files/${modelValue}?preview=true`" target="_blank" rel="noopener">{{ name || 'Open file' }}</a>
    <span v-if="!here?.id" class="text-quiet">Save first, then add the file.</span>
    <template v-else-if="!disabled"><FileButton :label="modelValue ? 'Choose another' : 'Choose a file'" @change="upload" /><button v-if="modelValue" type="button" class="link" @click="emit('update:modelValue', null)">Clear</button></template>
  </div>
</template>
