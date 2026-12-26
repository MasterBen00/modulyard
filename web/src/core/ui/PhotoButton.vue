<script setup lang="ts">
import { useTemplateRef } from 'vue'

/** Opens the camera of a phone at once, and a choice of files elsewhere. */
defineProps<{ label: string }>()
const emit = defineEmits<{ photos: [files: File[]] }>()
const input = useTemplateRef<HTMLInputElement>('input')
function picked(event: Event) {
  const box = event.target as HTMLInputElement
  emit('photos', [...(box.files ?? [])])
  // So the same picture can be chosen again.
  box.value = ''
}
</script>

<template>
  <div class="inline-block"><UButton color="neutral" variant="outline" icon="i-lucide-camera" class="min-h-11" @click="input?.click()">{{ label }}</UButton><input ref="input" type="file" accept="image/*" capture="environment" class="hidden" :aria-label="label" @change="picked" /></div>
</template>
