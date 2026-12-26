<script setup lang="ts">
import { ref } from 'vue'
import FileButton from '../../core/ui/FileButton.vue'
import { attempt } from '../../core/ui/toast'
import { pictureUrl, upload } from './pictures'

defineProps<{ label?: string; error?: string }>()
const model = defineModel<string | null>({ required: true })
const busy = ref(false)
async function choose(event: Event) {
  const input = event.target as HTMLInputElement
  const file = input.files?.[0]
  input.value = ''
  if (!file) return
  busy.value = true
  await attempt(async () => { model.value = await upload(file) })
  busy.value = false
}
</script>

<template>
  <div>
    <div class="flex flex-wrap items-center gap-3">
      <img v-if="model" :src="pictureUrl(model)" alt="" class="h-16 max-w-32 rounded-md border border-line object-contain" />
      <FileButton :label="model ? 'Change picture' : label ?? 'Choose a picture'" icon="i-lucide-image-plus" accept="image/png,image/jpeg,image/gif,image/webp" :busy @change="choose" />
      <UButton v-if="model" color="neutral" variant="ghost" @click="model = null">Remove</UButton>
    </div>
    <p v-if="error" class="mt-1.5 text-sm text-bad">{{ error }}</p>
  </div>
</template>
